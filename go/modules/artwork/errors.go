package artwork

import (
	"fmt"
	"strings"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

// Error is a refusal by the artwork context. Any other error it returns is an infrastructure failure.
type Error interface {
	error
	artworkError()
}

type (
	NotFound struct {
		Id shared.ArtworkId `json:"id"`
	}
	InvalidVersionIndex struct {
		VersionIndex int `json:"versionIndex"`
	}
	CannotApproveFailedPreflight struct {
		Id shared.ArtworkId `json:"id"`
	}
	AlreadyFinalized struct {
		Id     shared.ArtworkId `json:"id"`
		Status Status           `json:"status"`
	}
	CannotDeleteNonDraft struct {
		Id    shared.ArtworkId `json:"id"`
		Owner Owner            `json:"owner"`
	}
	TooManyRevisions struct {
		Id  shared.ArtworkId `json:"id"`
		Max int              `json:"max"`
	}
	NotADraft struct {
		Id    shared.ArtworkId `json:"id"`
		Owner Owner            `json:"owner"`
	}
	// FileRejected means the bytes break the storage policy.
	FileRejected struct {
		Reason shared.ContentRejection `json:"reason"`
	}
	// FileTooLarge refuses the announced size, before any byte is sent.
	FileTooLarge struct {
		Size shared.ByteSize `json:"size"`
		Max  shared.ByteSize `json:"max"`
	}
	// UploadNotFound also answers for an upload of someone else, so that its existence is not revealed.
	UploadNotFound struct {
		Id UploadId `json:"id"`
	}
	UploadExpired struct {
		Id UploadId `json:"id"`
	}
	UploadNotReceived struct {
		Id UploadId `json:"id"`
	}
	UploadAlreadyReceived struct {
		Id UploadId `json:"id"`
	}
	// UploadTransferMismatch refuses a part of an upload whose bytes go straight to the store.
	UploadTransferMismatch struct {
		Id UploadId `json:"id"`
	}
	TooManyOpenUploads struct {
		Max int `json:"max"`
	}
	UnexpectedPart struct {
		Id       UploadId   `json:"id"`
		Part     PartNumber `json:"part"`
		Expected PartNumber `json:"expected"`
	}
	UploadPurposeMismatch struct {
		Id       UploadId      `json:"id"`
		Expected UploadPurpose `json:"expected"`
	}
	// StorageUnavailable means the blob store failed; retrying may help.
	StorageUnavailable struct {
		Detail string `json:"detail"`
	}
)

var _ = wire.Register(
	wire.Case[NotFound, Error]("NotFound"),
	wire.Case[InvalidVersionIndex, Error]("InvalidVersionIndex"),
	wire.Case[CannotApproveFailedPreflight, Error]("CannotApproveFailedPreflight"),
	wire.Case[AlreadyFinalized, Error]("AlreadyFinalized"),
	wire.Case[CannotDeleteNonDraft, Error]("CannotDeleteNonDraft"),
	wire.Case[TooManyRevisions, Error]("TooManyRevisions"),
	wire.Case[NotADraft, Error]("NotADraft"),
	wire.Case[FileRejected, Error]("FileRejected"),
	wire.Case[FileTooLarge, Error]("FileTooLarge"),
	wire.Case[UploadNotFound, Error]("UploadNotFound"),
	wire.Case[UploadExpired, Error]("UploadExpired"),
	wire.Case[UploadNotReceived, Error]("UploadNotReceived"),
	wire.Case[UploadAlreadyReceived, Error]("UploadAlreadyReceived"),
	wire.Case[UploadTransferMismatch, Error]("UploadTransferMismatch"),
	wire.Case[TooManyOpenUploads, Error]("TooManyOpenUploads"),
	wire.Case[UnexpectedPart, Error]("UnexpectedPart"),
	wire.Case[UploadPurposeMismatch, Error]("UploadPurposeMismatch"),
	wire.Case[StorageUnavailable, Error]("StorageUnavailable"),
)

func (NotFound) artworkError()                     {}
func (InvalidVersionIndex) artworkError()          {}
func (CannotApproveFailedPreflight) artworkError() {}
func (AlreadyFinalized) artworkError()             {}
func (CannotDeleteNonDraft) artworkError()         {}
func (TooManyRevisions) artworkError()             {}
func (NotADraft) artworkError()                    {}
func (FileRejected) artworkError()                 {}
func (FileTooLarge) artworkError()                 {}
func (UploadNotFound) artworkError()               {}
func (UploadExpired) artworkError()                {}
func (UploadNotReceived) artworkError()            {}
func (UploadAlreadyReceived) artworkError()        {}
func (UploadTransferMismatch) artworkError()       {}
func (TooManyOpenUploads) artworkError()           {}
func (UnexpectedPart) artworkError()               {}
func (UploadPurposeMismatch) artworkError()        {}
func (StorageUnavailable) artworkError()           {}

func (e NotFound) Error() string {
	return fmt.Sprintf("Artwork '%s' not found", e.Id)
}

func (e InvalidVersionIndex) Error() string {
	return fmt.Sprintf("Artwork version index must be >= 1, got %d", e.VersionIndex)
}

func (e CannotApproveFailedPreflight) Error() string {
	return fmt.Sprintf("Artwork '%s' has failed preflight checks and cannot be approved without override", e.Id)
}

func (e AlreadyFinalized) Error() string {
	return fmt.Sprintf("Artwork '%s' is already finalized in status %s", e.Id, shared.ShowCase(e.Status))
}

func (e CannotDeleteNonDraft) Error() string {
	return fmt.Sprintf("Artwork '%s' belongs to %s and cannot be deleted as a draft", e.Id, showOwner(e.Owner))
}

func (e TooManyRevisions) Error() string {
	return fmt.Sprintf("Artwork '%s' already has the maximum of %d revisions", e.Id, e.Max)
}

func (e NotADraft) Error() string {
	return fmt.Sprintf("Artwork '%s' is no longer a draft (owner: %s)", e.Id, showOwner(e.Owner))
}

func (e FileRejected) Error() string { return e.Reason.V.Error() }

func (e FileTooLarge) Error() string {
	return fmt.Sprintf("The file is %s, more than the maximum of %s", e.Size, e.Max)
}

func (e UploadNotFound) Error() string {
	return fmt.Sprintf("Upload '%s' not found", e.Id)
}

func (e UploadExpired) Error() string {
	return fmt.Sprintf("Upload '%s' has expired; please upload the file again", e.Id)
}

func (e UploadNotReceived) Error() string {
	return fmt.Sprintf("The file of upload '%s' has not been received", e.Id)
}

func (e UploadAlreadyReceived) Error() string {
	return fmt.Sprintf("The file of upload '%s' was already received", e.Id)
}

func (e UploadTransferMismatch) Error() string {
	return fmt.Sprintf("Upload '%s' is sent straight to the file store, not through the API", e.Id)
}

func (e TooManyOpenUploads) Error() string {
	return fmt.Sprintf("Too many uploads in progress (at most %d); finish or wait for some of them first", e.Max)
}

func (e UnexpectedPart) Error() string {
	return fmt.Sprintf("Upload '%s' expects part %d next, not part %d", e.Id, e.Expected, e.Part)
}

func (e UploadPurposeMismatch) Error() string {
	return fmt.Sprintf("Upload '%s' is not a %s file", e.Id, strings.ToLower(string(e.Expected)))
}

func (e StorageUnavailable) Error() string {
	return fmt.Sprintf("File storage is unavailable: %s", e.Detail)
}

// showOwner renders the shopper of a draft too, which [shared.ShowCase] does not.
func showOwner(o Owner) string {
	if d, ok := o.V.(Draft); ok {
		return "Draft(" + shared.ShowCase(d.Shopper) + ")"
	}
	return shared.ShowCase(o)
}
