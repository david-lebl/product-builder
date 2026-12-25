//! Scala `02-o-memory` `DesignMemory`: in-memory repositories and the design services over them (the reference
//! adapter of the repository contract spec).

use std::collections::{BTreeMap, BTreeSet, HashMap};
use std::sync::{Arc, Mutex};

use async_trait::async_trait;
use mp_shared::{
    BlobStorage, DesignId, DesignSnapshotId, EventBus, Instant, OrderId, Sha256Digest, Shopper,
    time,
};

use crate::api::{DesignAssetRecord, DesignProject, DesignServices, DesignSnapshot};
use crate::core::{
    DesignAssetRepository, DesignProductionServiceLive, DesignRepository, DesignServiceLive,
    DesignSnapshotRepository, ProductionOutputRepository,
};
use crate::model::AssetId;
use crate::production::{
    PdfRenderer, ProductionOutput, ProductionOutputId, ProductionOutputStatus,
};

#[derive(Default)]
struct InMemoryDesignRepository {
    projects: Mutex<HashMap<DesignId, DesignProject>>,
}

#[async_trait]
impl DesignRepository for InMemoryDesignRepository {
    async fn find_by_id(&self, id: &DesignId) -> Option<DesignProject> {
        self.projects.lock().unwrap().get(id).cloned()
    }

    async fn find_by_owner(&self, owner: &Shopper) -> Vec<DesignProject> {
        let mut found: Vec<DesignProject> = self
            .projects
            .lock()
            .unwrap()
            .values()
            .filter(|p| &p.owner == owner)
            .cloned()
            .collect();
        // Newest first; ties broken by id, ascending — the same order as the PostgreSQL adapter's
        // `ORDER BY updated_at DESC, id COLLATE "C"` (Scala leaves ties in map iteration order). `list_by_owner`
        // re-sorts stably and reverses, so its ties come out by id, descending.
        found.sort_by(|a, b| {
            b.updated_at
                .cmp(&a.updated_at)
                .then_with(|| a.id.value().cmp(b.id.value()))
        });
        found
    }

    async fn save(&self, project: &DesignProject) {
        self.projects
            .lock()
            .unwrap()
            .insert(project.id.clone(), project.clone());
    }

    async fn delete(&self, id: &DesignId) {
        self.projects.lock().unwrap().remove(id);
    }
}

#[derive(Default)]
struct AssetState {
    assets: HashMap<AssetId, DesignAssetRecord>,
    owners: HashMap<Shopper, BTreeSet<AssetId>>,
}

#[derive(Default)]
struct InMemoryDesignAssetRepository {
    state: Mutex<AssetState>,
}

#[async_trait]
impl DesignAssetRepository for InMemoryDesignAssetRepository {
    async fn save(&self, asset: &DesignAssetRecord, owner: &Shopper) {
        let mut st = self.state.lock().unwrap();
        st.assets
            .entry(asset.id.clone())
            .or_insert_with(|| asset.clone());
        st.owners
            .entry(owner.clone())
            .or_default()
            .insert(asset.id.clone());
    }

    async fn find_owned_by_id(&self, owner: &Shopper, id: &AssetId) -> Option<DesignAssetRecord> {
        let st = self.state.lock().unwrap();
        let owned = st.owners.get(owner).is_some_and(|s| s.contains(id));
        if owned {
            st.assets.get(id).cloned()
        } else {
            None
        }
    }

    async fn find_owned_by_sha256s(
        &self,
        owner: &Shopper,
        sha256s: &[Sha256Digest],
    ) -> Vec<DesignAssetRecord> {
        let st = self.state.lock().unwrap();
        let wanted: BTreeSet<&Sha256Digest> = sha256s.iter().collect();
        st.owners
            .get(owner)
            .into_iter()
            .flatten()
            .filter_map(|id| st.assets.get(id))
            .filter(|a| wanted.contains(&a.sha256))
            .cloned()
            .collect()
    }

    async fn find_by_ids(&self, ids: &BTreeSet<AssetId>) -> BTreeMap<AssetId, DesignAssetRecord> {
        let st = self.state.lock().unwrap();
        ids.iter()
            .filter_map(|id| st.assets.get(id).map(|a| (id.clone(), a.clone())))
            .collect()
    }

    async fn transfer_owner(&self, from: &Shopper, to: &Shopper) -> i32 {
        let mut st = self.state.lock().unwrap();
        match st.owners.remove(from) {
            Some(moving) if !moving.is_empty() => {
                let n = moving.len() as i32;
                st.owners.entry(to.clone()).or_default().extend(moving);
                n
            }
            _ => 0,
        }
    }
}

#[derive(Default)]
struct InMemoryDesignSnapshotRepository {
    snapshots: Mutex<HashMap<DesignSnapshotId, DesignSnapshot>>,
}

#[async_trait]
impl DesignSnapshotRepository for InMemoryDesignSnapshotRepository {
    async fn insert(&self, snapshot: &DesignSnapshot) {
        self.snapshots
            .lock()
            .unwrap()
            .insert(snapshot.id.clone(), snapshot.clone());
    }

    async fn find_by_id(&self, id: &DesignSnapshotId) -> Option<DesignSnapshot> {
        self.snapshots.lock().unwrap().get(id).cloned()
    }

    async fn find_by_order(&self, order_id: &OrderId) -> Vec<DesignSnapshot> {
        let mut found: Vec<DesignSnapshot> = self
            .snapshots
            .lock()
            .unwrap()
            .values()
            .filter(|s| &s.order_id == order_id)
            .cloned()
            .collect();
        found.sort_by_key(|s| (s.line_index, s.created_at));
        found
    }
}

/// Outputs with the time each one (last) started `Generating`.
#[derive(Default)]
struct InMemoryProductionOutputRepository {
    outputs: Mutex<HashMap<ProductionOutputId, (ProductionOutput, Option<Instant>)>>,
}

#[async_trait]
impl ProductionOutputRepository for InMemoryProductionOutputRepository {
    async fn save(&self, output: &ProductionOutput) {
        let now = time::now();
        let mut m = self.outputs.lock().unwrap();
        let prev_started = m.get(&output.id).and_then(|(_, s)| *s);
        let started = match output.status {
            ProductionOutputStatus::Generating {} => prev_started.or(Some(now)),
            ProductionOutputStatus::Queued {} => None,
            _ => prev_started,
        };
        m.insert(output.id.clone(), (output.clone(), started));
    }

    async fn find_by_id(&self, id: &ProductionOutputId) -> Option<ProductionOutput> {
        self.outputs.lock().unwrap().get(id).map(|(o, _)| o.clone())
    }

    async fn find_by_order(&self, order_id: &OrderId) -> Vec<ProductionOutput> {
        let mut found: Vec<ProductionOutput> = self
            .outputs
            .lock()
            .unwrap()
            .values()
            .map(|(o, _)| o)
            .filter(|o| &o.order_id == order_id)
            .cloned()
            .collect();
        found.sort_by_key(|o| o.created_at);
        found.reverse();
        found
    }

    async fn claim_queued(&self, limit: i32) -> Vec<ProductionOutput> {
        let bounded = limit.max(1) as usize;
        let now = time::now();
        let mut m = self.outputs.lock().unwrap();
        let mut queued: Vec<ProductionOutput> = m
            .values()
            .map(|(o, _)| o)
            .filter(|o| o.status == ProductionOutputStatus::Queued {})
            .cloned()
            .collect();
        queued.sort_by(|a, b| (a.created_at, a.id.value()).cmp(&(b.created_at, b.id.value())));
        let claimed: Vec<ProductionOutput> = queued
            .into_iter()
            .take(bounded)
            .map(|o| ProductionOutput {
                status: ProductionOutputStatus::Generating {},
                ..o
            })
            .collect();
        for o in &claimed {
            m.insert(o.id.clone(), (o.clone(), Some(now)));
        }
        claimed
    }

    async fn requeue_stale_generating(&self, older_than: Instant) -> i32 {
        let mut m = self.outputs.lock().unwrap();
        let mut count = 0;
        for (out, started) in m.values_mut() {
            let effective_start = started.unwrap_or(out.created_at);
            if out.status == (ProductionOutputStatus::Generating {}) && effective_start < older_than
            {
                count += 1;
                out.status = ProductionOutputStatus::Queued {};
                *started = None;
            }
        }
        count
    }
}

/// The four in-memory repositories (Scala `DesignMemory.Repositories`).
#[derive(Clone)]
pub(crate) struct Repositories {
    pub projects: Arc<dyn DesignRepository>,
    pub assets: Arc<dyn DesignAssetRepository>,
    pub snapshots: Arc<dyn DesignSnapshotRepository>,
    pub outputs: Arc<dyn ProductionOutputRepository>,
}

pub(crate) fn repositories() -> Repositories {
    Repositories {
        projects: Arc::new(InMemoryDesignRepository::default()),
        assets: Arc::new(InMemoryDesignAssetRepository::default()),
        snapshots: Arc::new(InMemoryDesignSnapshotRepository::default()),
        outputs: Arc::new(InMemoryProductionOutputRepository::default()),
    }
}

/// Builds both design services over one set of repositories (shared by the memory and Postgres constructors).
pub(crate) fn services_over(
    repos: Repositories,
    blobs: Arc<dyn BlobStorage>,
    events: Option<EventBus>,
    renderer: Arc<dyn PdfRenderer>,
) -> DesignServices {
    DesignServices {
        designs: Arc::new(DesignServiceLive::new(
            repos.projects,
            repos.assets.clone(),
            repos.snapshots.clone(),
            blobs.clone(),
            events.clone(),
        )),
        production: Arc::new(DesignProductionServiceLive::new(
            repos.snapshots,
            repos.assets,
            repos.outputs,
            blobs,
            renderer,
            events,
        )),
    }
}

/// Scala `DesignMemory.services(blobs, events, renderer)`: fresh, empty in-memory design services. Pass
/// [`crate::StubPdfRenderer::shared()`] as `renderer` for the Scala default.
pub fn services(
    blobs: Arc<dyn BlobStorage>,
    events: Option<EventBus>,
    renderer: Arc<dyn PdfRenderer>,
) -> DesignServices {
    services_over(repositories(), blobs, events, renderer)
}
