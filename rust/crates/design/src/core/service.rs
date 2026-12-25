//! Scala `DesignServiceLive`.

use std::collections::BTreeMap;
use std::sync::Arc;

use async_trait::async_trait;
use mp_shared::{
    ArtworkId, BlobContent, BlobStorage, DesignId, DesignSnapshotId, EventBus, OrderId,
    Sha256Digest, Shopper, time,
};

use super::{DesignAssetRepository, DesignRepository, DesignSnapshotRepository};
use crate::api::*;
use crate::model::{AssetId, DesignDocument, java_trim};
use crate::validation;

pub struct DesignServiceLive {
    repo: Arc<dyn DesignRepository>,
    assets: Arc<dyn DesignAssetRepository>,
    snapshots: Arc<dyn DesignSnapshotRepository>,
    blobs: Arc<dyn BlobStorage>,
    events: Option<EventBus>,
}

impl DesignServiceLive {
    pub(crate) fn new(
        repo: Arc<dyn DesignRepository>,
        assets: Arc<dyn DesignAssetRepository>,
        snapshots: Arc<dyn DesignSnapshotRepository>,
        blobs: Arc<dyn BlobStorage>,
        events: Option<EventBus>,
    ) -> Self {
        DesignServiceLive {
            repo,
            assets,
            snapshots,
            blobs,
            events,
        }
    }

    fn valid_name(name: &str) -> Result<String, DesignError> {
        let t = java_trim(name);
        if t.is_empty() || t.encode_utf16().count() > 120 {
            Err(DesignError::InvalidName {
                name: name.to_string(),
            })
        } else {
            Ok(t.to_string())
        }
    }

    fn valid_document(doc: &DesignDocument) -> Result<DesignDocument, DesignError> {
        validation::validate(doc.prune_assets())
            .map_err(|errors| DesignError::InvalidDocument { errors })
    }

    async fn load(&self, id: &DesignId) -> Result<DesignProject, DesignError> {
        self.repo
            .find_by_id(id)
            .await
            .ok_or_else(|| DesignError::NotFound { id: id.clone() })
    }

    async fn owned(
        &self,
        id: &DesignId,
        requester: &Shopper,
    ) -> Result<DesignProject, DesignError> {
        let p = self.load(id).await?;
        if &p.owner == requester {
            Ok(p)
        } else {
            Err(DesignError::AccessDenied { id: id.clone() })
        }
    }
}

#[async_trait]
impl DesignService for DesignServiceLive {
    async fn create(&self, cmd: CreateDesignCmd) -> Result<DesignProject, DesignError> {
        if self.repo.find_by_id(&cmd.id).await.is_some() {
            return Err(DesignError::AlreadyExists { id: cmd.id });
        }
        let name = Self::valid_name(&cmd.name)?;
        let doc = Self::valid_document(&cmd.document)?;
        let now = time::now();
        let project = DesignProject {
            id: cmd.id,
            name,
            owner: cmd.owner,
            document: doc,
            revision: 1,
            status: DesignStatus::Draft {},
            created_at: now,
            updated_at: now,
        };
        self.repo.save(&project).await;
        Ok(project)
    }

    async fn save(&self, cmd: SaveDesignCmd) -> Result<DesignProject, DesignError> {
        let current = self.owned(&cmd.id, &cmd.requester).await?;
        if !current.is_editable() {
            return Err(DesignError::NotEditable { id: cmd.id });
        }
        if current.revision != cmd.expected_revision {
            return Err(DesignError::RevisionConflict {
                id: cmd.id,
                expected: cmd.expected_revision,
                actual: current.revision,
            });
        }
        let name = Self::valid_name(&cmd.name)?;
        let doc = Self::valid_document(&cmd.document)?;
        let next = DesignProject {
            name,
            document: doc,
            revision: current.revision + 1,
            updated_at: time::now(),
            ..current
        };
        self.repo.save(&next).await;
        Ok(next)
    }

    async fn get(&self, id: &DesignId, requester: &Shopper) -> Result<DesignProject, DesignError> {
        self.owned(id, requester).await
    }

    async fn list_by_owner(&self, owner: &Shopper) -> Vec<DesignSummary> {
        let mut projects: Vec<DesignProject> = self
            .repo
            .find_by_owner(owner)
            .await
            .into_iter()
            .filter(|p| p.status != DesignStatus::Archived {})
            .collect();
        projects.sort_by_key(|p| p.updated_at);
        projects.reverse();
        projects.iter().map(DesignProject::summary).collect()
    }

    async fn rename(
        &self,
        id: &DesignId,
        requester: &Shopper,
        name: &str,
    ) -> Result<DesignProject, DesignError> {
        let current = self.owned(id, requester).await?;
        let n = Self::valid_name(name)?;
        let next = DesignProject {
            name: n,
            revision: current.revision + 1,
            updated_at: time::now(),
            ..current
        };
        self.repo.save(&next).await;
        Ok(next)
    }

    async fn duplicate(
        &self,
        id: &DesignId,
        new_id: &DesignId,
        requester: &Shopper,
        name: &str,
    ) -> Result<DesignProject, DesignError> {
        let source = self.owned(id, requester).await?;
        self.create(CreateDesignCmd {
            id: new_id.clone(),
            owner: requester.clone(),
            name: name.to_string(),
            document: source.document,
        })
        .await
    }

    async fn delete(&self, id: &DesignId, requester: &Shopper) -> Result<(), DesignError> {
        let current = self.owned(id, requester).await?;
        match current.status {
            DesignStatus::Submitted { .. } => {
                // Keep submitted designs for production; hide them from the owner instead.
                let archived = DesignProject {
                    status: DesignStatus::Archived {},
                    updated_at: time::now(),
                    ..current
                };
                self.repo.save(&archived).await;
            }
            _ => self.repo.delete(id).await,
        }
        Ok(())
    }

    async fn mark_submitted(
        &self,
        id: &DesignId,
        requester: &Shopper,
        artwork_id: &ArtworkId,
    ) -> Result<DesignProject, DesignError> {
        let current = self.owned(id, requester).await?;
        let now = time::now();
        let next = DesignProject {
            status: DesignStatus::Submitted {
                artwork_id: artwork_id.clone(),
                submitted_at: now,
            },
            updated_at: now,
            ..current
        };
        self.repo.save(&next).await;
        if let Some(bus) = &self.events {
            bus.publish(DesignSubmitted {
                design_id: id.clone(),
                artwork_id: artwork_id.clone(),
                revision: next.revision,
                occurred_at: now,
            })
            .await;
        }
        Ok(next)
    }

    async fn transfer_designs(&self, from: &Shopper, to: &Shopper) -> i32 {
        let designs = self.repo.find_by_owner(from).await;
        let now = time::now();
        let moved = designs.len() as i32;
        for p in designs {
            let revision = p.revision + 1;
            let next = DesignProject {
                owner: to.clone(),
                revision,
                updated_at: now,
                ..p
            };
            self.repo.save(&next).await;
        }
        self.assets.transfer_owner(from, to).await;
        moved
    }

    async fn get_for_production(&self, id: &DesignId) -> Result<DesignProject, DesignError> {
        self.load(id).await
    }

    async fn check_assets(
        &self,
        owner: &Shopper,
        sha256s: &[Sha256Digest],
    ) -> BTreeMap<Sha256Digest, DesignAssetRecord> {
        if sha256s.is_empty() {
            return BTreeMap::new();
        }
        let mut distinct: Vec<Sha256Digest> = Vec::new();
        for s in sha256s {
            if !distinct.contains(s) {
                distinct.push(s.clone());
            }
        }
        self.assets
            .find_owned_by_sha256s(owner, &distinct)
            .await
            .into_iter()
            .map(|a| (a.sha256.clone(), a))
            .collect()
    }

    async fn register_asset(
        &self,
        cmd: RegisterDesignAssetCmd,
    ) -> Result<DesignAssetRecord, DesignError> {
        let record = DesignAssetRecord {
            id: DesignAssetRecord::id_for_sha256(&cmd.sha256),
            sha256: cmd.sha256,
            storage_key: cmd.storage_key,
            file_name: cmd.file_name,
            format: cmd.format,
            pixel_width: cmd.pixel_width.max(1),
            pixel_height: cmd.pixel_height.max(1),
            size: cmd.size,
            created_at: time::now(),
        };
        self.assets.save(&record, &cmd.owner).await;
        Ok(record)
    }

    async fn get_asset(
        &self,
        asset_id: &AssetId,
        requester: &Shopper,
    ) -> Result<DesignAssetRecord, DesignError> {
        self.assets
            .find_owned_by_id(requester, asset_id)
            .await
            .ok_or_else(|| DesignError::AssetNotFound {
                asset_id: asset_id.clone(),
            })
    }

    async fn open_asset(
        &self,
        asset_id: &AssetId,
        requester: &Shopper,
    ) -> Result<(DesignAssetRecord, BlobContent), DesignError> {
        let record = self.get_asset(asset_id, requester).await?;
        let content = self
            .blobs
            .open(&record.storage_key)
            .await
            .map_err(|e| DesignError::StorageUnavailable {
                detail: e.message(),
            })?
            .ok_or_else(|| DesignError::AssetNotFound {
                asset_id: asset_id.clone(),
            })?;
        Ok((record, content))
    }

    async fn create_snapshot(&self, cmd: CreateSnapshotCmd) -> Result<DesignSnapshot, DesignError> {
        let project = self.owned(&cmd.design_id, &cmd.requester).await?;
        let pruned = project.document.prune_assets();
        let pending = pruned.pending_uploads();
        if !pending.is_empty() {
            return Err(DesignError::PendingAssetUploads {
                design_id: cmd.design_id,
                asset_ids: pending.into_iter().map(|a| a.id).collect(),
            });
        }
        let now = time::now();
        let snapshot = DesignSnapshot {
            id: cmd.snapshot_id,
            design_id: project.id,
            source_revision: project.revision,
            name: project.name,
            document: pruned,
            order_id: cmd.order_id,
            line_index: cmd.line_index,
            component_key: cmd.component_key,
            artwork_id: cmd.artwork_id,
            created_at: now,
        };
        self.snapshots.insert(&snapshot).await;
        if let Some(bus) = &self.events {
            bus.publish(DesignSnapshotCreated {
                snapshot_id: snapshot.id.clone(),
                design_id: snapshot.design_id.clone(),
                order_id: snapshot.order_id.clone(),
                line_index: snapshot.line_index,
                component_key: snapshot.component_key.clone(),
                artwork_id: snapshot.artwork_id.clone(),
                occurred_at: now,
            })
            .await;
        }
        Ok(snapshot)
    }

    async fn get_snapshot(
        &self,
        snapshot_id: &DesignSnapshotId,
    ) -> Result<DesignSnapshot, DesignError> {
        self.snapshots
            .find_by_id(snapshot_id)
            .await
            .ok_or_else(|| DesignError::SnapshotNotFound {
                snapshot_id: snapshot_id.clone(),
            })
    }

    async fn list_snapshots_by_order(&self, order_id: &OrderId) -> Vec<DesignSnapshot> {
        self.snapshots.find_by_order(order_id).await
    }
}
