package core

import (
	"context"

	"mpbuilder/modules/artwork"
	"mpbuilder/shared"
)

type service struct {
	Repositories
	bus     *shared.EventBus
	blobs   shared.BlobStorage
	policy  artwork.StoragePolicy
	direct  shared.DirectUploads
	senders senders
}

// NewService is the artwork service over any blob store. With direct (nil otherwise) clients send whole files straight
// to the store, and they are verified when claimed; without it the bytes come through ReceiveUpload.
func NewService(r Repositories, bus *shared.EventBus, blobs shared.BlobStorage, policy artwork.StoragePolicy, direct shared.DirectUploads) artwork.Service {
	return &service{Repositories: r, bus: bus, blobs: blobs, policy: policy, direct: direct}
}

func (s *service) find(ctx context.Context, id shared.ArtworkId) (*artwork.Submission, error) {
	sub, err := s.Submissions.FindById(ctx, id)
	if err == nil && sub == nil {
		err = artwork.NotFound{Id: id}
	}
	return sub, err
}

// update stores what change makes of a submission.
func (s *service) update(ctx context.Context, id shared.ArtworkId, change func(*artwork.Submission) (*artwork.Submission, error)) (*artwork.Submission, error) {
	sub, err := s.find(ctx, id)
	if err != nil {
		return nil, err
	}
	changed, err := change(sub)
	if err != nil {
		return nil, err
	}
	return changed, s.Submissions.Save(ctx, changed)
}

func (s *service) RunPreflight(ctx context.Context, id shared.ArtworkId, requirement artwork.PreflightRequirement) (*artwork.SubmissionView, error) {
	return viewed(s.update(ctx, id, func(sub *artwork.Submission) (*artwork.Submission, error) {
		return withPreflight(sub, requirement, shared.Now(ctx)), nil
	}))
}

func (s *service) Approve(ctx context.Context, id shared.ArtworkId, operator shared.EmployeeId, override bool) (*artwork.SubmissionView, error) {
	now := shared.Now(ctx)
	sub, err := s.update(ctx, id, func(sub *artwork.Submission) (*artwork.Submission, error) {
		return approve(sub, operator, override, now)
	})
	if err != nil {
		return nil, err
	}
	s.bus.Publish(ctx, artwork.Approved{ArtworkId: sub.Id, Owner: sub.Owner, ApprovedBy: operator, At: now})
	return view(sub), nil
}

func (s *service) RequestChanges(ctx context.Context, id shared.ArtworkId, notes shared.NonEmptyString) (*artwork.SubmissionView, error) {
	sub, err := s.update(ctx, id, func(sub *artwork.Submission) (*artwork.Submission, error) {
		return requestChanges(sub, notes)
	})
	if err != nil {
		return nil, err
	}
	s.bus.Publish(ctx, artwork.ChangesRequested{
		ArtworkId: sub.Id, Owner: sub.Owner, ComponentKey: sub.ComponentKey, Notes: notes, At: shared.Now(ctx),
	})
	return view(sub), nil
}

func (s *service) Reject(ctx context.Context, id shared.ArtworkId, operator shared.EmployeeId, reason shared.NonEmptyString) (*artwork.SubmissionView, error) {
	sub, err := s.update(ctx, id, func(sub *artwork.Submission) (*artwork.Submission, error) {
		return reject(sub, reason)
	})
	if err != nil {
		return nil, err
	}
	s.bus.Publish(ctx, artwork.Rejected{
		ArtworkId: sub.Id, Owner: sub.Owner, ComponentKey: sub.ComponentKey, RejectedBy: operator, Reason: reason,
		At: shared.Now(ctx),
	})
	return view(sub), nil
}

func (s *service) ReassignOwner(ctx context.Context, id shared.ArtworkId, newOwner artwork.Owner) (*artwork.SubmissionView, error) {
	return viewed(s.update(ctx, id, func(sub *artwork.Submission) (*artwork.Submission, error) {
		// Artwork of an order must never move to another one.
		if !artwork.IsDraft(sub.Owner) {
			return nil, artwork.NotADraft{Id: id, Owner: sub.Owner}
		}
		return withOwner(sub, newOwner), nil
	}))
}

func (s *service) AttachDesignSnapshot(ctx context.Context, id shared.ArtworkId, snapshot shared.DesignSnapshotId) (*artwork.SubmissionView, error) {
	return viewed(s.update(ctx, id, func(sub *artwork.Submission) (*artwork.Submission, error) {
		return withDesignSnapshot(sub, snapshot), nil
	}))
}

func (s *service) CopyDraft(ctx context.Context, sourceId, newId shared.ArtworkId) (*artwork.SubmissionView, error) {
	source, err := s.find(ctx, sourceId)
	if err != nil {
		return nil, err
	}
	if !artwork.IsDraft(source.Owner) {
		return nil, artwork.NotADraft{Id: sourceId, Owner: source.Owner}
	}
	now := shared.Now(ctx)
	revision := *source.Latest()
	revision.RevisionNumber, revision.UploadedAt = 1, now
	var copied []shared.BlobKey
	recorded := false
	defer func() {
		if !recorded {
			s.deleteFiles(ctx, copied)
		}
	}()
	copyFile := func(file artwork.StoredFile) (artwork.StoredFile, error) {
		to, err := shared.NewBlobKey("artwork/" + string(newId) + "/" + file.Key.FileName())
		if err != nil {
			return file, storageError(ctx, err)
		}
		if _, err := s.blobs.Copy(ctx, file.Key, to); err != nil {
			return file, storageError(ctx, err)
		}
		copied = append(copied, to)
		file.Key = to
		return file, nil
	}
	if revision.File.Original, err = copyFile(revision.File.Original); err != nil {
		return nil, err
	}
	if p := revision.File.Preview; p != nil {
		preview, err := copyFile(*p)
		if err != nil {
			return nil, err
		}
		revision.File.Preview = &preview
	}
	draft := *source
	draft.Id, draft.Revisions = newId, []artwork.Revision{revision}
	// Not cancellable: after an interrupted commit it is unknown whether the files are still needed.
	if err := s.Submissions.Save(context.WithoutCancel(ctx), &draft); err != nil {
		return nil, err
	}
	recorded = true
	s.publishUploaded(ctx, &draft, now)
	return view(&draft), nil
}

func (s *service) DeleteDraft(ctx context.Context, id shared.ArtworkId) error {
	sub, err := s.find(ctx, id)
	if err != nil {
		return err
	}
	if !artwork.IsDraft(sub.Owner) {
		return artwork.CannotDeleteNonDraft{Id: id, Owner: sub.Owner}
	}
	if err := s.Submissions.Delete(ctx, id); err != nil {
		return err
	}
	for _, r := range sub.Revisions {
		for _, f := range r.File.StoredFiles() {
			s.deleteFiles(ctx, []shared.BlobKey{f.Key})
		}
	}
	return nil
}

func (s *service) TransferDrafts(ctx context.Context, from, to shared.Shopper) (int, error) {
	drafts, err := s.Submissions.FindByOwner(ctx, artwork.DraftOf(from))
	if err != nil {
		return 0, err
	}
	for _, d := range drafts {
		if err := s.Submissions.Save(ctx, withOwner(d, artwork.DraftOf(to))); err != nil {
			return 0, err
		}
	}
	_, err = s.Uploads.TransferOwner(ctx, artwork.ByShopper(from), artwork.ByShopper(to))
	return len(drafts), err
}

func (s *service) GetById(ctx context.Context, id shared.ArtworkId) (*artwork.SubmissionView, error) {
	return viewed(s.find(ctx, id))
}

func (s *service) ListByOwner(ctx context.Context, owner artwork.Owner) ([]*artwork.SubmissionView, error) {
	subs, err := s.Submissions.FindByOwner(ctx, owner)
	if err != nil {
		return nil, err
	}
	views := make([]*artwork.SubmissionView, len(subs))
	for i, sub := range subs {
		views[i] = view(sub)
	}
	return views, nil
}

func (s *service) publishUploaded(ctx context.Context, sub *artwork.Submission, now shared.Instant) {
	s.bus.Publish(ctx, artwork.Uploaded{
		ArtworkId: sub.Id, Owner: sub.Owner, ComponentKey: sub.ComponentKey,
		RevisionNumber: sub.Latest().RevisionNumber, At: now,
	})
}

// storageError turns a failure of the blob store into a refusal: rejected bytes are the client's fault, the rest is
// the store's.
func storageError(ctx context.Context, err error) error {
	if reason, ok := shared.AsRejection(err); ok {
		return artwork.FileRejected{Reason: reason}
	}
	if ctx.Err() != nil {
		return err
	}
	return artwork.StorageUnavailable{Detail: err.Error()}
}

// deleteFiles also runs for a cancelled request.
func (s *service) deleteFiles(ctx context.Context, keys []shared.BlobKey) {
	ctx = context.WithoutCancel(ctx)
	for _, key := range keys {
		_ = s.blobs.Delete(ctx, key) // a failure only leaves an orphan behind
	}
}
