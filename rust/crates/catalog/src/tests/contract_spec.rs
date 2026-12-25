//! Port of `modules/catalog/02-o-db/src/test/scala/mpbuilder/catalog/db/CatalogRepositoryContractSpec.scala`:
//! the same scenarios against the in-memory, the PostgreSQL and the cached PostgreSQL repository.

use std::sync::Arc;

use indexmap::IndexMap;
use mp_platform_db::Database;
use mp_platform_db::testing::fresh_database;
use mp_shared::Version;
use pretty_assertions::assert_eq;

use super::{sample_catalog, sample_ruleset};
use crate::core::{CatalogRepository, repository};
use crate::db::{self, PostgresCatalogRepository};
use crate::memory;

async fn in_memory() -> Arc<dyn CatalogRepository> {
    memory::repository(sample_catalog(), sample_ruleset())
}

async fn seeded_db() -> Database {
    let db = fresh_database([db::migrations()]).await;
    db::seed_if_empty(&db, &sample_catalog(), &sample_ruleset()).await;
    db
}

async fn postgres() -> Arc<dyn CatalogRepository> {
    Arc::new(PostgresCatalogRepository::new(seeded_db().await))
}

/// The decorator `db::service` uses: its own saves must be visible on the next load.
async fn cached_postgres() -> Arc<dyn CatalogRepository> {
    repository::cached(postgres().await)
}

async fn seeded_catalog_and_ruleset_load_back_losslessly(repo: Arc<dyn CatalogRepository>) {
    assert_eq!(*repo.load_catalog().await, sample_catalog());
    assert_eq!(*repo.load_ruleset().await, sample_ruleset());
}

async fn saving_a_new_catalog_version_replaces_the_active_document(
    repo: Arc<dyn CatalogRepository>,
) {
    let mut next = (*repo.load_catalog().await).clone();
    next.version = Version::unchecked("contract-2");
    next.showcases = IndexMap::new();
    repo.save_catalog(next.clone()).await;
    let back = repo.load_catalog().await;
    let mut rs = (*repo.load_ruleset().await).clone();
    rs.rules.truncate(1);
    repo.save_ruleset(rs).await;
    let rs2 = repo.load_ruleset().await;
    assert_eq!(*back, next);
    assert_eq!(rs2.rules.len(), 1);
}

#[tokio::test]
async fn in_memory_seeded_catalog_and_ruleset_load_back_losslessly() {
    seeded_catalog_and_ruleset_load_back_losslessly(in_memory().await).await;
}

#[tokio::test]
async fn in_memory_saving_a_new_catalog_version_replaces_the_active_document() {
    saving_a_new_catalog_version_replaces_the_active_document(in_memory().await).await;
}

#[tokio::test]
async fn postgres_seeded_catalog_and_ruleset_load_back_losslessly() {
    seeded_catalog_and_ruleset_load_back_losslessly(postgres().await).await;
}

#[tokio::test]
async fn postgres_saving_a_new_catalog_version_replaces_the_active_document() {
    saving_a_new_catalog_version_replaces_the_active_document(postgres().await).await;
}

#[tokio::test]
async fn postgres_cached_seeded_catalog_and_ruleset_load_back_losslessly() {
    seeded_catalog_and_ruleset_load_back_losslessly(cached_postgres().await).await;
}

#[tokio::test]
async fn postgres_cached_saving_a_new_catalog_version_replaces_the_active_document() {
    saving_a_new_catalog_version_replaces_the_active_document(cached_postgres().await).await;
}

#[tokio::test]
async fn cached_catalog_is_loaded_once_and_re_read_only_after_a_save() {
    let db = seeded_db().await;
    let repo = repository::cached(Arc::new(PostgresCatalogRepository::new(db.clone())));
    repo.load_catalog().await;
    let before = db.block_count();
    for _ in 0..5 {
        repo.load_catalog().await;
    }
    let hits = db.block_count() - before;
    let mut next = sample_catalog();
    next.version = Version::unchecked("cached-2");
    repo.save_catalog(next.clone()).await;
    let back = repo.load_catalog().await;
    assert_eq!(hits, 0);
    assert_eq!(*back, next);
}

#[tokio::test]
async fn postgres_keeps_an_append_only_version_history() {
    let db = fresh_database([db::migrations()]).await;
    let repo = PostgresCatalogRepository::new(db.clone());
    let first = db::seed_if_empty(&db, &sample_catalog(), &sample_ruleset()).await;
    let again = db::seed_if_empty(&db, &sample_catalog(), &sample_ruleset()).await;
    let mut next = sample_catalog();
    next.version = Version::unchecked("v-next");
    repo.save_catalog(next).await;
    let hist: Vec<String> = db
        .run(async |c| {
            sqlx::query_scalar(
                "SELECT version FROM catalog.document_history WHERE name = 'catalog' ORDER BY id",
            )
            .fetch_all(c)
            .await
        })
        .await;
    assert!(first);
    assert!(!again);
    assert_eq!(
        hist,
        vec![
            sample_catalog().version.value().to_string(),
            "v-next".to_string()
        ]
    );
}

/// `db::service` end to end: admin writes go through the cache and land in PostgreSQL.
#[tokio::test]
async fn db_service_reads_its_own_writes() {
    let db = seeded_db().await;
    let svc = db::service(db.clone());
    let before = svc.get_catalog().await;
    let rs = svc
        .delete_rule(&sample_ruleset().rules[0].id)
        .await
        .unwrap();
    assert_eq!(svc.get_ruleset().await.rules.len(), rs.rules.len());
    let next = svc
        .delete_showcase_listing(&before.showcases.keys().next().unwrap().clone())
        .await
        .unwrap();
    assert_eq!(*svc.get_catalog().await, next);
    // A fresh service (no cache) sees the same documents.
    let fresh = db::service(db);
    assert_eq!(*fresh.get_catalog().await, next);
    assert_eq!(*fresh.get_ruleset().await, rs);
}
