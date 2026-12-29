package core

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"maps"
	"slices"
	"time"

	"mpbuilder/modules/design"
	"mpbuilder/shared"
	"mpbuilder/wire"
)

type production struct {
	Repositories
	blobs    shared.BlobStorage
	renderer design.PdfRenderer
	bus      *shared.EventBus
}

func findSnapshot(ctx context.Context, r Repositories, id shared.DesignSnapshotId) (*design.Snapshot, error) {
	s, err := r.Snapshots.FindById(ctx, id)
	if err == nil && s == nil {
		err = design.SnapshotNotFound{SnapshotId: id}
	}
	return s, err
}

func findProfile(id design.ProductionProfileId) (*design.ProductionProfile, error) {
	if p := design.FindProductionProfile(id); p != nil {
		return p, nil
	}
	return nil, design.ProfileNotFound{ProfileId: id}
}

func (s *production) ListProfiles() []design.ProductionProfile { return design.ProductionProfiles() }

func (s *production) RecommendProfile(ctx context.Context, id shared.DesignSnapshotId) (*design.ProductionProfile, error) {
	snapshot, err := findSnapshot(ctx, s.Repositories, id)
	if err != nil {
		return nil, err
	}
	return design.RecommendProfile(&snapshot.Document), nil
}

// job is an output being worked on with what it is made from.
type job struct {
	output   *design.ProductionOutput
	snapshot *design.Snapshot
	profile  *design.ProductionProfile
}

func (s *production) newJob(ctx context.Context, cmd design.GenerateProductionPdfCmd, status design.ProductionOutputStatusCase) (job, error) {
	snapshot, err := findSnapshot(ctx, s.Repositories, cmd.SnapshotId)
	if err != nil {
		return job{}, err
	}
	profile, err := findProfile(cmd.ProfileId)
	if err != nil {
		return job{}, err
	}
	output := &design.ProductionOutput{
		Id:                     cmd.OutputId,
		SnapshotId:             snapshot.Id,
		OrderId:                snapshot.OrderId,
		LineIndex:              snapshot.LineIndex,
		ComponentKey:           snapshot.ComponentKey,
		ArtworkId:              snapshot.ArtworkId,
		ProfileId:              profile.Id,
		ProfileName:            profile.Name,
		RipProvider:            profile.RipProvider,
		Packaging:              profile.Packaging,
		Status:                 wire.Of(status),
		RequestedBy:            cmd.RequestedBy,
		CreatedAt:              shared.Now(ctx),
		IncludeWhiteUnderprint: cmd.IncludeWhiteUnderprint,
	}
	return job{output, snapshot, profile}, s.Outputs.Save(ctx, output)
}

func (s *production) Enqueue(ctx context.Context, cmd design.GenerateProductionPdfCmd) (*design.ProductionOutput, error) {
	j, err := s.newJob(ctx, cmd, design.Queued{})
	if err != nil {
		return nil, err
	}
	return j.output, nil
}

func (s *production) Generate(ctx context.Context, cmd design.GenerateProductionPdfCmd) (*design.ProductionOutput, error) {
	j, err := s.newJob(ctx, cmd, design.Generating{})
	if err != nil {
		return nil, err
	}
	done, err := s.run(ctx, j)
	return done, s.requeueIfCancelled(ctx, j.output, err)
}

func (s *production) ProcessQueued(ctx context.Context, limit int) (design.DispatchReport, error) {
	var report design.DispatchReport
	claimed, err := s.Outputs.ClaimQueued(ctx, max(1, limit))
	if err != nil {
		return report, err
	}
	var failures []error
	for _, output := range claimed {
		done, err := s.runClaimed(ctx, output)
		if err != nil {
			failures = append(failures, fmt.Errorf("production output %s: %w", output.Id, s.requeueIfCancelled(ctx, output, err)))
			continue
		}
		report.Processed++
		if _, failed := done.Status.V.(design.Failed); failed {
			report.Failed++
		} else {
			report.Ready++
		}
	}
	return report, errors.Join(failures...)
}

func (s *production) runClaimed(ctx context.Context, output *design.ProductionOutput) (*design.ProductionOutput, error) {
	if err := ctx.Err(); err != nil {
		return nil, err
	}
	snapshot, err := findSnapshot(ctx, s.Repositories, output.SnapshotId)
	var profile *design.ProductionProfile
	if err == nil {
		profile, err = findProfile(output.ProfileId)
	}
	if missing, ok := errors.AsType[design.Error](err); ok {
		return s.fail(ctx, output, missing.Error())
	}
	if err != nil {
		return nil, err
	}
	return s.run(ctx, job{output, snapshot, profile})
}

// requeueIfCancelled puts a job back into the queue when err is due to the end of ctx. It returns err. After any other
// error the job stays Generating until the dispatcher recovers stale jobs: retrying at once could fail forever.
func (s *production) requeueIfCancelled(ctx context.Context, output *design.ProductionOutput, err error) error {
	if err == nil || ctx.Err() == nil {
		return err
	}
	ctx, cancel := context.WithTimeout(context.WithoutCancel(ctx), 5*time.Second)
	defer cancel()
	queued := *output
	queued.Status = wire.Of[design.ProductionOutputStatusCase](design.Queued{})
	return errors.Join(err, s.Outputs.Save(ctx, &queued))
}

// run renders a Generating job and stores its files. Its result is Ready or Failed.
func (s *production) run(ctx context.Context, j job) (*design.ProductionOutput, error) {
	used := slices.Collect(maps.Keys(j.snapshot.Document.UsedAssetIds()))
	records, err := s.Assets.FindByIds(ctx, used)
	if err != nil {
		return nil, err
	}
	assets := make(map[design.AssetId]design.AssetRecord, len(records))
	for _, r := range records {
		assets[r.Id] = r
	}
	rendered, err := s.render(ctx, design.RenderRequest{
		Snapshot: j.snapshot, Profile: j.profile, Assets: assets, IncludeWhiteUnderprint: j.output.IncludeWhiteUnderprint,
	})
	if err != nil {
		return s.fail(ctx, j.output, err.Error())
	}
	files, err := s.store(ctx, j.output, rendered)
	if err != nil {
		return s.fail(ctx, j.output, "Failed to store generated PDF: "+storageFailure(err))
	}

	now := shared.Now(ctx)
	ready := *j.output
	ready.Status = wire.Of[design.ProductionOutputStatusCase](design.Ready{})
	ready.Files = files
	ready.CompletedAt = &now
	if err := s.Outputs.Save(ctx, &ready); err != nil {
		return nil, err
	}
	s.bus.Publish(ctx, design.ProductionPdfGenerated{
		OutputId: ready.Id, OrderId: ready.OrderId, SnapshotId: ready.SnapshotId, ProfileId: ready.ProfileId, At: now,
	})
	return &ready, nil
}

// render turns a panic of the engine into an error: a document that crashes it must not take down the worker.
func (s *production) render(ctx context.Context, req design.RenderRequest) (files []design.RenderedPdfFile, err error) {
	defer func() {
		if p := recover(); p != nil {
			err = fmt.Errorf("%v", p)
		}
	}()
	return s.renderer.Render(ctx, req)
}

func (s *production) store(ctx context.Context, output *design.ProductionOutput, rendered []design.RenderedPdfFile) ([]design.ProductionFile, error) {
	files := make([]design.ProductionFile, len(rendered))
	for i, r := range rendered {
		key, err := design.ProductionFileKey(output.OrderId, output.Id, r.Role)
		if err != nil {
			return nil, err
		}
		info, err := s.blobs.Put(ctx, key, shared.MediaPdf, bytes.NewReader(r.Bytes))
		if err != nil {
			return nil, err
		}
		files[i] = design.ProductionFile{
			Role: r.Role, FileName: r.FileName, BlobKey: info.Key, Format: shared.FormatPdf, Size: info.Size,
			Sha256: shared.Sha256Of(r.Bytes),
		}
	}
	return files, nil
}

// fail records why a job failed, unless it was merely interrupted.
func (s *production) fail(ctx context.Context, output *design.ProductionOutput, reason string) (*design.ProductionOutput, error) {
	if err := ctx.Err(); err != nil {
		return nil, err
	}
	now := shared.Now(ctx)
	failed := *output
	failed.Status = wire.Of[design.ProductionOutputStatusCase](design.Failed{Reason: reason})
	failed.CompletedAt = &now
	if err := s.Outputs.Save(ctx, &failed); err != nil {
		return nil, err
	}
	return &failed, nil
}

func (s *production) RecoverStaleGenerating(ctx context.Context, olderThan shared.Instant) (int, error) {
	return s.Outputs.RequeueStaleGenerating(ctx, olderThan)
}

func (s *production) ListByOrder(ctx context.Context, orderId shared.OrderId) ([]*design.ProductionOutput, error) {
	return s.Outputs.FindByOrder(ctx, orderId)
}

func (s *production) GetOutput(ctx context.Context, id design.ProductionOutputId) (*design.ProductionOutput, error) {
	o, err := s.Outputs.FindById(ctx, id)
	if err == nil && o == nil {
		err = design.OutputNotFound{OutputId: id}
	}
	return o, err
}

func (s *production) OpenFile(ctx context.Context, id design.ProductionOutputId, role design.ProductionFileRole) (*design.ProductionFile, *shared.BlobContent, error) {
	output, err := s.GetOutput(ctx, id)
	if err != nil {
		return nil, nil, err
	}
	i := slices.IndexFunc(output.Files, func(f design.ProductionFile) bool { return f.Role == role })
	if i < 0 {
		return nil, nil, design.OutputFileNotFound{OutputId: id, Role: role}
	}
	file := output.Files[i]
	content, err := openBlob(ctx, s.blobs, file.BlobKey)
	if err != nil {
		return nil, nil, err
	}
	if content == nil {
		return nil, nil, design.OutputFileNotFound{OutputId: id, Role: role}
	}
	return &file, content, nil
}

// openBlob returns nil when the object is missing.
func openBlob(ctx context.Context, blobs shared.BlobStorage, key shared.BlobKey) (*shared.BlobContent, error) {
	content, err := blobs.Open(ctx, key)
	if err != nil && ctx.Err() == nil {
		return nil, design.StorageUnavailable{Detail: storageFailure(err)}
	}
	return content, err
}

func storageFailure(err error) string {
	if e, ok := errors.AsType[shared.InvalidBlobKey](err); ok {
		return e.Error()
	}
	if e, ok := errors.AsType[shared.BlobNotFound](err); ok {
		return e.Error()
	}
	return "Blob storage failure: " + err.Error()
}
