//! Outbound persistence ports (Scala `private[design]` traits; in-memory in `memory`, PostgreSQL in `db`).

use std::collections::{BTreeMap, BTreeSet};

use async_trait::async_trait;
use mp_shared::{DesignId, DesignSnapshotId, Instant, OrderId, Sha256Digest, Shopper};

use crate::api::{DesignAssetRecord, DesignProject, DesignSnapshot};
use crate::model::AssetId;
use crate::production::{ProductionOutput, ProductionOutputId};

/// Editable design projects.
#[async_trait]
pub(crate) trait DesignRepository: Send + Sync {
    async fn find_by_id(&self, id: &DesignId) -> Option<DesignProject>;
    /// Most recently updated first.
    async fn find_by_owner(&self, owner: &Shopper) -> Vec<DesignProject>;
    /// Inserts or replaces the project (revision checks happen in the service).
    async fn save(&self, project: &DesignProject);
    async fn delete(&self, id: &DesignId);
}

/// Content-addressed photo originals and per-shopper access grants.
#[async_trait]
pub(crate) trait DesignAssetRepository: Send + Sync {
    /// Inserts the record unless it exists (first upload wins) and grants it to `owner`.
    async fn save(&self, asset: &DesignAssetRecord, owner: &Shopper);
    async fn find_owned_by_id(&self, owner: &Shopper, id: &AssetId) -> Option<DesignAssetRecord>;
    async fn find_owned_by_sha256s(
        &self,
        owner: &Shopper,
        sha256s: &[Sha256Digest],
    ) -> Vec<DesignAssetRecord>;
    async fn find_by_ids(&self, ids: &BTreeSet<AssetId>) -> BTreeMap<AssetId, DesignAssetRecord>;
    /// Moves every grant of `from` to `to`; returns the number of grants moved.
    async fn transfer_owner(&self, from: &Shopper, to: &Shopper) -> i32;
}

/// Immutable checkout snapshots.
#[async_trait]
pub(crate) trait DesignSnapshotRepository: Send + Sync {
    async fn insert(&self, snapshot: &DesignSnapshot);
    async fn find_by_id(&self, id: &DesignSnapshotId) -> Option<DesignSnapshot>;
    /// By line index, then creation time.
    async fn find_by_order(&self, order_id: &OrderId) -> Vec<DesignSnapshot>;
}

/// Backoffice-only manufacturing PDF outputs.
#[async_trait]
pub(crate) trait ProductionOutputRepository: Send + Sync {
    async fn save(&self, output: &ProductionOutput);
    async fn find_by_id(&self, id: &ProductionOutputId) -> Option<ProductionOutput>;
    /// Newest first.
    async fn find_by_order(&self, order_id: &OrderId) -> Vec<ProductionOutput>;
    /// Atomically claims up to `limit` (≥ 1) oldest `Queued` jobs, transitioning them to `Generating`.
    async fn claim_queued(&self, limit: i32) -> Vec<ProductionOutput>;
    /// Resets `Generating` jobs started before `older_than` back to `Queued` (crash recovery).
    async fn requeue_stale_generating(&self, older_than: Instant) -> i32;
}
