//! mp-artwork — Rust port of `modules/artwork` (`01-c-core`, `02-o-memory`, `02-o-db`) and the artwork encodings
//! of `modules/json/ArtworkCodecs.scala`. See `README.md` for the public API.

pub mod core;
pub mod db;
pub mod error;
pub mod events;
pub mod memory;
pub mod model;
pub mod policy;
pub mod service;
pub mod uploads;

pub use crate::core::ArtworkSubmission;
pub use error::ArtworkError;
pub use events::{ArtworkApproved, ArtworkChangesRequested, ArtworkRejected, ArtworkUploaded};
pub use model::{
    ArtworkOwner, ArtworkRevision, ArtworkSource, ArtworkStatus, ArtworkSubmissionView,
    AssetFileMetadata, CheckOutcome, ColorSpace, ExtractedFileSpecs, PreflightCheckKind,
    PreflightCheckResult, PreflightReport, PreflightRequirement, StoredFile, Uploader,
};
pub use policy::{ArtworkStoragePolicy, ArtworkTierLimits};
pub use service::{ArtworkService, DestinationKey, UploadArtworkCmd, UploadRevisionCmd};
pub use uploads::{
    BeginUploadCmd, FileUpload, PartNumber, ReceivedUpload, StagingArea, UploadId, UploadOwner,
    UploadParts, UploadProgress, UploadPurpose, UploadTarget, UploadTicket,
};

#[cfg(test)]
mod tests;
