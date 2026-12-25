//! The artwork module's inbound port (Scala `trait ArtworkService`) and its commands.

use async_trait::async_trait;

use mp_shared::{
    ArtworkId, BlobError, BlobKey, ByteStream, ComponentKey, DesignSnapshotId, EmployeeId,
    NonEmptyString, Sha256Digest, Shopper,
};

use crate::error::ArtworkError;
use crate::model::{
    ArtworkOwner, ArtworkSource, ArtworkSubmissionView, ExtractedFileSpecs, PreflightRequirement,
    StoredFile, Uploader,
};
use crate::uploads::{
    BeginUploadCmd, FileUpload, PartNumber, UploadId, UploadOwner, UploadProgress, UploadTicket,
};

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct UploadArtworkCmd {
    pub artwork_id: ArtworkId,
    pub owner: ArtworkOwner,
    pub component_key: ComponentKey,
    pub file: FileUpload,
    pub extracted_specs: ExtractedFileSpecs,
    pub requirement: Option<PreflightRequirement>,
    pub uploader: Uploader,
    /// Who claims the staged uploads; must be their owner.
    pub uploaded_by: UploadOwner,
    /// Scala default `1`.
    pub version_index: i32,
    /// Scala default `CustomerUpload`.
    pub source: ArtworkSource,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct UploadRevisionCmd {
    pub artwork_id: ArtworkId,
    pub file: FileUpload,
    pub extracted_specs: ExtractedFileSpecs,
    pub requirement: Option<PreflightRequirement>,
    pub uploader: Uploader,
    /// Who claims the staged uploads; must be their owner.
    pub uploaded_by: UploadOwner,
}

/// Where a claimed Design Studio asset goes, given its verified SHA-256 (Scala
/// `Sha256Digest => Either[BlobError.InvalidKey, BlobKey]`).
pub type DestinationKey<'a> =
    &'a (dyn Fn(&Sha256Digest) -> Result<BlobKey, BlobError> + Send + Sync);

/// The artwork module's inbound port.
///
/// Files arrive in two steps, independent of where the bytes travel: [`begin_upload`](Self::begin_upload) stages
/// an upload and says where to send its bytes ([`UploadTarget`](crate::UploadTarget)); [`upload`](Self::upload) /
/// [`upload_revision`](Self::upload_revision) then claim the staged uploads, which moves the verified bytes to the
/// artwork's own keys. Unclaimed uploads expire ([`purge_expired_uploads`](Self::purge_expired_uploads)).
#[async_trait]
pub trait ArtworkService: Send + Sync {
    /// Stages an upload of `cmd.size` bytes (checked against the uploader's limit for its purpose); refused with
    /// `TooManyOpenUploads` while the owner has the policy's maximum of open uploads.
    async fn begin_upload(&self, cmd: BeginUploadCmd) -> Result<UploadTicket, ArtworkError>;

    /// Receives `part` of a `ThroughApi` upload owned by `owner` ([`UploadParts`](crate::UploadParts) of the
    /// policy's part size), streaming `body` into the blob store. Parts arrive in order — the next one, or again the
    /// previous one (a retry) — and must have exactly their expected size; the first one must already be of an
    /// allowed format. The last part completes the upload: the parts are assembled and the whole file is verified
    /// on its way into storage. A refused part is never kept and may be sent again; a refused file discards every
    /// part, and the upload starts over from part 0. Sending the last part again once the upload is complete
    /// answers `Complete` again without storing anything. A request that loses a race with a concurrent one for the
    /// same upload fails with a conflict (`UnexpectedPart` / `UploadAlreadyReceived`).
    async fn receive_upload(
        &self,
        id: &UploadId,
        owner: &UploadOwner,
        part: PartNumber,
        body: ByteStream,
    ) -> Result<UploadProgress, ArtworkError>;

    /// Deletes expired staged uploads and every key that may hold their bytes (best effort), whatever their state.
    /// Returns how many were purged.
    async fn purge_expired_uploads(&self) -> i32;

    /// Claims `cmd.file`'s staged uploads and records the submission. A refused upload leaves no files behind.
    async fn upload(&self, cmd: UploadArtworkCmd) -> Result<ArtworkSubmissionView, ArtworkError>;

    /// Like [`upload`](Self::upload) for a new revision; a revision over the uploader's cap is refused before
    /// anything is claimed.
    async fn upload_revision(
        &self,
        cmd: UploadRevisionCmd,
    ) -> Result<ArtworkSubmissionView, ArtworkError>;

    async fn run_preflight(
        &self,
        artwork_id: &ArtworkId,
        requirement: &PreflightRequirement,
    ) -> Result<ArtworkSubmissionView, ArtworkError>;

    /// Scala default for `override_warnings_or_failures`: `false`.
    async fn approve(
        &self,
        artwork_id: &ArtworkId,
        operator_id: &EmployeeId,
        override_warnings_or_failures: bool,
    ) -> Result<ArtworkSubmissionView, ArtworkError>;

    async fn request_changes(
        &self,
        artwork_id: &ArtworkId,
        notes: NonEmptyString,
    ) -> Result<ArtworkSubmissionView, ArtworkError>;

    async fn reject(
        &self,
        artwork_id: &ArtworkId,
        operator_id: &EmployeeId,
        reason: NonEmptyString,
    ) -> Result<ArtworkSubmissionView, ArtworkError>;

    /// Claims a draft for a new owner (checkout). Fails with `NotADraft` when the artwork is no longer a draft.
    async fn reassign_owner(
        &self,
        artwork_id: &ArtworkId,
        new_owner: ArtworkOwner,
    ) -> Result<ArtworkSubmissionView, ArtworkError>;

    /// Copies a draft's latest revision (stored files included) into a new draft `new_id` of the same owner and
    /// component, keeping its preflight result. Fails with `NotADraft` once the source belongs to an order.
    async fn copy_draft(
        &self,
        source_id: &ArtworkId,
        new_id: &ArtworkId,
    ) -> Result<ArtworkSubmissionView, ArtworkError>;

    /// Deletes a draft together with its stored files.
    async fn delete_draft(&self, artwork_id: &ArtworkId) -> Result<(), ArtworkError>;

    /// Moves every draft and every unclaimed staged upload of `from` to `to` (a guest signing in). Returns how many
    /// drafts moved.
    async fn transfer_drafts(&self, from: &Shopper, to: &Shopper) -> i32;

    /// Claims a staged `DesignAsset` upload owned by `owner`, moving (or deduplicating) its verified bytes into
    /// `destination_key(sha256)`. Returns the original file name and verified [`StoredFile`].
    async fn claim_design_asset_upload(
        &self,
        upload_id: &UploadId,
        owner: &UploadOwner,
        destination_key: DestinationKey<'_>,
    ) -> Result<(NonEmptyString, StoredFile), ArtworkError>;

    /// Attaches a frozen Design Studio snapshot id to an artwork submission (called at checkout).
    async fn attach_design_snapshot(
        &self,
        artwork_id: &ArtworkId,
        snapshot_id: &DesignSnapshotId,
    ) -> Result<ArtworkSubmissionView, ArtworkError>;

    /// Fails only with [`ArtworkError::NotFound`].
    async fn get_by_id(
        &self,
        artwork_id: &ArtworkId,
    ) -> Result<ArtworkSubmissionView, ArtworkError>;

    async fn list_by_owner(&self, owner: &ArtworkOwner) -> Vec<ArtworkSubmissionView>;
}
