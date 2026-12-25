//! Scala `ArtworkServiceLive`: the artwork service over any `BlobStorage`.

use std::future::Future;
use std::panic::AssertUnwindSafe;
use std::sync::Arc;

use async_trait::async_trait;
use futures::{FutureExt, StreamExt, TryStreamExt};

use mp_shared::content_ingest::drain;
use mp_shared::time::{self, Instant};
use mp_shared::{
    ArtworkId, BlobError, BlobKey, BlobStorage, ByteSize, ByteStream, ContentIngest,
    ContentRejection, DesignSnapshotId, DirectUploads, EmployeeId, EventBus, MediaType,
    NonEmptyString, NonEmptyVec, Shopper, VerifiedContent,
};

use crate::core::staged::{
    PartIntake, StagedUpload, StagedUploadRepository, StagedUploadState, UploadTransfer,
};
use crate::core::submission::{ArtworkRepository, ArtworkSubmission};
use crate::error::ArtworkError;
use crate::events::{ArtworkApproved, ArtworkChangesRequested, ArtworkRejected, ArtworkUploaded};
use crate::model::{
    ArtworkOwner, ArtworkSubmissionView, AssetFileMetadata, PreflightRequirement, StoredFile,
};
use crate::policy::ArtworkStoragePolicy;
use crate::service::{ArtworkService, DestinationKey, UploadArtworkCmd, UploadRevisionCmd};
use crate::uploads::{
    BeginUploadCmd, FileUpload, PartNumber, ReceivedUpload, UploadId, UploadOwner, UploadParts,
    UploadProgress, UploadPurpose, UploadTarget, UploadTicket,
};

/// The artwork service over any [`BlobStorage`]. With `direct_uploads` the store's own presigned requests carry
/// the bytes ([`UploadTarget::Direct`]) and they are verified by reading them back when claimed; without it they
/// travel through [`receive_upload`](ArtworkService::receive_upload) and are verified on the way in.
pub(crate) struct ArtworkServiceLive {
    repo: Arc<dyn ArtworkRepository>,
    uploads: Arc<dyn StagedUploadRepository>,
    event_bus: EventBus,
    blobs: Arc<dyn BlobStorage>,
    policy: ArtworkStoragePolicy,
    direct_uploads: Option<Arc<dyn DirectUploads>>,
}

/// A staged upload being claimed: its verified bytes move from `source` to `target`.
#[derive(Debug, Clone)]
struct Claim {
    upload: StagedUpload,
    source: BlobKey,
    target: BlobKey,
    content: VerifiedContent,
}

impl Claim {
    fn stored(&self) -> StoredFile {
        StoredFile {
            key: self.target.clone(),
            format: self.content.format,
            size: self.content.size,
            sha256: self.content.sha256.clone(),
        }
    }

    fn received(&self) -> StagedUploadState {
        StagedUploadState::Received {
            content: self.content.clone(),
        }
    }

    fn claiming(&self) -> StagedUploadState {
        StagedUploadState::Claiming {
            content: self.content.clone(),
        }
    }
}

/// `artwork/<artworkId>/r<revision>-<uploadId>`: one folder per artwork, unguessable and never derived from the
/// client's file name; the key never changes when a draft becomes an order's artwork.
pub(crate) fn file_key(
    artwork_id: &ArtworkId,
    revision: i32,
    upload: &UploadId,
) -> Result<BlobKey, BlobError> {
    BlobKey::new(format!("artwork/{artwork_id}/r{revision}-{upload}"))
}

fn blob_key(key: Result<BlobKey, BlobError>) -> Result<BlobKey, ArtworkError> {
    key.map_err(|e| ArtworkError::StorageUnavailable {
        detail: e.message(),
    })
}

/// Rejected bytes are the client's fault; anything else the store's.
fn storage_error(e: BlobError) -> ArtworkError {
    match e {
        BlobError::Rejected(reason) => ArtworkError::FileRejected { reason },
        other => ArtworkError::StorageUnavailable {
            detail: other.message(),
        },
    }
}

fn storage<A>(r: Result<A, BlobError>) -> Result<A, ArtworkError> {
    r.map_err(storage_error)
}

/// Runs `effect`; when it fails (or panics) runs `cleanup` first and then fails (or panics) the same way.
async fn cleaning_up<A, F, C, CF>(effect: F, cleanup: C) -> Result<A, ArtworkError>
where
    F: Future<Output = Result<A, ArtworkError>>,
    C: FnOnce() -> CF,
    CF: Future<Output = ()>,
{
    match AssertUnwindSafe(effect).catch_unwind().await {
        Ok(Ok(a)) => Ok(a),
        Ok(Err(e)) => {
            cleanup().await;
            Err(e)
        }
        Err(panic) => {
            cleanup().await;
            std::panic::resume_unwind(panic)
        }
    }
}

fn octet_stream() -> MediaType {
    MediaType::octet_stream()
}

impl ArtworkServiceLive {
    pub(crate) fn new(
        repo: Arc<dyn ArtworkRepository>,
        uploads: Arc<dyn StagedUploadRepository>,
        event_bus: EventBus,
        blobs: Arc<dyn BlobStorage>,
        policy: ArtworkStoragePolicy,
        direct_uploads: Option<Arc<dyn DirectUploads>>,
    ) -> ArtworkServiceLive {
        ArtworkServiceLive {
            repo,
            uploads,
            event_bus,
            blobs,
            policy,
            direct_uploads,
        }
    }

    async fn find(&self, id: &ArtworkId) -> Result<ArtworkSubmission, ArtworkError> {
        self.repo
            .find_by_id(id)
            .await
            .ok_or_else(|| ArtworkError::NotFound { id: id.clone() })
    }

    // ── Staged uploads ──────────────────────────────────────────────────────────

    /// Stores `part` (the upload being at `Receiving(next)`) and records it; the last part then completes the
    /// upload.
    async fn receive_part(
        &self,
        staged: &StagedUpload,
        parts: UploadParts,
        part: PartNumber,
        size: ByteSize,
        next: PartNumber,
        body: ByteStream,
    ) -> Result<UploadProgress, ArtworkError> {
        let stored = StagedUploadState::receiving(part.next());
        let key = blob_key(StagedUpload::part_key(&staged.id, part))?;
        let verified = storage(self.store_part(staged, part, size, &key, body).await)?;
        self.advance(
            staged,
            part,
            &StagedUploadState::receiving(next),
            &stored,
            &key,
            false,
        )
        .await?;
        if parts.is_last(part) {
            let received = self.complete(staged, parts, &stored, verified).await?;
            Ok(UploadProgress::Complete { upload: received })
        } else {
            Ok(UploadProgress::PartStored {
                id: staged.id.clone(),
                next: part.next(),
            })
        }
    }

    /// Stores one part atomically under `key`, held to its exact `size`. The first part is also verified against
    /// the format allowlist (its head is all the sniffing needs), so a wrong file type is refused before the rest is
    /// sent; its [`VerifiedContent`] is returned (for a one-part upload, that of the whole file).
    async fn store_part(
        &self,
        staged: &StagedUpload,
        part: PartNumber,
        size: ByteSize,
        key: &BlobKey,
        body: ByteStream,
    ) -> Result<Option<VerifiedContent>, BlobError> {
        let media = octet_stream();
        if part == PartNumber::FIRST {
            let rules = self.policy.content_rules(staged.purpose, size);
            ContentIngest::verify(body, &rules, |verified| {
                self.blobs.put(key, &media, verified)
            })
            .await
            .map(|(_, content)| Some(content))
        } else {
            self.blobs
                .put(key, &media, ContentIngest::exactly(body, size))
                .await
                .map(|_| None)
        }
    }

    /// Moves `staged` from `from` to `to` (compare-and-set) after `part`'s bytes were written to `written`. Losing
    /// the race is fine when a concurrent request already got the upload to `to` (a retried part); otherwise it is
    /// a conflict. The bytes just written are deleted again when they can no longer be used: always once the upload
    /// is gone (purged or claimed meanwhile), and — unless `written` is the upload's own file (`owned_by_upload`),
    /// which the winner may hold — once it is past receiving parts.
    async fn advance(
        &self,
        staged: &StagedUpload,
        part: PartNumber,
        from: &StagedUploadState,
        to: &StagedUploadState,
        written: &BlobKey,
        owned_by_upload: bool,
    ) -> Result<(), ArtworkError> {
        if self.uploads.transition(&staged.id, from, to).await {
            return Ok(());
        }
        match self.uploads.find(&staged.id).await {
            Some(current) if current.state == *to => Ok(()),
            Some(current) => {
                let useless = !owned_by_upload
                    && !matches!(current.state, StagedUploadState::Receiving { .. });
                if useless {
                    self.delete_files(std::slice::from_ref(written)).await;
                }
                Err(current.conflict(part))
            }
            None => {
                self.delete_files(std::slice::from_ref(written)).await;
                Err(ArtworkError::UploadNotFound {
                    id: staged.id.clone(),
                })
            }
        }
    }

    /// Every part is stored (the upload is at `from`): puts the whole verified file under `staging/<id>` and records
    /// it. A one-part upload was fully verified as its part was stored (`verified`), so its part is simply moved
    /// there; otherwise the parts are concatenated and verified on their way into the store. A refused file
    /// discards its parts and restarts the upload; a storage failure keeps them, so sending the last part again
    /// retries.
    async fn complete(
        &self,
        staged: &StagedUpload,
        parts: UploadParts,
        from: &StagedUploadState,
        verified: Option<VerifiedContent>,
    ) -> Result<ReceivedUpload, ArtworkError> {
        let part_keys = parts
            .all()
            .into_iter()
            .map(|p| blob_key(StagedUpload::part_key(&staged.id, p)))
            .collect::<Result<Vec<_>, _>>()?;
        let staging = blob_key(StagedUpload::staging_key(&staged.id))?;
        let rules = self
            .policy
            .content_rules(staged.purpose, staged.declared_size);
        let media = octet_stream();
        let result = match (part_keys.as_slice(), verified) {
            ([single], Some(content)) => self
                .blobs
                .move_to(single, &staging, &media)
                .await
                .map(|_| content),
            _ => ContentIngest::verify(self.concatenated(part_keys.clone()), &rules, |s| {
                self.blobs.put(&staging, &media, s)
            })
            .await
            .map(|(_, content)| content),
        };
        match storage(result) {
            Ok(content) => {
                let last = *parts.all().last().expect("at least one part");
                self.advance(
                    staged,
                    last,
                    from,
                    &StagedUploadState::Received {
                        content: content.clone(),
                    },
                    &staging,
                    true,
                )
                .await?;
                self.delete_files(&part_keys).await;
                Ok(ReceivedUpload {
                    id: staged.id.clone(),
                    file_name: staged.file_name.clone(),
                    content,
                })
            }
            Err(refused @ ArtworkError::FileRejected { .. }) => {
                self.uploads
                    .transition(
                        &staged.id,
                        from,
                        &StagedUploadState::receiving(PartNumber::FIRST),
                    )
                    .await;
                self.delete_files(&part_keys).await;
                Err(refused)
            }
            Err(other) => Err(other),
        }
    }

    /// The objects under `keys` read back to back, each opened only when the previous one is done.
    fn concatenated(&self, keys: Vec<BlobKey>) -> ByteStream {
        let blobs = self.blobs.clone();
        Box::pin(
            futures::stream::iter(keys)
                .then(move |key| {
                    let blobs = blobs.clone();
                    async move {
                        match blobs.open(&key).await {
                            Ok(Some(content)) => Ok(content.body),
                            Ok(None) => Err(BlobError::NotFound(key)),
                            Err(e) => Err(e),
                        }
                    }
                })
                .try_flatten(),
        )
    }

    // ── Claiming uploads ────────────────────────────────────────────────────────

    /// Claims `file`'s uploads for revision `revision` of artwork `artwork_id`:
    /// 1. checks every referenced upload (owner, expiry, purpose) and establishes its verified content (a direct
    ///    upload is verified now, see [`verify_direct`](Self::verify_direct));
    /// 2. builds the aggregate with `build` (pure — any refusal leaves the uploads claimable);
    /// 3. reserves the uploads (`Received` → `Claiming`, compare-and-set, so of two concurrent claims only one wins);
    /// 4. moves the bytes to the artwork's keys and saves the aggregate — when either fails (or panics), the bytes
    ///    are moved back and the uploads released, so the claim may be retried;
    /// 5. deletes the upload records and whatever else is left under their staging keys.
    async fn claiming(
        &self,
        artwork_id: &ArtworkId,
        revision: i32,
        file: &FileUpload,
        claimant: &UploadOwner,
        now: Instant,
        build: impl FnOnce(AssetFileMetadata) -> Result<ArtworkSubmission, ArtworkError>,
    ) -> Result<ArtworkSubmission, ArtworkError> {
        let original = self
            .locate(&file.original, UploadPurpose::Original, claimant, now)
            .await?;
        let preview = match &file.preview {
            Some(id) => Some(
                self.locate(id, UploadPurpose::Preview, claimant, now)
                    .await?,
            ),
            None => None,
        };
        let original_claim = self.verified(&original, artwork_id, revision).await?;
        let preview_claim = match &preview {
            Some(p) => Some(self.verified(p, artwork_id, revision).await?),
            None => None,
        };
        let result = build(AssetFileMetadata {
            file_name: original.file_name.clone(),
            original: original_claim.stored(),
            preview: preview_claim.as_ref().map(Claim::stored),
        })?;
        let claims: Vec<Claim> = std::iter::once(original_claim)
            .chain(preview_claim)
            .collect();
        self.reserve(&claims).await?;
        cleaning_up(
            async {
                for c in &claims {
                    storage(
                        self.blobs
                            .move_to(&c.source, &c.target, &c.content.format.media_type())
                            .await,
                    )?;
                }
                self.repo.save(&result).await;
                Ok(())
            },
            || self.release(&claims),
        )
        .await?;
        for c in &claims {
            self.uploads.remove(&c.upload.id).await;
            self.delete_files(&c.upload.all_keys()).await;
        }
        Ok(result)
    }

    async fn locate(
        &self,
        id: &UploadId,
        purpose: UploadPurpose,
        claimant: &UploadOwner,
        now: Instant,
    ) -> Result<StagedUpload, ArtworkError> {
        let staged = self
            .uploads
            .find(id)
            .await
            .ok_or_else(|| ArtworkError::UploadNotFound { id: id.clone() })?;
        staged.check_claim(claimant, purpose, now)?;
        Ok(staged)
    }

    /// Where the verified bytes of `staged` are and what they are: recorded once a through-API upload was received;
    /// established now for a direct upload. An upload another claim is reserving is reported as missing.
    async fn held(
        &self,
        staged: &StagedUpload,
    ) -> Result<(BlobKey, VerifiedContent), ArtworkError> {
        match &staged.state {
            StagedUploadState::Received { content } => {
                Ok((blob_key(staged.received_key())?, content.clone()))
            }
            StagedUploadState::Claiming { .. } => Err(ArtworkError::UploadNotFound {
                id: staged.id.clone(),
            }),
            StagedUploadState::Receiving { .. } => match staged.transfer {
                UploadTransfer::Direct => self.verify_direct(staged).await,
                UploadTransfer::ThroughApi { .. } => Err(ArtworkError::UploadNotReceived {
                    id: staged.id.clone(),
                }),
            },
        }
    }

    async fn verified(
        &self,
        staged: &StagedUpload,
        artwork_id: &ArtworkId,
        revision: i32,
    ) -> Result<Claim, ArtworkError> {
        let target = blob_key(file_key(artwork_id, revision, &staged.id))?;
        let (source, content) = self.held(staged).await?;
        Ok(Claim {
            upload: staged.clone(),
            source,
            target,
            content,
        })
    }

    /// Verifies the bytes a client uploaded straight to `staging/<id>`. They are first moved to the quarantine key,
    /// which no presigned request names, and verified there — so what is verified is exactly what gets promoted,
    /// whatever the client sends to its URL afterwards. A refused file is deleted (the client may upload it again
    /// until the upload expires); an accepted one is recorded as `Received`.
    async fn verify_direct(
        &self,
        staged: &StagedUpload,
    ) -> Result<(BlobKey, VerifiedContent), ArtworkError> {
        let staging = blob_key(StagedUpload::staging_key(&staged.id))?;
        let quarantine = blob_key(StagedUpload::quarantine_key(&staged.id))?;
        // Nothing to move: never uploaded, or moved by an earlier attempt that did not finish (verified below).
        match self
            .blobs
            .move_to(&staging, &quarantine, &octet_stream())
            .await
        {
            Ok(_) | Err(BlobError::NotFound(_)) => {}
            Err(e) => return Err(storage_error(e)),
        }
        let stored = storage(self.blobs.open(&quarantine).await)?.ok_or_else(|| {
            ArtworkError::UploadNotReceived {
                id: staged.id.clone(),
            }
        })?;
        let rules = self
            .policy
            .content_rules(staged.purpose, staged.declared_size);
        let content = match storage(ContentIngest::inspect(stored.body, &rules).await) {
            Ok(content) => content,
            Err(e) => {
                self.delete_files(std::slice::from_ref(&quarantine)).await;
                return Err(e);
            }
        };
        let recorded = self
            .uploads
            .transition(
                &staged.id,
                &staged.state,
                &StagedUploadState::Received {
                    content: content.clone(),
                },
            )
            .await;
        if !recorded {
            return Err(ArtworkError::UploadNotFound {
                id: staged.id.clone(),
            });
        }
        Ok((quarantine, content))
    }

    /// Reserves every claimed upload; if another claim got one first, releases the others and fails like a missing
    /// upload.
    async fn reserve(&self, claims: &[Claim]) -> Result<(), ArtworkError> {
        let mut reserved = Vec::with_capacity(claims.len());
        for c in claims {
            let ok = self
                .uploads
                .transition(&c.upload.id, &c.received(), &c.claiming())
                .await;
            reserved.push((c, ok));
        }
        match reserved.iter().find(|(_, ok)| !ok) {
            None => Ok(()),
            Some((lost, _)) => {
                for (c, _) in reserved.iter().filter(|(_, ok)| *ok) {
                    self.uploads
                        .transition(&c.upload.id, &c.claiming(), &c.received())
                        .await;
                }
                Err(ArtworkError::UploadNotFound {
                    id: lost.upload.id.clone(),
                })
            }
        }
    }

    /// Undoes a failed claim (best effort): moves bytes already at their target back and releases the uploads. An
    /// upload whose bytes cannot be moved back stays `Claiming` until it is purged.
    async fn release(&self, claims: &[Claim]) {
        for c in claims {
            let moved_back = match self.blobs.stat(&c.target).await {
                Ok(Some(_)) => self
                    .blobs
                    .move_to(&c.target, &c.source, &octet_stream())
                    .await
                    .map(|_| ()),
                Ok(None) => Ok(()),
                Err(e) => Err(e),
            };
            match moved_back {
                Ok(()) => {
                    self.uploads
                        .transition(&c.upload.id, &c.claiming(), &c.received())
                        .await;
                }
                Err(e) => {
                    tracing::warn!("Releasing upload '{}' failed: {}", c.upload.id, e.message())
                }
            }
        }
    }

    // ── Drafts ──────────────────────────────────────────────────────────────────

    /// Server-side copies of `file`'s objects into `new_id`'s folder (same file names).
    async fn copy_files(
        &self,
        file: &AssetFileMetadata,
        new_id: &ArtworkId,
    ) -> Result<AssetFileMetadata, ArtworkError> {
        let original = self.copy_one(&file.original, new_id).await?;
        let preview = match &file.preview {
            Some(p) => {
                let key = original.key.clone();
                Some(
                    cleaning_up(self.copy_one(p, new_id), || async move {
                        self.delete_files(&[key]).await
                    })
                    .await?,
                )
            }
            None => None,
        };
        Ok(AssetFileMetadata {
            file_name: file.file_name.clone(),
            original,
            preview,
        })
    }

    async fn copy_one(
        &self,
        stored: &StoredFile,
        new_id: &ArtworkId,
    ) -> Result<StoredFile, ArtworkError> {
        let to = blob_key(
            BlobKey::new(format!("artwork/{new_id}")).and_then(|k| k.join(stored.key.file_name())),
        )?;
        storage(self.blobs.copy(&stored.key, &to).await)?;
        Ok(StoredFile {
            key: to,
            ..stored.clone()
        })
    }

    // ── Storage helpers ─────────────────────────────────────────────────────────

    /// Best effort: a missing file is not an error, and a failing delete only leaves an orphan behind.
    async fn delete_files(&self, keys: &[BlobKey]) {
        for key in keys {
            if let Err(e) = self.blobs.delete(key).await {
                tracing::debug!("Deleting blob '{key}' failed: {}", e.message());
            }
        }
    }
}

#[async_trait]
impl ArtworkService for ArtworkServiceLive {
    async fn begin_upload(&self, cmd: BeginUploadCmd) -> Result<UploadTicket, ArtworkError> {
        let max = self.policy.max_file_bytes(cmd.purpose, cmd.uploader);
        if cmd.size == ByteSize::ZERO {
            return Err(ArtworkError::FileRejected {
                reason: ContentRejection::Empty {},
            });
        }
        if cmd.size > max {
            return Err(ArtworkError::FileTooLarge {
                size: cmd.size,
                max,
            });
        }
        let now = time::now();
        let open = self.uploads.count_open(&cmd.owner, now).await;
        if open >= self.policy.max_open_uploads {
            return Err(ArtworkError::TooManyOpenUploads {
                max: self.policy.max_open_uploads,
            });
        }
        let id = UploadId::random();
        let staging = blob_key(StagedUpload::staging_key(&id))?;
        let expires_at =
            now + chrono::Duration::milliseconds(self.policy.upload_ttl.num_milliseconds());
        let (transfer, target) = match &self.direct_uploads {
            Some(direct) => {
                let request = storage(direct.presign_upload(&staging, cmd.size, expires_at).await)?;
                (UploadTransfer::Direct, UploadTarget::Direct { request })
            }
            None => (
                UploadTransfer::ThroughApi {
                    part_size: self.policy.upload_part_size,
                },
                UploadTarget::ThroughApi {
                    part_size: self.policy.upload_part_size,
                },
            ),
        };
        self.uploads
            .insert(&StagedUpload::begin(
                id.clone(),
                &cmd,
                transfer,
                now,
                expires_at,
            ))
            .await;
        Ok(UploadTicket {
            id,
            target,
            size: cmd.size,
            expires_at,
        })
    }

    async fn receive_upload(
        &self,
        id: &UploadId,
        owner: &UploadOwner,
        part: PartNumber,
        body: ByteStream,
    ) -> Result<UploadProgress, ArtworkError> {
        let now = time::now();
        let staged = self
            .uploads
            .find(id)
            .await
            .ok_or_else(|| ArtworkError::UploadNotFound { id: id.clone() })?;
        match staged.accept_part(owner, part, now)? {
            PartIntake::Store { parts, size, next } => {
                self.receive_part(&staged, parts, part, size, next, body)
                    .await
            }
            PartIntake::Replay { content } => {
                // The answer to the last part was lost and the client sent it again: same answer, nothing stored.
                storage(drain(body).await)?;
                Ok(UploadProgress::Complete {
                    upload: ReceivedUpload {
                        id: id.clone(),
                        file_name: staged.file_name.clone(),
                        content,
                    },
                })
            }
        }
    }

    async fn purge_expired_uploads(&self) -> i32 {
        let now = time::now();
        let mut purged = 0;
        for staged in self.uploads.expired(now).await {
            if self.uploads.remove(&staged.id).await {
                self.delete_files(&staged.all_keys()).await;
                purged += 1;
            }
        }
        purged
    }

    async fn upload(&self, cmd: UploadArtworkCmd) -> Result<ArtworkSubmissionView, ArtworkError> {
        let now = time::now();
        let sub = self
            .claiming(
                &cmd.artwork_id,
                1,
                &cmd.file,
                &cmd.uploaded_by,
                now,
                |file| {
                    ArtworkSubmission::create(
                        cmd.artwork_id.clone(),
                        cmd.owner.clone(),
                        cmd.component_key.clone(),
                        file,
                        cmd.extracted_specs.clone(),
                        cmd.requirement.as_ref(),
                        now,
                        cmd.version_index,
                        cmd.source.clone(),
                    )
                },
            )
            .await?;
        self.event_bus
            .publish(ArtworkUploaded {
                artwork_id: sub.id.clone(),
                owner: sub.owner.clone(),
                component_key: sub.component_key.clone(),
                revision_number: sub.latest().revision_number,
                occurred_at: now,
            })
            .await;
        Ok(sub.to_view())
    }

    async fn upload_revision(
        &self,
        cmd: UploadRevisionCmd,
    ) -> Result<ArtworkSubmissionView, ArtworkError> {
        let cap = self.policy.revision_cap(cmd.uploader);
        let now = time::now();
        let sub = self.find(&cmd.artwork_id).await?;
        // Refused before any upload is inspected or claimed.
        sub.check_revisable(cap)?;
        let upd = self
            .claiming(
                &sub.id,
                sub.next_revision_number(),
                &cmd.file,
                &cmd.uploaded_by,
                now,
                |file| {
                    sub.add_revision(
                        file,
                        cmd.extracted_specs.clone(),
                        cmd.requirement.as_ref(),
                        now,
                        cap,
                    )
                },
            )
            .await?;
        self.event_bus
            .publish(ArtworkUploaded {
                artwork_id: upd.id.clone(),
                owner: upd.owner.clone(),
                component_key: upd.component_key.clone(),
                revision_number: upd.latest().revision_number,
                occurred_at: now,
            })
            .await;
        Ok(upd.to_view())
    }

    async fn run_preflight(
        &self,
        artwork_id: &ArtworkId,
        requirement: &PreflightRequirement,
    ) -> Result<ArtworkSubmissionView, ArtworkError> {
        let now = time::now();
        let sub = self.find(artwork_id).await?;
        let upd = sub.with_preflight(requirement, now);
        self.repo.save(&upd).await;
        Ok(upd.to_view())
    }

    async fn approve(
        &self,
        artwork_id: &ArtworkId,
        operator_id: &EmployeeId,
        override_warnings_or_failures: bool,
    ) -> Result<ArtworkSubmissionView, ArtworkError> {
        let now = time::now();
        let sub = self.find(artwork_id).await?;
        let upd = sub.approve(operator_id.clone(), override_warnings_or_failures, now)?;
        self.repo.save(&upd).await;
        self.event_bus
            .publish(ArtworkApproved {
                artwork_id: upd.id.clone(),
                owner: upd.owner.clone(),
                approved_by: operator_id.clone(),
                occurred_at: now,
            })
            .await;
        Ok(upd.to_view())
    }

    async fn request_changes(
        &self,
        artwork_id: &ArtworkId,
        notes: NonEmptyString,
    ) -> Result<ArtworkSubmissionView, ArtworkError> {
        let now = time::now();
        let sub = self.find(artwork_id).await?;
        let upd = sub.request_changes(notes.clone())?;
        self.repo.save(&upd).await;
        self.event_bus
            .publish(ArtworkChangesRequested {
                artwork_id: upd.id.clone(),
                owner: upd.owner.clone(),
                component_key: upd.component_key.clone(),
                notes,
                occurred_at: now,
            })
            .await;
        Ok(upd.to_view())
    }

    async fn reject(
        &self,
        artwork_id: &ArtworkId,
        operator_id: &EmployeeId,
        reason: NonEmptyString,
    ) -> Result<ArtworkSubmissionView, ArtworkError> {
        let now = time::now();
        let sub = self.find(artwork_id).await?;
        let upd = sub.reject(reason.clone())?;
        self.repo.save(&upd).await;
        self.event_bus
            .publish(ArtworkRejected {
                artwork_id: upd.id.clone(),
                owner: upd.owner.clone(),
                component_key: upd.component_key.clone(),
                rejected_by: operator_id.clone(),
                reason,
                occurred_at: now,
            })
            .await;
        Ok(upd.to_view())
    }

    async fn reassign_owner(
        &self,
        artwork_id: &ArtworkId,
        new_owner: ArtworkOwner,
    ) -> Result<ArtworkSubmissionView, ArtworkError> {
        let sub = self.find(artwork_id).await?;
        // Only drafts are claimable: an artwork already attached to an order line can never be moved elsewhere.
        if !sub.owner.is_draft() {
            return Err(ArtworkError::NotADraft {
                id: artwork_id.clone(),
                owner: sub.owner,
            });
        }
        let upd = sub.with_owner(new_owner);
        self.repo.save(&upd).await;
        Ok(upd.to_view())
    }

    async fn copy_draft(
        &self,
        source_id: &ArtworkId,
        new_id: &ArtworkId,
    ) -> Result<ArtworkSubmissionView, ArtworkError> {
        let now = time::now();
        let source = self.find(source_id).await?;
        if !source.owner.is_draft() {
            return Err(ArtworkError::NotADraft {
                id: source_id.clone(),
                owner: source.owner,
            });
        }
        let rev = source.latest().clone();
        let file = self.copy_files(&rev.file, new_id).await?;
        let copied = ArtworkSubmission {
            id: new_id.clone(),
            owner: source.owner.clone(),
            component_key: source.component_key.clone(),
            version_index: source.version_index,
            status: source.status.clone(),
            revisions: NonEmptyVec::of(crate::model::ArtworkRevision {
                revision_number: 1,
                file: file.clone(),
                uploaded_at: now,
                ..rev
            }),
            source: source.source.clone(),
        };
        let keys: Vec<BlobKey> = file
            .stored_files()
            .into_iter()
            .map(|f| f.key.clone())
            .collect();
        cleaning_up(
            async {
                self.repo.save(&copied).await;
                Ok(())
            },
            || self.delete_files(&keys),
        )
        .await?;
        self.event_bus
            .publish(ArtworkUploaded {
                artwork_id: copied.id.clone(),
                owner: copied.owner.clone(),
                component_key: copied.component_key.clone(),
                revision_number: 1,
                occurred_at: now,
            })
            .await;
        Ok(copied.to_view())
    }

    async fn delete_draft(&self, artwork_id: &ArtworkId) -> Result<(), ArtworkError> {
        let sub = self.find(artwork_id).await?;
        if !sub.owner.is_draft() {
            return Err(ArtworkError::CannotDeleteNonDraft {
                id: artwork_id.clone(),
                owner: sub.owner,
            });
        }
        self.repo.delete(artwork_id).await;
        let keys: Vec<BlobKey> = sub
            .revisions
            .iter()
            .flat_map(|r| r.file.stored_files().into_iter().map(|f| f.key.clone()))
            .collect();
        self.delete_files(&keys).await;
        Ok(())
    }

    async fn transfer_drafts(&self, from: &Shopper, to: &Shopper) -> i32 {
        let drafts = self
            .repo
            .find_by_owner(&ArtworkOwner::draft(from.clone()))
            .await;
        for d in &drafts {
            self.repo
                .save(&d.with_owner(ArtworkOwner::draft(to.clone())))
                .await;
        }
        self.uploads
            .transfer_owner(
                &UploadOwner::shopper(from.clone()),
                &UploadOwner::shopper(to.clone()),
            )
            .await;
        drafts.len() as i32
    }

    async fn claim_design_asset_upload(
        &self,
        upload_id: &UploadId,
        owner: &UploadOwner,
        destination_key: DestinationKey<'_>,
    ) -> Result<(NonEmptyString, StoredFile), ArtworkError> {
        let now = time::now();
        let staged = self
            .locate(upload_id, UploadPurpose::DesignAsset, owner, now)
            .await?;
        let (source_key, content) = self.held(&staged).await?;
        let target_key = blob_key(destination_key(&content.sha256))?;
        let claim = Claim {
            upload: staged.clone(),
            source: source_key.clone(),
            target: target_key.clone(),
            content: content.clone(),
        };
        self.reserve(std::slice::from_ref(&claim)).await?;
        let existed = cleaning_up(
            async { storage(self.blobs.stat(&target_key).await) },
            || async {
                self.uploads
                    .transition(&staged.id, &claim.claiming(), &claim.received())
                    .await;
            },
        )
        .await?;
        if existed.is_none() {
            cleaning_up(
                async {
                    storage(
                        self.blobs
                            .move_to(&source_key, &target_key, &content.format.media_type())
                            .await,
                    )
                },
                || self.release(std::slice::from_ref(&claim)),
            )
            .await?;
        }
        self.uploads.remove(&staged.id).await;
        self.delete_files(&staged.all_keys()).await;
        Ok((staged.file_name.clone(), claim.stored()))
    }

    async fn attach_design_snapshot(
        &self,
        artwork_id: &ArtworkId,
        snapshot_id: &DesignSnapshotId,
    ) -> Result<ArtworkSubmissionView, ArtworkError> {
        let sub = self.find(artwork_id).await?;
        let upd = sub.with_design_snapshot(snapshot_id.clone());
        self.repo.save(&upd).await;
        Ok(upd.to_view())
    }

    async fn get_by_id(
        &self,
        artwork_id: &ArtworkId,
    ) -> Result<ArtworkSubmissionView, ArtworkError> {
        self.find(artwork_id).await.map(|s| s.to_view())
    }

    async fn list_by_owner(&self, owner: &ArtworkOwner) -> Vec<ArtworkSubmissionView> {
        self.repo
            .find_by_owner(owner)
            .await
            .iter()
            .map(ArtworkSubmission::to_view)
            .collect()
    }
}
