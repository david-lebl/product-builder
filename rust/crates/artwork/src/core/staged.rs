//! Scala `core/StagedUploads.scala`: the staged-upload state machine and its repository port.

use std::collections::HashMap;
use std::sync::Mutex;

use async_trait::async_trait;

use mp_shared::time::Instant;
use mp_shared::{BlobError, BlobKey, ByteSize, NonEmptyString, VerifiedContent};

use crate::error::ArtworkError;
use crate::uploads::{
    BeginUploadCmd, PartNumber, StagingArea, UploadId, UploadOwner, UploadParts, UploadPurpose,
};

/// How the bytes of a staged upload travel, fixed when it begins.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum UploadTransfer {
    /// Through the API, as the consecutive [`UploadParts`] of `part_size` bytes (kept, so a later policy change
    /// never re-splits an upload in flight).
    ThroughApi { part_size: ByteSize },
    /// Straight to the store with a presigned request (`DirectUploads`); verified when claimed.
    Direct,
}

/// Lifecycle of a staged upload's bytes. Every change is a compare-and-set on the repository
/// ([`StagedUploadRepository::transition`]), so concurrent requests can never overwrite each other's progress:
/// ```text
///  through the API:
///   Receiving(0) ─part k (k = next, or k = next-1 again)→ Receiving(k+1) ─last part, assembled & verified→ Received
///        ↑                                                                            │ file refused
///        └──────────────────────────────── parts discarded ←─────────────────────────┘
///  direct:
///   Receiving(0) ─claim: object moved out of the client's reach & verified→ Received
///
///  both:
///   Received ─claim reserves it→ Claiming ─bytes moved, submission recorded→ (record removed)
///                                   └─ move or recording failed: bytes moved back→ Received
/// ```
#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) enum StagedUploadState {
    /// Parts `0 until next` of a through-API upload are stored. (A direct upload stays at `Receiving(FIRST)` until
    /// it is claimed.)
    Receiving { next: PartNumber },
    /// The whole file is held (at [`StagedUpload::received_key`]) and was verified.
    Received { content: VerifiedContent },
    /// A claim reserved the upload and is moving its verified bytes to the artwork's key.
    Claiming { content: VerifiedContent },
}

impl StagedUploadState {
    pub(crate) fn receiving(next: PartNumber) -> Self {
        StagedUploadState::Receiving { next }
    }
}

/// What receiving one part means for an upload (see [`StagedUpload::accept_part`]).
#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) enum PartIntake {
    /// Store the part, which must have exactly `size` bytes; the upload is at `Receiving(next)`.
    Store {
        parts: UploadParts,
        size: ByteSize,
        next: PartNumber,
    },
    /// The last part sent again after the upload completed (its answer was lost): nothing to store.
    Replay { content: VerifiedContent },
}

/// A file announced by its owner and waiting to be claimed by an artwork submission.
#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) struct StagedUpload {
    pub id: UploadId,
    pub owner: UploadOwner,
    pub purpose: UploadPurpose,
    pub file_name: NonEmptyString,
    /// Exact size the owner announced.
    pub declared_size: ByteSize,
    pub transfer: UploadTransfer,
    pub state: StagedUploadState,
    pub created_at: Instant,
    pub expires_at: Instant,
}

impl StagedUpload {
    pub(crate) fn begin(
        id: UploadId,
        cmd: &BeginUploadCmd,
        transfer: UploadTransfer,
        now: Instant,
        expires_at: Instant,
    ) -> StagedUpload {
        StagedUpload {
            id,
            owner: cmd.owner.clone(),
            purpose: cmd.purpose,
            file_name: cmd.file_name.clone(),
            declared_size: cmd.size,
            transfer,
            state: StagedUploadState::receiving(PartNumber::FIRST),
            created_at: now,
            expires_at,
        }
    }

    pub(crate) fn is_expired(&self, now: Instant) -> bool {
        now >= self.expires_at
    }

    /// The parts of a through-API upload.
    pub(crate) fn parts(&self) -> Option<UploadParts> {
        match self.transfer {
            UploadTransfer::ThroughApi { part_size } => {
                Some(UploadParts::new(self.declared_size, part_size))
            }
            UploadTransfer::Direct => None,
        }
    }

    /// Whether `sender` may send `part` now, and what to do with it.
    pub(crate) fn accept_part(
        &self,
        sender: &UploadOwner,
        part: PartNumber,
        now: Instant,
    ) -> Result<PartIntake, ArtworkError> {
        self.check_owner(sender)?;
        self.check_live(now)?;
        let parts = self
            .parts()
            .ok_or_else(|| ArtworkError::UploadTransferMismatch {
                id: self.id.clone(),
            })?;
        match &self.state {
            StagedUploadState::Receiving { next } => parts
                .size_of(part)
                .filter(|_| part == *next || part.next() == *next)
                .map(|size| PartIntake::Store {
                    parts,
                    size,
                    next: *next,
                })
                .ok_or_else(|| ArtworkError::UnexpectedPart {
                    id: self.id.clone(),
                    part,
                    expected: *next,
                }),
            StagedUploadState::Received { content } if parts.is_last(part) => {
                Ok(PartIntake::Replay {
                    content: content.clone(),
                })
            }
            StagedUploadState::Received { .. } | StagedUploadState::Claiming { .. } => {
                Err(ArtworkError::UploadAlreadyReceived {
                    id: self.id.clone(),
                })
            }
        }
    }

    /// Why `part` lost the race for this (re-read) upload: someone else moved its state on.
    pub(crate) fn conflict(&self, part: PartNumber) -> ArtworkError {
        match &self.state {
            StagedUploadState::Receiving { next } => ArtworkError::UnexpectedPart {
                id: self.id.clone(),
                part,
                expected: *next,
            },
            StagedUploadState::Received { .. } | StagedUploadState::Claiming { .. } => {
                ArtworkError::UploadAlreadyReceived {
                    id: self.id.clone(),
                }
            }
        }
    }

    /// Whether `claimant` may claim this upload as a `purpose` file now.
    pub(crate) fn check_claim(
        &self,
        claimant: &UploadOwner,
        purpose: UploadPurpose,
        now: Instant,
    ) -> Result<(), ArtworkError> {
        self.check_owner(claimant)?;
        self.check_live(now)?;
        if self.purpose == purpose {
            Ok(())
        } else {
            Err(ArtworkError::UploadPurposeMismatch {
                id: self.id.clone(),
                expected: purpose,
            })
        }
    }

    /// Someone else's upload is reported as missing, so that its existence is not revealed.
    fn check_owner(&self, caller: &UploadOwner) -> Result<(), ArtworkError> {
        if *caller == self.owner {
            Ok(())
        } else {
            Err(ArtworkError::UploadNotFound {
                id: self.id.clone(),
            })
        }
    }

    fn check_live(&self, now: Instant) -> Result<(), ArtworkError> {
        if self.is_expired(now) {
            Err(ArtworkError::UploadExpired {
                id: self.id.clone(),
            })
        } else {
            Ok(())
        }
    }

    /// `staging/<uploadId>`: where the whole file of upload `id` is kept.
    pub(crate) fn staging_key(id: &UploadId) -> Result<BlobKey, BlobError> {
        BlobKey::new(format!("{}/{}", StagingArea::FOLDER, id))
    }

    /// `staging/<uploadId>.claimed`: where the bytes of a direct upload are verified and kept once claimed. No
    /// presigned request ever names it.
    pub(crate) fn quarantine_key(id: &UploadId) -> Result<BlobKey, BlobError> {
        BlobKey::new(format!("{}/{}.claimed", StagingArea::FOLDER, id))
    }

    /// `staging/<uploadId>.part<n>`: where part `part` of upload `id` waits for the others.
    pub(crate) fn part_key(id: &UploadId, part: PartNumber) -> Result<BlobKey, BlobError> {
        BlobKey::new(format!("{}/{}.part{}", StagingArea::FOLDER, id, part))
    }

    /// Where the verified bytes of a `Received` upload are: the staging key for through-API uploads, the quarantine
    /// key for direct ones.
    pub(crate) fn received_key(&self) -> Result<BlobKey, BlobError> {
        match self.transfer {
            UploadTransfer::ThroughApi { .. } => Self::staging_key(&self.id),
            UploadTransfer::Direct => Self::quarantine_key(&self.id),
        }
    }

    /// Every key that may hold bytes of this upload, whatever its state (deleting a missing object is a no-op).
    pub(crate) fn all_keys(&self) -> Vec<BlobKey> {
        let mut keys = vec![Self::staging_key(&self.id), Self::quarantine_key(&self.id)];
        if let Some(parts) = self.parts() {
            keys.extend(parts.all().into_iter().map(|p| Self::part_key(&self.id, p)));
        }
        keys.into_iter().filter_map(Result::ok).collect()
    }
}

/// Persistence port for staged uploads. Records are created once and then only changed by compare-and-set state
/// transitions; nothing ever rewrites an upload's owner (except [`transfer_owner`](Self::transfer_owner)), purpose,
/// size or transfer.
#[async_trait]
pub(crate) trait StagedUploadRepository: Send + Sync {
    /// Records a new upload (its id is fresh and random, so it never replaces another).
    async fn insert(&self, upload: &StagedUpload);
    async fn find(&self, id: &UploadId) -> Option<StagedUpload>;

    /// Atomically replaces upload `id`'s state with `to` if it is still exactly `from`. `false` (and nothing
    /// changed) when the upload is gone or in another state — a deleted record is never resurrected.
    async fn transition(
        &self,
        id: &UploadId,
        from: &StagedUploadState,
        to: &StagedUploadState,
    ) -> bool;

    /// Atomically deletes the record; `false` when it was already gone.
    async fn remove(&self, id: &UploadId) -> bool;

    /// Uploads whose expiry is at or before `now`, soonest first.
    async fn expired(&self, now: Instant) -> Vec<StagedUpload>;

    /// How many uploads of `owner` are still open, i.e. not expired at `now`.
    async fn count_open(&self, owner: &UploadOwner, now: Instant) -> i32;

    /// Gives every upload of `from` to `to`. Returns how many changed owner.
    async fn transfer_owner(&self, from: &UploadOwner, to: &UploadOwner) -> i32;
}

/// In-memory adapter (static demo & tests): every write is one atomic update under the lock.
#[derive(Default)]
pub(crate) struct InMemoryStagedUploads {
    uploads: Mutex<HashMap<UploadId, StagedUpload>>,
}

impl InMemoryStagedUploads {
    pub(crate) fn new() -> Self {
        Self::default()
    }

    fn with<A>(&self, f: impl FnOnce(&mut HashMap<UploadId, StagedUpload>) -> A) -> A {
        f(&mut self.uploads.lock().expect("staged uploads lock"))
    }
}

#[async_trait]
impl StagedUploadRepository for InMemoryStagedUploads {
    async fn insert(&self, upload: &StagedUpload) {
        self.with(|m| m.insert(upload.id.clone(), upload.clone()));
    }

    async fn find(&self, id: &UploadId) -> Option<StagedUpload> {
        self.with(|m| m.get(id).cloned())
    }

    async fn transition(
        &self,
        id: &UploadId,
        from: &StagedUploadState,
        to: &StagedUploadState,
    ) -> bool {
        self.with(|m| match m.get_mut(id) {
            Some(u) if u.state == *from => {
                u.state = to.clone();
                true
            }
            _ => false,
        })
    }

    async fn remove(&self, id: &UploadId) -> bool {
        self.with(|m| m.remove(id).is_some())
    }

    async fn expired(&self, now: Instant) -> Vec<StagedUpload> {
        let mut expired: Vec<StagedUpload> =
            self.with(|m| m.values().filter(|u| u.is_expired(now)).cloned().collect());
        expired.sort_by_key(|u| u.expires_at);
        expired
    }

    async fn count_open(&self, owner: &UploadOwner, now: Instant) -> i32 {
        self.with(|m| {
            m.values()
                .filter(|u| u.owner == *owner && !u.is_expired(now))
                .count() as i32
        })
    }

    async fn transfer_owner(&self, from: &UploadOwner, to: &UploadOwner) -> i32 {
        self.with(|m| {
            let mut moved = 0;
            for u in m.values_mut().filter(|u| u.owner == *from) {
                u.owner = to.clone();
                moved += 1;
            }
            moved
        })
    }
}
