package core

import (
	"fmt"

	"mpbuilder/modules/artwork"
	"mpbuilder/shared"
)

// UploadState is how far the bytes of a staged upload got: [Receiving], [Received] or [Claiming]. States are
// comparable with ==.
//
//	through the API:  Receiving(0) ─ part k → Receiving(k+1) ─ last part, assembled and verified → Received
//	                  a refused file discards the parts and goes back to Receiving(0)
//	direct:           Receiving(0) ─ claim moves the object out of the client's reach and verifies it → Received
//	both:             Received ─ claim → Claiming ─ bytes moved, submission recorded → record removed
//	                  a failed claim moves the bytes back and returns to Received
type UploadState interface{ uploadState() }

type (
	// Receiving has stored the parts before Next. A direct upload stays at part 0 until it is claimed.
	Receiving struct{ Next artwork.PartNumber }
	Received  struct{ Content shared.VerifiedContent }
	// Claiming is reserved by one claim. If that never finishes, the upload is purged when it expires.
	Claiming struct{ Content shared.VerifiedContent }
)

func (Receiving) uploadState() {}
func (Received) uploadState()  {}
func (Claiming) uploadState()  {}

// StagedUpload is a file announced by its owner and not yet claimed.
type StagedUpload struct {
	Id           artwork.UploadId
	Owner        artwork.UploadOwner
	Purpose      artwork.UploadPurpose
	FileName     shared.NonEmptyString
	DeclaredSize shared.ByteSize
	// PartSize is fixed when the upload begins, so a policy change does not re-split it. Nil for a direct upload.
	PartSize  *shared.ByteSize
	State     UploadState
	CreatedAt shared.Instant
	ExpiresAt shared.Instant
}

func (u *StagedUpload) IsExpired(now shared.Instant) bool { return !now.Before(u.ExpiresAt) }

// parts is only for uploads through the API.
func (u *StagedUpload) parts() artwork.UploadParts {
	return artwork.UploadParts{Total: u.DeclaredSize, PartSize: *u.PartSize}
}

// acceptPart checks whether sender may send the part now and returns the size it must have.
func (u *StagedUpload) acceptPart(sender artwork.UploadOwner, part artwork.PartNumber, now shared.Instant) (shared.ByteSize, error) {
	if err := u.checkUsable(sender, now); err != nil {
		return 0, err
	}
	if u.PartSize == nil {
		return 0, artwork.UploadTransferMismatch{Id: u.Id}
	}
	state, ok := u.State.(Receiving)
	if !ok {
		return 0, artwork.UploadAlreadyReceived{Id: u.Id}
	}
	size, exists := u.parts().SizeOf(part)
	if !exists || part != state.Next && part+1 != state.Next {
		return 0, artwork.UnexpectedPart{Id: u.Id, Part: part, Expected: state.Next}
	}
	return size, nil
}

// replayed returns the content of a received upload when part is its last one, sent again.
func (u *StagedUpload) replayed(sender artwork.UploadOwner, part artwork.PartNumber, now shared.Instant) (shared.VerifiedContent, bool) {
	state, ok := u.State.(Received)
	ok = ok && u.checkUsable(sender, now) == nil && u.PartSize != nil && u.parts().IsLast(part)
	return state.Content, ok
}

// conflict is why part lost the race against another request that changed the state to the present one.
func (u *StagedUpload) conflict(part artwork.PartNumber) error {
	if state, ok := u.State.(Receiving); ok {
		return artwork.UnexpectedPart{Id: u.Id, Part: part, Expected: state.Next}
	}
	return artwork.UploadAlreadyReceived{Id: u.Id}
}

func (u *StagedUpload) checkClaim(claimant artwork.UploadOwner, purpose artwork.UploadPurpose, now shared.Instant) error {
	if err := u.checkUsable(claimant, now); err != nil {
		return err
	}
	if u.Purpose != purpose {
		return artwork.UploadPurposeMismatch{Id: u.Id, Expected: purpose}
	}
	return nil
}

func (u *StagedUpload) checkUsable(caller artwork.UploadOwner, now shared.Instant) error {
	if caller != u.Owner {
		return artwork.UploadNotFound{Id: u.Id}
	}
	if u.IsExpired(now) {
		return artwork.UploadExpired{Id: u.Id}
	}
	return nil
}

// stagingKey holds the whole file, assembled from the parts or written by the client of a direct upload.
func stagingKey(id artwork.UploadId) shared.BlobKey {
	return shared.BlobKey(artwork.StagingFolder + "/" + string(id))
}

// quarantineKey is where a direct upload is verified and kept. No presigned request names it, so the client cannot
// change the bytes any more.
func quarantineKey(id artwork.UploadId) shared.BlobKey { return stagingKey(id) + ".claimed" }

// partKey is a sibling of the staging key: a file system cannot hold a file and a folder of the same name.
func partKey(id artwork.UploadId, part artwork.PartNumber) shared.BlobKey {
	return stagingKey(id) + shared.BlobKey(fmt.Sprintf(".part%d", part))
}

// receivedKey is where the verified bytes of a Received upload are.
func (u *StagedUpload) receivedKey() shared.BlobKey {
	if u.PartSize == nil {
		return quarantineKey(u.Id)
	}
	return stagingKey(u.Id)
}

func (u *StagedUpload) partKeys() []shared.BlobKey {
	if u.PartSize == nil {
		return nil
	}
	keys := make([]shared.BlobKey, u.parts().Count())
	for i := range keys {
		keys[i] = partKey(u.Id, artwork.PartNumber(i))
	}
	return keys
}

// allKeys is every key that may hold bytes of the upload, whatever its state.
func (u *StagedUpload) allKeys() []shared.BlobKey {
	return append(u.partKeys(), stagingKey(u.Id), quarantineKey(u.Id))
}
