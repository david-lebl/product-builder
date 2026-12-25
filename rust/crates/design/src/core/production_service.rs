//! Scala `DesignProductionServiceLive`.

use std::panic::AssertUnwindSafe;
use std::sync::Arc;

use async_trait::async_trait;
use futures::FutureExt;
use mp_shared::{
    BlobContent, BlobError, BlobStorage, DesignSnapshotId, EventBus, FileFormat, Instant,
    MediaType, OrderId, Sha256, blob, time,
};

use super::{DesignAssetRepository, DesignSnapshotRepository, ProductionOutputRepository};
use crate::api::*;
use crate::production::*;

pub struct DesignProductionServiceLive {
    snapshots: Arc<dyn DesignSnapshotRepository>,
    assets: Arc<dyn DesignAssetRepository>,
    outputs: Arc<dyn ProductionOutputRepository>,
    blobs: Arc<dyn BlobStorage>,
    renderer: Arc<dyn PdfRenderer>,
    events: Option<EventBus>,
}

/// Message of a caught panic (Scala `Effects.describe` of a defect).
pub(crate) fn panic_message(payload: &(dyn std::any::Any + Send)) -> String {
    if let Some(s) = payload.downcast_ref::<&str>() {
        (*s).to_string()
    } else if let Some(s) = payload.downcast_ref::<String>() {
        s.clone()
    } else {
        "panic".to_string()
    }
}

impl DesignProductionServiceLive {
    pub(crate) fn new(
        snapshots: Arc<dyn DesignSnapshotRepository>,
        assets: Arc<dyn DesignAssetRepository>,
        outputs: Arc<dyn ProductionOutputRepository>,
        blobs: Arc<dyn BlobStorage>,
        renderer: Arc<dyn PdfRenderer>,
        events: Option<EventBus>,
    ) -> Self {
        DesignProductionServiceLive {
            snapshots,
            assets,
            outputs,
            blobs,
            renderer,
            events,
        }
    }

    async fn snapshot(&self, id: &DesignSnapshotId) -> Result<DesignSnapshot, DesignError> {
        self.snapshots
            .find_by_id(id)
            .await
            .ok_or_else(|| DesignError::SnapshotNotFound {
                snapshot_id: id.clone(),
            })
    }

    fn profile(id: &ProductionProfileId) -> Result<ProductionProfile, DesignError> {
        ProductionProfiles::find(id).ok_or_else(|| DesignError::ProfileNotFound {
            profile_id: id.clone(),
        })
    }

    fn build_output(
        cmd: &GenerateProductionPdfCmd,
        snapshot: &DesignSnapshot,
        profile: &ProductionProfile,
        status: ProductionOutputStatus,
        now: Instant,
    ) -> ProductionOutput {
        ProductionOutput {
            id: cmd.output_id.clone(),
            snapshot_id: snapshot.id.clone(),
            order_id: snapshot.order_id.clone(),
            line_index: snapshot.line_index,
            component_key: snapshot.component_key.clone(),
            artwork_id: snapshot.artwork_id.clone(),
            profile_id: profile.id.clone(),
            profile_name: profile.name.clone(),
            rip_provider: profile.rip_provider,
            packaging: profile.packaging,
            status,
            files: Vec::new(),
            requested_by: cmd.requested_by.clone(),
            created_at: now,
            completed_at: None,
            include_white_underprint: cmd.include_white_underprint,
        }
    }

    async fn render_claimed(
        &self,
        initial: ProductionOutput,
        snapshot: DesignSnapshot,
        profile: ProductionProfile,
    ) -> ProductionOutput {
        let asset_map = self
            .assets
            .find_by_ids(&snapshot.document.used_asset_ids())
            .await;
        let req = RenderProductionPdfRequest {
            snapshot,
            profile,
            assets: asset_map,
            include_white_underprint: initial.include_white_underprint,
        };
        let rendered = AssertUnwindSafe(self.renderer.render(&req))
            .catch_unwind()
            .await;
        match rendered {
            Ok(Ok(files)) => self.store_rendered_files(initial, files).await,
            Ok(Err(reason)) => self.mark_failed(initial, reason).await,
            Err(panic) => self.mark_failed(initial, panic_message(&*panic)).await,
        }
    }

    async fn store_all(
        &self,
        initial: &ProductionOutput,
        files: Vec<RenderedPdfFile>,
    ) -> Result<Vec<ProductionFile>, BlobError> {
        let mut stored = Vec::with_capacity(files.len());
        for rf in files {
            let key = ProductionArea::file_key(&initial.order_id, &initial.id, rf.role)
                .unwrap_or_else(|e| panic!("{}", e.message()));
            let sha = Sha256::digest(&rf.bytes);
            let info = self
                .blobs
                .put(&key, &MediaType::pdf(), blob::stream_of(rf.bytes))
                .await?;
            stored.push(ProductionFile {
                role: rf.role,
                file_name: rf.file_name,
                blob_key: info.key,
                format: FileFormat::Pdf,
                size: info.size,
                sha256: sha,
            });
        }
        Ok(stored)
    }

    async fn store_rendered_files(
        &self,
        initial: ProductionOutput,
        files: Vec<RenderedPdfFile>,
    ) -> ProductionOutput {
        let result = AssertUnwindSafe(self.store_all(&initial, files))
            .catch_unwind()
            .await;
        let stored = match result {
            Ok(Ok(stored)) => stored,
            Ok(Err(e)) => {
                let reason = format!("Failed to store generated PDF: {}", e.message());
                return self.mark_failed(initial, reason).await;
            }
            Err(panic) => {
                let reason = format!("Failed to store generated PDF: {}", panic_message(&*panic));
                return self.mark_failed(initial, reason).await;
            }
        };
        let done_at = time::now();
        let ready = ProductionOutput {
            status: ProductionOutputStatus::Ready {},
            files: stored,
            completed_at: Some(done_at),
            ..initial
        };
        self.outputs.save(&ready).await;
        if let Some(bus) = &self.events {
            bus.publish(ProductionPdfGenerated {
                output_id: ready.id.clone(),
                order_id: ready.order_id.clone(),
                snapshot_id: ready.snapshot_id.clone(),
                profile_id: ready.profile_id.clone(),
                occurred_at: done_at,
            })
            .await;
        }
        ready
    }

    async fn mark_failed(&self, initial: ProductionOutput, reason: String) -> ProductionOutput {
        let failed = ProductionOutput {
            status: ProductionOutputStatus::Failed { reason },
            completed_at: Some(time::now()),
            ..initial
        };
        self.outputs.save(&failed).await;
        failed
    }
}

#[async_trait]
impl DesignProductionService for DesignProductionServiceLive {
    fn list_profiles(&self) -> Vec<ProductionProfile> {
        ProductionProfiles::all()
    }

    async fn recommend_profile(
        &self,
        snapshot_id: &DesignSnapshotId,
    ) -> Result<ProductionProfile, DesignError> {
        let s = self.snapshot(snapshot_id).await?;
        Ok(ProductionProfiles::recommend_for(&s.document))
    }

    async fn enqueue(
        &self,
        cmd: GenerateProductionPdfCmd,
    ) -> Result<ProductionOutput, DesignError> {
        let snapshot = self.snapshot(&cmd.snapshot_id).await?;
        let profile = Self::profile(&cmd.profile_id)?;
        let queued = Self::build_output(
            &cmd,
            &snapshot,
            &profile,
            ProductionOutputStatus::Queued {},
            time::now(),
        );
        self.outputs.save(&queued).await;
        Ok(queued)
    }

    async fn generate(
        &self,
        cmd: GenerateProductionPdfCmd,
    ) -> Result<ProductionOutput, DesignError> {
        let snapshot = self.snapshot(&cmd.snapshot_id).await?;
        let profile = Self::profile(&cmd.profile_id)?;
        let initial = Self::build_output(
            &cmd,
            &snapshot,
            &profile,
            ProductionOutputStatus::Generating {},
            time::now(),
        );
        self.outputs.save(&initial).await;
        Ok(self.render_claimed(initial, snapshot, profile).await)
    }

    async fn process_queued(&self, limit: i32) -> ProductionDispatchReport {
        let claimed = self.outputs.claim_queued(limit.max(1)).await;
        let mut report = ProductionDispatchReport::default();
        for job in claimed {
            let snap = self.snapshots.find_by_id(&job.snapshot_id).await;
            let profile = ProductionProfiles::find(&job.profile_id);
            let done = match (snap, profile) {
                (Some(snap), Some(profile)) => self.render_claimed(job, snap, profile).await,
                (None, _) => {
                    let reason = format!("Design snapshot '{}' not found", job.snapshot_id);
                    self.mark_failed(job, reason).await
                }
                (_, None) => {
                    let reason = format!("Production profile '{}' not found", job.profile_id);
                    self.mark_failed(job, reason).await
                }
            };
            report.processed += 1;
            match done.status {
                ProductionOutputStatus::Ready {} => report.ready += 1,
                ProductionOutputStatus::Failed { .. } => report.failed += 1,
                _ => {}
            }
        }
        report
    }

    async fn recover_stale_generating(&self, older_than: Instant) -> i32 {
        self.outputs.requeue_stale_generating(older_than).await
    }

    async fn list_by_order(&self, order_id: &OrderId) -> Vec<ProductionOutput> {
        let mut outs = self.outputs.find_by_order(order_id).await;
        outs.sort_by_key(|o| o.created_at);
        outs.reverse();
        outs
    }

    async fn get_output(
        &self,
        output_id: &ProductionOutputId,
    ) -> Result<ProductionOutput, DesignError> {
        self.outputs
            .find_by_id(output_id)
            .await
            .ok_or_else(|| DesignError::OutputNotFound {
                output_id: output_id.clone(),
            })
    }

    async fn open_file(
        &self,
        output_id: &ProductionOutputId,
        role: ProductionFileRole,
    ) -> Result<(ProductionFile, BlobContent), DesignError> {
        let not_found = || DesignError::OutputFileNotFound {
            output_id: output_id.clone(),
            role,
        };
        let out = self.get_output(output_id).await?;
        let file = out
            .files
            .into_iter()
            .find(|f| f.role == role)
            .ok_or_else(not_found)?;
        let blob = self
            .blobs
            .open(&file.blob_key)
            .await
            .map_err(|e| DesignError::StorageUnavailable {
                detail: e.message(),
            })?
            .ok_or_else(not_found)?;
        Ok((file, blob))
    }
}
