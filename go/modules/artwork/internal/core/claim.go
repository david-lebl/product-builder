package core

import (
	"context"
	"errors"
	"fmt"
	"log/slog"

	"mpbuilder/modules/artwork"
	"mpbuilder/shared"
)

func (s *service) Upload(ctx context.Context, cmd artwork.UploadArtworkCmd) (*artwork.SubmissionView, error) {
	now := shared.Now(ctx)
	target := revisionFiles{cmd.ArtworkId, 1}
	sub, err := s.recordClaim(ctx, target, cmd.File, cmd.UploadedBy, now, func(file artwork.AssetFileMetadata) (*artwork.Submission, error) {
		return newSubmission(cmd, file, now)
	})
	if err != nil {
		return nil, err
	}
	s.publishUploaded(ctx, sub, now)
	return view(sub), nil
}

func (s *service) UploadRevision(ctx context.Context, cmd artwork.UploadRevisionCmd) (*artwork.SubmissionView, error) {
	now := shared.Now(ctx)
	existing, err := s.find(ctx, cmd.ArtworkId)
	if err != nil {
		return nil, err
	}
	if err := checkRevisable(existing, &s.policy, cmd.Uploader); err != nil {
		return nil, err
	}
	target := revisionFiles{cmd.ArtworkId, len(existing.Revisions) + 1}
	sub, err := s.recordClaim(ctx, target, cmd.File, cmd.UploadedBy, now, func(file artwork.AssetFileMetadata) (*artwork.Submission, error) {
		return withRevision(existing, newRevision(target.number, file, cmd.ExtractedSpecs, cmd.Requirement, now)), nil
	})
	if err != nil {
		return nil, err
	}
	s.publishUploaded(ctx, sub, now)
	return view(sub), nil
}

// revisionFiles is the revision that claimed files will belong to.
type revisionFiles struct {
	artworkId shared.ArtworkId
	number    int
}

// key cannot be guessed and does not contain the client's file name. It stays the same when a draft becomes an order's
// artwork.
func (r revisionFiles) key(id artwork.UploadId) (shared.BlobKey, error) {
	return shared.NewBlobKey(fmt.Sprintf("artwork/%s/r%d-%s", r.artworkId, r.number, id))
}

// claim is a staged upload whose verified bytes move from source to target.
type claim struct {
	upload         *StagedUpload
	source, target shared.BlobKey
	content        shared.VerifiedContent
}

func (c *claim) stored() artwork.StoredFile {
	return artwork.StoredFile{Key: c.target, Format: c.content.Format, Size: c.content.Size, Sha256: c.content.Sha256}
}

// recordClaim claims the uploads of file and saves the submission that build makes of them. Nothing is claimed when an
// upload may not be claimed or build refuses; when the bytes cannot be moved or the submission cannot be saved, the
// uploads become claimable again.
func (s *service) recordClaim(ctx context.Context, target revisionFiles, file artwork.FileUpload, claimant artwork.UploadOwner, now shared.Instant, build func(artwork.AssetFileMetadata) (*artwork.Submission, error)) (*artwork.Submission, error) {
	original, err := s.claimable(ctx, file.Original, artwork.PurposeOriginal, claimant, now)
	if err != nil {
		return nil, err
	}
	staged := []*StagedUpload{original}
	if file.Preview != nil {
		preview, err := s.claimable(ctx, *file.Preview, artwork.PurposePreview, claimant, now)
		if err != nil {
			return nil, err
		}
		staged = append(staged, preview)
	}
	claims := make([]*claim, len(staged))
	for i, u := range staged {
		key, err := target.key(u.Id)
		if err != nil {
			return nil, storageError(ctx, err)
		}
		if claims[i], err = s.verified(ctx, u); err != nil {
			return nil, err
		}
		claims[i].target = key
	}
	files := artwork.AssetFileMetadata{FileName: original.FileName, Original: claims[0].stored()}
	if len(claims) > 1 {
		files.Preview = shared.Ptr(claims[1].stored())
	}
	sub, err := build(files)
	if err != nil {
		return nil, err
	}

	// From here on the claim runs to its end: cancelled halfway, it could not know what was committed.
	ctx = context.WithoutCancel(ctx)
	if err := s.reserve(ctx, claims); err != nil {
		return nil, err
	}
	recorded := false
	defer func() {
		if !recorded {
			s.release(ctx, claims)
		}
	}()
	for _, c := range claims {
		if _, err := s.blobs.Move(ctx, c.source, c.target, c.content.Format.MediaType()); err != nil {
			return nil, storageError(ctx, err)
		}
	}
	if err := s.Submissions.Save(ctx, sub); err != nil {
		return nil, err
	}
	recorded = true
	s.forget(ctx, claims)
	return sub, nil
}

// claimable finds an upload that claimant may claim for purpose.
func (s *service) claimable(ctx context.Context, id artwork.UploadId, purpose artwork.UploadPurpose, claimant artwork.UploadOwner, now shared.Instant) (*StagedUpload, error) {
	staged, err := s.findUpload(ctx, id)
	if err != nil {
		return nil, err
	}
	return staged, staged.checkClaim(claimant, purpose, now)
}

// verified prepares the claim of an upload, except for its target. A direct upload is verified now. An upload reserved
// by another claim is reported as missing.
func (s *service) verified(ctx context.Context, staged *StagedUpload) (*claim, error) {
	switch state := staged.State.(type) {
	case Received:
		return &claim{upload: staged, source: staged.receivedKey(), content: state.Content}, nil
	case Claiming:
		return nil, artwork.UploadNotFound{Id: staged.Id}
	}
	if staged.PartSize != nil {
		return nil, artwork.UploadNotReceived{Id: staged.Id}
	}
	content, err := s.verifyDirect(ctx, staged)
	if err != nil {
		return nil, err
	}
	return &claim{upload: staged, source: staged.receivedKey(), content: *content}, nil
}

// verifyDirect verifies the object a client sent straight to the store, after moving it where the client cannot replace
// it. A refused file is deleted, and the client may send another one until the upload expires.
func (s *service) verifyDirect(ctx context.Context, staged *StagedUpload) (*shared.VerifiedContent, error) {
	quarantine := quarantineKey(staged.Id)
	_, err := s.blobs.Move(ctx, stagingKey(staged.Id), quarantine, shared.MediaOctetStream)
	// Nothing to move: never sent, or moved by an earlier attempt that did not finish.
	if _, missing := errors.AsType[shared.BlobNotFound](err); err != nil && !missing {
		return nil, storageError(ctx, err)
	}
	object, err := s.blobs.Open(ctx, quarantine)
	if err != nil {
		return nil, storageError(ctx, err)
	}
	if object == nil {
		return nil, artwork.UploadNotReceived{Id: staged.Id}
	}
	defer object.Body.Close()
	content, err := shared.Inspect(object.Body, s.policy.ContentRules(staged.Purpose, staged.DeclaredSize))
	if err != nil {
		if _, refused := shared.AsRejection(err); refused {
			s.deleteFiles(ctx, []shared.BlobKey{quarantine})
		}
		return nil, storageError(ctx, err)
	}
	recorded, err := s.Uploads.Transition(ctx, staged.Id, staged.State, Received{content})
	if err == nil && !recorded {
		err = artwork.UploadNotFound{Id: staged.Id}
	}
	return &content, err
}

// reserve takes all the uploads or none: of two concurrent claims only one wins, and the other finds the upload missing.
func (s *service) reserve(ctx context.Context, claims []*claim) error {
	for i, c := range claims {
		reserved, err := s.Uploads.Transition(ctx, c.upload.Id, Received{c.content}, Claiming{c.content})
		if err == nil && !reserved {
			err = artwork.UploadNotFound{Id: c.upload.Id}
		}
		if err != nil {
			for _, taken := range claims[:i] {
				s.unreserve(ctx, taken)
			}
			return err
		}
	}
	return nil
}

func (s *service) unreserve(ctx context.Context, c *claim) {
	if _, err := s.Uploads.Transition(ctx, c.upload.Id, Claiming{c.content}, Received{c.content}); err != nil {
		slog.WarnContext(ctx, "cannot release an upload", "upload", c.upload.Id, "error", err)
	}
}

// release undoes a failed claim as far as possible. An upload whose bytes cannot be moved back stays reserved until it
// is purged.
func (s *service) release(ctx context.Context, claims []*claim) {
	for _, c := range claims {
		moved, err := s.blobs.Stat(ctx, c.target)
		if err == nil && moved != nil {
			_, err = s.blobs.Move(ctx, c.target, c.source, shared.MediaOctetStream)
		}
		if err != nil {
			slog.WarnContext(ctx, "cannot move the file of an upload back", "upload", c.upload.Id, "error", err)
			continue
		}
		s.unreserve(ctx, c)
	}
}

// forget deletes the records of claimed uploads and whatever is left under their staging keys: late parts, or bytes a
// client sent to its direct-upload URL again. The claim itself is recorded by now, so a failure only leaves something to
// purge.
func (s *service) forget(ctx context.Context, claims []*claim) {
	for _, c := range claims {
		if _, err := s.Uploads.Remove(ctx, c.upload.Id); err != nil {
			slog.WarnContext(ctx, "cannot remove a claimed upload", "upload", c.upload.Id, "error", err)
		}
		s.deleteFiles(ctx, c.upload.allKeys())
	}
}

func (s *service) ClaimDesignAssetUpload(ctx context.Context, id artwork.UploadId, owner artwork.UploadOwner, destination func(shared.Sha256Digest) (shared.BlobKey, error)) (shared.NonEmptyString, artwork.StoredFile, error) {
	var none artwork.StoredFile
	staged, err := s.claimable(ctx, id, artwork.PurposeDesignAsset, owner, shared.Now(ctx))
	if err != nil {
		return "", none, err
	}
	c, err := s.verified(ctx, staged)
	if err != nil {
		return "", none, err
	}
	if c.target, err = destination(c.content.Sha256); err != nil {
		return "", none, storageError(ctx, err)
	}
	ctx = context.WithoutCancel(ctx) // as in recordClaim
	claims := []*claim{c}
	if err := s.reserve(ctx, claims); err != nil {
		return "", none, err
	}
	existing, err := s.blobs.Stat(ctx, c.target)
	if err == nil && existing == nil {
		_, err = s.blobs.Move(ctx, c.source, c.target, c.content.Format.MediaType())
	}
	if err != nil {
		// Unlike release, never take bytes back from the target: designs with the same photo share it.
		if left, statErr := s.blobs.Stat(ctx, c.source); statErr == nil && left != nil {
			s.unreserve(ctx, c)
		}
		return "", none, storageError(ctx, err)
	}
	s.forget(ctx, claims)
	return staged.FileName, c.stored(), nil
}
