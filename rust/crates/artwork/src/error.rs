//! Scala `ArtworkError` (+ its `ArtworkCodecs` encoding: wrapped `{"Case": {…}}`).

use serde::{Deserialize, Serialize};

use mp_shared::{ArtworkId, ByteSize, ContentRejection};

use crate::model::{ArtworkOwner, ArtworkStatus};
use crate::uploads::{PartNumber, UploadId, UploadPurpose};

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, thiserror::Error)]
#[serde(rename_all_fields = "camelCase")]
#[error("{}", self.message())]
pub enum ArtworkError {
    NotFound {
        id: ArtworkId,
    },
    InvalidVersionIndex {
        version_index: i32,
    },
    CannotApproveFailedPreflight {
        id: ArtworkId,
    },
    AlreadyFinalized {
        id: ArtworkId,
        status: ArtworkStatus,
    },
    CannotDeleteNonDraft {
        id: ArtworkId,
        owner: ArtworkOwner,
    },
    TooManyRevisions {
        id: ArtworkId,
        max: i32,
    },
    NotADraft {
        id: ArtworkId,
        owner: ArtworkOwner,
    },
    /// The bytes break the storage policy (empty, too large, size mismatch, format, unsafe content).
    FileRejected {
        reason: ContentRejection,
    },
    /// The announced size is over the uploader's limit (refused before any byte is sent).
    FileTooLarge {
        size: ByteSize,
        max: ByteSize,
    },
    /// No such upload — also when the caller does not own it, so that its existence is not revealed.
    UploadNotFound {
        id: UploadId,
    },
    UploadExpired {
        id: UploadId,
    },
    /// The upload's bytes have not arrived (yet).
    UploadNotReceived {
        id: UploadId,
    },
    UploadAlreadyReceived {
        id: UploadId,
    },
    /// A part was sent through the API for an upload whose bytes go straight to the store.
    UploadTransferMismatch {
        id: UploadId,
    },
    /// The owner already has the maximum number of open (unclaimed, unexpired) uploads.
    TooManyOpenUploads {
        max: i32,
    },
    /// Parts are accepted in order: `expected` next, or a retry of the one before it.
    UnexpectedPart {
        id: UploadId,
        part: PartNumber,
        expected: PartNumber,
    },
    /// The upload was announced for another purpose (e.g. an original sent as preview).
    UploadPurposeMismatch {
        id: UploadId,
        expected: UploadPurpose,
    },
    /// The blob store failed (not the client's fault; retrying may help).
    StorageUnavailable {
        detail: String,
    },
}

impl ArtworkError {
    /// The Scala `message` text.
    pub fn message(&self) -> String {
        match self {
            ArtworkError::NotFound { id } => format!("Artwork '{id}' not found"),
            ArtworkError::InvalidVersionIndex { version_index } => {
                format!("Artwork version index must be >= 1, got {version_index}")
            }
            ArtworkError::CannotApproveFailedPreflight { id } => format!(
                "Artwork '{id}' has failed preflight checks and cannot be approved without override"
            ),
            ArtworkError::AlreadyFinalized { id, status } => {
                format!("Artwork '{id}' is already finalized in status {status}")
            }
            ArtworkError::CannotDeleteNonDraft { id, owner } => {
                format!("Artwork '{id}' belongs to {owner} and cannot be deleted as a draft")
            }
            ArtworkError::TooManyRevisions { id, max } => {
                format!("Artwork '{id}' already has the maximum of {max} revisions")
            }
            ArtworkError::NotADraft { id, owner } => {
                format!("Artwork '{id}' is no longer a draft (owner: {owner})")
            }
            ArtworkError::FileRejected { reason } => reason.message(),
            ArtworkError::FileTooLarge { size, max } => format!(
                "The file is {}, more than the maximum of {}",
                size.show(),
                max.show()
            ),
            ArtworkError::UploadNotFound { id } => format!("Upload '{id}' not found"),
            ArtworkError::UploadExpired { id } => {
                format!("Upload '{id}' has expired; please upload the file again")
            }
            ArtworkError::UploadNotReceived { id } => {
                format!("The file of upload '{id}' has not been received")
            }
            ArtworkError::UploadAlreadyReceived { id } => {
                format!("The file of upload '{id}' was already received")
            }
            ArtworkError::UploadTransferMismatch { id } => {
                format!("Upload '{id}' is sent straight to the file store, not through the API")
            }
            ArtworkError::TooManyOpenUploads { max } => format!(
                "Too many uploads in progress (at most {max}); finish or wait for some of them first"
            ),
            ArtworkError::UnexpectedPart { id, part, expected } => {
                format!("Upload '{id}' expects part {expected} next, not part {part}")
            }
            ArtworkError::UploadPurposeMismatch { id, expected } => format!(
                "Upload '{id}' is not a {} file",
                expected.name().to_lowercase()
            ),
            ArtworkError::StorageUnavailable { detail } => {
                format!("File storage is unavailable: {detail}")
            }
        }
    }
}
