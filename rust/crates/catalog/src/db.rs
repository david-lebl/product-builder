//! PostgreSQL catalog adapter (Scala `02-o-db` `PostgresCatalogRepository` / `CatalogDb`): the catalog and the
//! ruleset are JSONB documents in `catalog.documents` (one row each) with an append-only
//! `catalog.document_history` of every saved version.

use std::sync::Arc;

use async_trait::async_trait;
use mp_platform_db::{Database, MigrationSet};
use serde::Serialize;
use serde::de::DeserializeOwned;
use sqlx::types::Json;

use crate::core::{CatalogRepository, CatalogServiceLive, repository};
use crate::{CatalogService, CompatibilityRuleset, ProductCatalog};

/// The `catalog` schema migrations (`migrations/V1__catalog.sql`, verbatim from Scala).
pub fn migrations() -> MigrationSet {
    mp_platform_db::migration_set!("catalog", ["V1__catalog.sql"])
}

pub(crate) struct PostgresCatalogRepository {
    db: Database,
}

impl PostgresCatalogRepository {
    pub(crate) fn new(db: Database) -> PostgresCatalogRepository {
        PostgresCatalogRepository { db }
    }

    async fn load<A: DeserializeOwned + Send + Unpin + 'static>(&self, name: &str) -> A {
        let doc: Option<Json<A>> = self
            .db
            .run(async |c| {
                sqlx::query_scalar("SELECT doc FROM catalog.documents WHERE name = $1")
                    .bind(name)
                    .fetch_optional(c)
                    .await
            })
            .await;
        match doc {
            Some(Json(a)) => a,
            None => {
                panic!("catalog.documents['{name}'] is missing — run the DB seeder (--seed) first")
            }
        }
    }

    async fn store<A: Serialize + Sync>(&self, name: &str, version: &str, value: &A) {
        self.db
            .tx(async |c| {
                sqlx::query(
                    "INSERT INTO catalog.documents (name, version, doc) VALUES ($1, $2, $3)
                     ON CONFLICT (name) DO UPDATE SET version = EXCLUDED.version, doc = EXCLUDED.doc, updated_at = now()",
                )
                .bind(name)
                .bind(version)
                .bind(Json(value))
                .execute(&mut *c)
                .await?;
                sqlx::query(
                    "INSERT INTO catalog.document_history (name, version, doc) VALUES ($1, $2, $3)",
                )
                .bind(name)
                .bind(version)
                .bind(Json(value))
                .execute(&mut *c)
                .await?;
                Ok(())
            })
            .await
    }

    pub(crate) async fn is_empty(&self) -> bool {
        let n: i64 = self
            .db
            .run(async |c| {
                sqlx::query_scalar("SELECT count(*) FROM catalog.documents")
                    .fetch_one(c)
                    .await
            })
            .await;
        n == 0
    }
}

#[async_trait]
impl CatalogRepository for PostgresCatalogRepository {
    async fn load_catalog(&self) -> Arc<ProductCatalog> {
        Arc::new(self.load("catalog").await)
    }
    async fn load_ruleset(&self) -> Arc<CompatibilityRuleset> {
        Arc::new(self.load("ruleset").await)
    }
    async fn save_catalog(&self, catalog: ProductCatalog) {
        self.store("catalog", catalog.version.value(), &catalog)
            .await
    }
    async fn save_ruleset(&self, ruleset: CompatibilityRuleset) {
        self.store("ruleset", ruleset.version.value(), &ruleset)
            .await
    }
}

/// Scala `CatalogDb.service(db)`: a `CatalogService` backed by PostgreSQL. The catalog & ruleset documents are
/// cached in memory and invalidated by the service's own writes (one application instance per database).
/// Loading a document that was never seeded panics (see [`seed_if_empty`]).
pub fn service(db: Database) -> Arc<dyn CatalogService> {
    CatalogServiceLive::make(repository::cached(Arc::new(
        PostgresCatalogRepository::new(db),
    )))
}

/// Scala `CatalogDb.seedIfEmpty`: stores the catalog & ruleset documents when `catalog.documents` is empty.
/// Returns `true` when it seeded.
pub async fn seed_if_empty(
    db: &Database,
    catalog: &ProductCatalog,
    ruleset: &CompatibilityRuleset,
) -> bool {
    let repo = PostgresCatalogRepository::new(db.clone());
    if repo.is_empty().await {
        repo.store("catalog", catalog.version.value(), catalog)
            .await;
        repo.store("ruleset", ruleset.version.value(), ruleset)
            .await;
        true
    } else {
        false
    }
}
