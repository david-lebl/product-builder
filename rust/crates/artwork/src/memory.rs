//! In-memory artwork adapter (Scala `02-o-memory` `ArtworkMemory`): the repository and the `ArtworkService` over it.

use std::collections::BTreeMap;
use std::sync::{Arc, Mutex};

use async_trait::async_trait;

use mp_shared::{ArtworkId, BlobStorage, EventBus};

use crate::core::live::ArtworkServiceLive;
use crate::core::staged::InMemoryStagedUploads;
use crate::core::submission::{ArtworkRepository, ArtworkSubmission};
use crate::model::ArtworkOwner;
use crate::policy::ArtworkStoragePolicy;
use crate::service::ArtworkService;

/// Submissions keyed by id (`find_by_owner` lists them in id order, like the PostgreSQL adapter).
#[derive(Default)]
pub(crate) struct InMemoryArtworkRepository {
    submissions: Mutex<BTreeMap<ArtworkId, ArtworkSubmission>>,
}

impl InMemoryArtworkRepository {
    pub(crate) fn new(initial: Vec<ArtworkSubmission>) -> Self {
        InMemoryArtworkRepository {
            submissions: Mutex::new(initial.into_iter().map(|s| (s.id.clone(), s)).collect()),
        }
    }

    fn with<A>(&self, f: impl FnOnce(&mut BTreeMap<ArtworkId, ArtworkSubmission>) -> A) -> A {
        f(&mut self.submissions.lock().expect("artwork repository lock"))
    }
}

#[async_trait]
impl ArtworkRepository for InMemoryArtworkRepository {
    async fn find_by_id(&self, id: &ArtworkId) -> Option<ArtworkSubmission> {
        self.with(|m| m.get(id).cloned())
    }

    async fn find_by_owner(&self, owner: &ArtworkOwner) -> Vec<ArtworkSubmission> {
        self.with(|m| m.values().filter(|s| s.owner == *owner).cloned().collect())
    }

    async fn save(&self, submission: &ArtworkSubmission) {
        self.with(|m| m.insert(submission.id.clone(), submission.clone()));
    }

    async fn delete(&self, id: &ArtworkId) {
        self.with(|m| m.remove(id));
    }
}

/// In-memory `ArtworkService` over `blobs` (Scala `ArtworkMemory.service(eventBus, blobs, policy, initial)`). The
/// files `initial` references must already be stored in `blobs`. Bytes always travel through the API here (no
/// direct uploads).
pub fn service(
    event_bus: EventBus,
    blobs: Arc<dyn BlobStorage>,
    policy: ArtworkStoragePolicy,
    initial: Vec<ArtworkSubmission>,
) -> Arc<dyn ArtworkService> {
    Arc::new(ArtworkServiceLive::new(
        Arc::new(InMemoryArtworkRepository::new(initial)),
        Arc::new(InMemoryStagedUploads::new()),
        event_bus,
        blobs,
        policy,
        None,
    ))
}
