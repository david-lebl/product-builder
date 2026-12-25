//! Port of `modules/design/02-o-db/src/test/.../DesignRepositoryContractSpec.scala`: the same scenarios against the
//! in-memory and the PostgreSQL repositories.

use std::collections::{BTreeMap, BTreeSet};

use chrono::{DateTime, Duration, Utc};
use mp_shared::*;
use pretty_assertions::assert_eq;

use crate::memory::Repositories;
use crate::*;

fn t0() -> Instant {
    DateTime::parse_from_rfc3339("2026-12-08T10:00:00Z")
        .unwrap()
        .with_timezone(&Utc)
}

fn guest() -> Shopper {
    Shopper::guest(GuestId::unchecked("guest-1"))
}

fn customer() -> Shopper {
    Shopper::customer(CustomerId::unchecked("cust-1"))
}

fn sticker() -> DesignDocument {
    presets::blank(DesignProductKind::Sticker, None)
}

async fn postgres() -> Repositories {
    crate::db::repositories(
        mp_platform_db::testing::fresh_database([crate::db::migrations()]).await,
    )
}

async fn projects_round_trip(repos: Repositories) {
    let p1 = DesignProject {
        id: DesignId::unchecked("d-1"),
        name: "Sticker 1".into(),
        owner: guest(),
        document: sticker(),
        revision: 1,
        status: DesignStatus::Draft {},
        created_at: t0(),
        updated_at: t0(),
    };
    let p1_sub = DesignProject {
        owner: customer(),
        revision: 2,
        status: DesignStatus::Submitted {
            artwork_id: ArtworkId::unchecked("art-1"),
            submitted_at: t0() + Duration::seconds(30),
        },
        updated_at: t0() + Duration::seconds(30),
        ..p1.clone()
    };
    repos.projects.save(&p1).await;
    let found1 = repos.projects.find_by_id(&p1.id).await;
    let by_g = repos.projects.find_by_owner(&guest()).await;
    repos.projects.save(&p1_sub).await;
    let found2 = repos.projects.find_by_id(&p1.id).await;
    let by_g2 = repos.projects.find_by_owner(&guest()).await;
    let by_c = repos.projects.find_by_owner(&customer()).await;
    repos.projects.delete(&p1.id).await;
    let gone = repos.projects.find_by_id(&p1.id).await;

    assert_eq!(found1, Some(p1.clone()));
    assert_eq!(by_g, vec![p1]);
    assert_eq!(found2, Some(p1_sub.clone()));
    assert!(by_g2.is_empty());
    assert_eq!(by_c, vec![p1_sub]);
    assert!(gone.is_none());
}

/// Not in the Scala spec: `find_by_owner` is newest first with ties broken by id (ascending, byte order) in both
/// adapters, so listings are deterministic.
async fn owner_listing_breaks_updated_at_ties_by_id(repos: Repositories) {
    let project = |id: &str, updated: i64| DesignProject {
        id: DesignId::unchecked(id),
        name: id.into(),
        owner: customer(),
        document: sticker(),
        revision: 1,
        status: DesignStatus::Draft {},
        created_at: t0(),
        updated_at: t0() + Duration::seconds(updated),
    };
    for p in [
        project("d-b", 10),
        project("d-Z", 10),
        project("d-a", 10),
        project("d-old", 0),
        project("d-new", 20),
    ] {
        repos.projects.save(&p).await;
    }
    let ids: Vec<String> = repos
        .projects
        .find_by_owner(&customer())
        .await
        .iter()
        .map(|p| p.id.value().to_string())
        .collect();
    assert_eq!(ids, vec!["d-new", "d-Z", "d-a", "d-b", "d-old"]);
}

async fn assets_per_owner(repos: Repositories) {
    let sha = Sha256::digest(b"photo-bytes");
    let rec = DesignAssetRecord {
        id: DesignAssetRecord::id_for_sha256(&sha),
        sha256: sha.clone(),
        storage_key: DesignAssetArea::asset_key(&sha).unwrap(),
        file_name: NonEmptyString::unchecked("logo.png"),
        format: FileFormat::Png,
        pixel_width: 1000,
        pixel_height: 1000,
        size: ByteSize::from_bytes(2048),
        created_at: t0(),
    };
    repos.assets.save(&rec, &guest()).await;
    let g_found = repos.assets.find_owned_by_id(&guest(), &rec.id).await;
    let c_hidden = repos.assets.find_owned_by_id(&customer(), &rec.id).await;
    let by_sha_g = repos
        .assets
        .find_owned_by_sha256s(&guest(), std::slice::from_ref(&sha))
        .await;
    let moved = repos.assets.transfer_owner(&guest(), &customer()).await;
    let g_after = repos.assets.find_owned_by_id(&guest(), &rec.id).await;
    let c_after = repos.assets.find_owned_by_id(&customer(), &rec.id).await;
    let by_ids = repos
        .assets
        .find_by_ids(&BTreeSet::from([rec.id.clone()]))
        .await;

    assert_eq!(g_found, Some(rec.clone()));
    assert!(c_hidden.is_none());
    assert_eq!(by_sha_g, vec![rec.clone()]);
    assert_eq!(moved, 1);
    assert!(g_after.is_none());
    assert_eq!(c_after, Some(rec.clone()));
    assert_eq!(by_ids, BTreeMap::from([(rec.id.clone(), rec)]));
}

async fn snapshots_and_outputs(repos: Repositories) {
    let order_id = OrderId::unchecked("ord-99");
    let snap = DesignSnapshot {
        id: DesignSnapshotId::unchecked("snap-99"),
        design_id: DesignId::unchecked("d-99"),
        source_revision: 4,
        name: "Die-cut sticker".into(),
        document: sticker(),
        order_id: order_id.clone(),
        line_index: 0,
        component_key: ComponentKey::main(),
        artwork_id: ArtworkId::unchecked("art-99"),
        created_at: t0(),
    };
    let split = ProductionProfiles::summa_go_sign_split();
    let out = ProductionOutput {
        id: ProductionOutputId::unchecked("out-99"),
        snapshot_id: snap.id.clone(),
        order_id: order_id.clone(),
        line_index: 0,
        component_key: ComponentKey::main(),
        artwork_id: snap.artwork_id.clone(),
        profile_id: split.id.clone(),
        profile_name: split.name.clone(),
        rip_provider: RipProvider::GoSign,
        packaging: OutputPackaging::SeparatePrintAndCut,
        status: ProductionOutputStatus::Ready {},
        files: vec![
            ProductionFile {
                role: ProductionFileRole::Cut,
                file_name: NonEmptyString::unchecked("sticker-cut.pdf"),
                blob_key: BlobKey::unchecked("production/ord-99/out-99/cut.pdf"),
                format: FileFormat::Pdf,
                size: ByteSize::from_bytes(512),
                sha256: Sha256::digest(b"cut"),
            },
            ProductionFile {
                role: ProductionFileRole::Print,
                file_name: NonEmptyString::unchecked("sticker-print.pdf"),
                blob_key: BlobKey::unchecked("production/ord-99/out-99/print.pdf"),
                format: FileFormat::Pdf,
                size: ByteSize::from_bytes(1024),
                sha256: Sha256::digest(b"print"),
            },
        ],
        requested_by: Some(EmployeeId::unchecked("emp-1")),
        created_at: t0(),
        completed_at: Some(t0() + Duration::seconds(2)),
        include_white_underprint: true,
    };
    let queued_out = ProductionOutput {
        id: ProductionOutputId::unchecked("out-queued"),
        status: ProductionOutputStatus::Queued {},
        files: Vec::new(),
        requested_by: None,
        completed_at: None,
        ..out.clone()
    };

    repos.snapshots.insert(&snap).await;
    let got_snap = repos.snapshots.find_by_id(&snap.id).await;
    let by_ord_s = repos.snapshots.find_by_order(&order_id).await;
    repos.outputs.save(&out).await;
    let got_out = repos.outputs.find_by_id(&out.id).await;
    let by_ord_o = repos.outputs.find_by_order(&order_id).await;
    repos.outputs.save(&queued_out).await;
    let claim1 = repos.outputs.claim_queued(10).await;
    let claim2 = repos.outputs.claim_queued(10).await;
    let requeued = repos
        .outputs
        .requeue_stale_generating(time::now() + Duration::seconds(60))
        .await;
    let claim3 = repos.outputs.claim_queued(10).await;

    assert_eq!(got_snap, Some(snap.clone()));
    assert_eq!(by_ord_s, vec![snap]);
    assert_eq!(got_out, Some(out.clone()));
    assert_eq!(by_ord_o, vec![out]);
    assert_eq!(
        claim1.iter().map(|o| o.id.clone()).collect::<Vec<_>>(),
        vec![queued_out.id.clone()]
    );
    assert_eq!(claim1[0].status, ProductionOutputStatus::Generating {});
    assert!(claim1[0].include_white_underprint);
    assert!(claim2.is_empty());
    assert_eq!(requeued, 1);
    assert_eq!(
        claim3.iter().map(|o| o.id.clone()).collect::<Vec<_>>(),
        vec![queued_out.id]
    );
}

#[tokio::test]
async fn in_memory_projects_round_trip_across_statuses_and_owner_queries() {
    projects_round_trip(crate::memory::repositories()).await;
}

#[tokio::test]
async fn in_memory_assets_enforce_per_owner_visibility_and_transfer() {
    assets_per_owner(crate::memory::repositories()).await;
}

#[tokio::test]
async fn in_memory_snapshots_and_production_outputs_round_trip() {
    snapshots_and_outputs(crate::memory::repositories()).await;
}

#[tokio::test]
async fn postgres_projects_round_trip_across_statuses_and_owner_queries() {
    projects_round_trip(postgres().await).await;
}

#[tokio::test]
async fn postgres_assets_enforce_per_owner_visibility_and_transfer() {
    assets_per_owner(postgres().await).await;
}

#[tokio::test]
async fn postgres_snapshots_and_production_outputs_round_trip() {
    snapshots_and_outputs(postgres().await).await;
}

#[tokio::test]
async fn in_memory_owner_listing_breaks_updated_at_ties_by_id() {
    owner_listing_breaks_updated_at_ties_by_id(crate::memory::repositories()).await;
}

#[tokio::test]
async fn postgres_owner_listing_breaks_updated_at_ties_by_id() {
    owner_listing_breaks_updated_at_ties_by_id(postgres().await).await;
}
