package core

import (
	"context"
	"strings"
	"unicode/utf16"

	"mpbuilder/modules/design"
	"mpbuilder/shared"
	"mpbuilder/wire"
)

// NewServices wires both services over the same repositories.
func NewServices(r Repositories, blobs shared.BlobStorage, renderer design.PdfRenderer, bus *shared.EventBus) design.Services {
	return design.Services{
		Designs:    &designs{Repositories: r, blobs: blobs, bus: bus},
		Production: &production{Repositories: r, blobs: blobs, renderer: renderer, bus: bus},
	}
}

type designs struct {
	Repositories
	blobs shared.BlobStorage
	bus   *shared.EventBus
}

func validName(raw string) (string, error) {
	name := strings.TrimFunc(raw, func(r rune) bool { return r <= ' ' })
	if n := len(utf16.Encode([]rune(name))); n == 0 || n > 120 {
		return "", design.InvalidName{Name: raw}
	}
	return name, nil
}

func validDocument(d design.Document) (design.Document, error) {
	d = d.PruneAssets()
	if problems := d.Validate(); len(problems) > 0 {
		return d, design.InvalidDocument{Errors: problems}
	}
	return d, nil
}

func (s *designs) Create(ctx context.Context, cmd design.CreateCmd) (*design.Project, error) {
	existing, err := s.Projects.FindById(ctx, cmd.Id)
	if err != nil {
		return nil, err
	}
	if existing != nil {
		return nil, design.AlreadyExists{Id: cmd.Id}
	}
	name, err := validName(cmd.Name)
	if err != nil {
		return nil, err
	}
	document, err := validDocument(cmd.Document)
	if err != nil {
		return nil, err
	}
	now := shared.Now(ctx)
	p := &design.Project{
		Id: cmd.Id, Name: name, Owner: cmd.Owner, Document: document, Revision: 1,
		Status: wire.Of[design.StatusCase](design.Draft{}), CreatedAt: now, UpdatedAt: now,
	}
	inserted, err := s.Projects.Insert(ctx, p)
	if err != nil {
		return nil, err
	}
	if !inserted {
		return nil, design.AlreadyExists{Id: cmd.Id}
	}
	return p, nil
}

// update changes a project of the requester. change gets a copy, whose UpdatedAt is set, and may refuse. When another
// request changes the project in the meantime, update starts over, so change always judges the current state.
func (s *designs) update(ctx context.Context, id shared.DesignId, requester shared.Shopper, change func(*design.Project) error) (*design.Project, error) {
	for {
		current, err := s.Get(ctx, id, requester)
		if err != nil {
			return nil, err
		}
		next := *current
		next.UpdatedAt = shared.Now(ctx)
		if err := change(&next); err != nil {
			return nil, err
		}
		if stored, err := s.Projects.Replace(ctx, current, &next); err != nil {
			return nil, err
		} else if stored {
			return &next, nil
		}
	}
}

func (s *designs) Save(ctx context.Context, cmd design.SaveCmd) (*design.Project, error) {
	return s.update(ctx, cmd.Id, cmd.Requester, func(p *design.Project) (err error) {
		if !p.IsEditable() {
			return design.NotEditable{Id: cmd.Id}
		}
		if p.Revision != cmd.ExpectedRevision {
			return design.RevisionConflict{Id: cmd.Id, Expected: cmd.ExpectedRevision, Actual: p.Revision}
		}
		p.Revision++
		if p.Name, err = validName(cmd.Name); err != nil {
			return err
		}
		p.Document, err = validDocument(cmd.Document)
		return err
	})
}

func (s *designs) Get(ctx context.Context, id shared.DesignId, requester shared.Shopper) (*design.Project, error) {
	p, err := s.GetForProduction(ctx, id)
	if err != nil {
		return nil, err
	}
	if p.Owner != requester {
		return nil, design.AccessDenied{Id: id}
	}
	return p, nil
}

func (s *designs) ListByOwner(ctx context.Context, owner shared.Shopper) ([]design.Summary, error) {
	projects, err := s.Projects.FindByOwner(ctx, owner)
	if err != nil {
		return nil, err
	}
	var summaries []design.Summary
	for _, p := range projects {
		if _, archived := p.Status.V.(design.Archived); !archived {
			summaries = append(summaries, p.Summary())
		}
	}
	return summaries, nil
}

func (s *designs) Rename(ctx context.Context, id shared.DesignId, requester shared.Shopper, name string) (*design.Project, error) {
	return s.update(ctx, id, requester, func(p *design.Project) (err error) {
		p.Revision++
		p.Name, err = validName(name)
		return err
	})
}

func (s *designs) Duplicate(ctx context.Context, id, newId shared.DesignId, requester shared.Shopper, name string) (*design.Project, error) {
	source, err := s.Get(ctx, id, requester)
	if err != nil {
		return nil, err
	}
	return s.Create(ctx, design.CreateCmd{Id: newId, Owner: requester, Name: name, Document: source.Document})
}

func (s *designs) Delete(ctx context.Context, id shared.DesignId, requester shared.Shopper) error {
	for {
		current, err := s.Get(ctx, id, requester)
		if err != nil {
			return err
		}
		var done bool
		if _, submitted := current.Status.V.(design.Submitted); submitted {
			archived := *current
			archived.Status = wire.Of[design.StatusCase](design.Archived{})
			archived.UpdatedAt = shared.Now(ctx)
			done, err = s.Projects.Replace(ctx, current, &archived)
		} else {
			done, err = s.Projects.Delete(ctx, current)
		}
		if err != nil || done {
			return err
		}
	}
}

func (s *designs) MarkSubmitted(ctx context.Context, id shared.DesignId, requester shared.Shopper, artworkId shared.ArtworkId) (*design.Project, error) {
	p, err := s.update(ctx, id, requester, func(p *design.Project) error {
		p.Status = wire.Of[design.StatusCase](design.Submitted{ArtworkId: artworkId, SubmittedAt: p.UpdatedAt})
		return nil
	})
	if err != nil {
		return nil, err
	}
	s.bus.Publish(ctx, design.DesignSubmitted{DesignId: id, ArtworkId: artworkId, Revision: p.Revision, At: p.UpdatedAt})
	return p, nil
}

func (s *designs) TransferDesigns(ctx context.Context, from, to shared.Shopper) (int, error) {
	if from == to {
		return 0, nil
	}
	moved, err := s.Projects.TransferOwner(ctx, from, to, shared.Now(ctx))
	if err != nil {
		return 0, err
	}
	_, err = s.Assets.TransferOwner(ctx, from, to)
	return moved, err
}

func (s *designs) GetForProduction(ctx context.Context, id shared.DesignId) (*design.Project, error) {
	p, err := s.Projects.FindById(ctx, id)
	if err == nil && p == nil {
		err = design.NotFound{Id: id}
	}
	return p, err
}

func (s *designs) CheckAssets(ctx context.Context, owner shared.Shopper, sha256s []shared.Sha256Digest) (map[shared.Sha256Digest]design.AssetRecord, error) {
	known := map[shared.Sha256Digest]design.AssetRecord{}
	if len(sha256s) == 0 {
		return known, nil
	}
	assets, err := s.Assets.FindOwnedBySha256s(ctx, owner, sha256s)
	if err != nil {
		return nil, err
	}
	for _, a := range assets {
		known[a.Sha256] = a
	}
	return known, nil
}

func (s *designs) RegisterAsset(ctx context.Context, cmd design.RegisterAssetCmd) (*design.AssetRecord, error) {
	record := &design.AssetRecord{
		Id:          design.AssetIdOf(cmd.Sha256),
		Sha256:      cmd.Sha256,
		StorageKey:  cmd.StorageKey,
		FileName:    cmd.FileName,
		Format:      cmd.Format,
		PixelWidth:  max(1, cmd.PixelWidth),
		PixelHeight: max(1, cmd.PixelHeight),
		Size:        cmd.Size,
		CreatedAt:   shared.Now(ctx),
	}
	if err := s.Assets.Save(ctx, record, cmd.Owner); err != nil {
		return nil, err
	}
	return record, nil
}

func (s *designs) GetAsset(ctx context.Context, id design.AssetId, requester shared.Shopper) (*design.AssetRecord, error) {
	a, err := s.Assets.FindOwnedById(ctx, requester, id)
	if err == nil && a == nil {
		err = design.AssetNotFound{AssetId: id}
	}
	return a, err
}

func (s *designs) OpenAsset(ctx context.Context, id design.AssetId, requester shared.Shopper) (*design.AssetRecord, *shared.BlobContent, error) {
	record, err := s.GetAsset(ctx, id, requester)
	if err != nil {
		return nil, nil, err
	}
	content, err := openBlob(ctx, s.blobs, record.StorageKey)
	if err != nil {
		return nil, nil, err
	}
	if content == nil {
		return nil, nil, design.AssetNotFound{AssetId: id}
	}
	return record, content, nil
}

func (s *designs) CreateSnapshot(ctx context.Context, cmd design.CreateSnapshotCmd) (*design.Snapshot, error) {
	p, err := s.Get(ctx, cmd.DesignId, cmd.Requester)
	if err != nil {
		return nil, err
	}
	document := p.Document.PruneAssets()
	if pending := document.PendingUploads(); len(pending) > 0 {
		return nil, design.PendingAssetUploads{DesignId: cmd.DesignId, AssetIds: pending}
	}
	snapshot := &design.Snapshot{
		Id:             cmd.SnapshotId,
		DesignId:       p.Id,
		SourceRevision: p.Revision,
		Name:           p.Name,
		Document:       document,
		OrderId:        cmd.OrderId,
		LineIndex:      cmd.LineIndex,
		ComponentKey:   cmd.ComponentKey,
		ArtworkId:      cmd.ArtworkId,
		CreatedAt:      shared.Now(ctx),
	}
	if err := s.Snapshots.Insert(ctx, snapshot); err != nil {
		return nil, err
	}
	s.bus.Publish(ctx, design.SnapshotCreated{
		SnapshotId:   snapshot.Id,
		DesignId:     snapshot.DesignId,
		OrderId:      snapshot.OrderId,
		LineIndex:    snapshot.LineIndex,
		ComponentKey: snapshot.ComponentKey,
		ArtworkId:    snapshot.ArtworkId,
		At:           snapshot.CreatedAt,
	})
	return snapshot, nil
}

func (s *designs) GetSnapshot(ctx context.Context, id shared.DesignSnapshotId) (*design.Snapshot, error) {
	return findSnapshot(ctx, s.Repositories, id)
}

func (s *designs) ListSnapshotsByOrder(ctx context.Context, orderId shared.OrderId) ([]*design.Snapshot, error) {
	return s.Snapshots.FindByOrder(ctx, orderId)
}
