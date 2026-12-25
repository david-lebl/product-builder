//! Local development seeding & runtimes (Scala `apps/server/dev`: `DemoSeeder`, `*DevSeeder`, `DevRuntime`).

use mp_demo_data::{
    sample_artworks, sample_customers, sample_delivery_catalog, sample_identity, sample_seed_orders,
};
use mp_identity::IdentityService;
use mp_platform_db::Database;
use mp_shared::{BlobError, BlobStorage};

use crate::memory::{SampleShowcaseRuntime, ShowcaseOptions};
use crate::postgres::{PostgresParams, PostgresRuntime};
use crate::runtime::AppRuntime;

/// Scala `CustomerDevSeeder`.
pub struct CustomerDevSeeder;

impl CustomerDevSeeder {
    /// Seeds the sample customer directory when no customer exists yet. Returns `true` when seeded.
    pub async fn seed_if_empty(db: &Database) -> bool {
        mp_customers::db::seed_if_empty(db, &sample_customers::all()).await
    }
}

/// Scala `OrderingDevSeeder`.
pub struct OrderingDevSeeder;

impl OrderingDevSeeder {
    /// Seeds delivery/bank settings and the 4 demo orders on an empty database.
    pub async fn seed_if_empty(db: &Database) -> bool {
        let couriers: Vec<_> = sample_delivery_catalog::courier_options_by_currency()
            .into_values()
            .flatten()
            .collect();
        mp_ordering::db::seed_if_empty(
            db,
            &sample_delivery_catalog::pickup_locations(),
            &couriers,
            &sample_delivery_catalog::bank_accounts(),
            &sample_seed_orders::initial_orders(),
        )
        .await
    }
}

/// Scala `ArtworkDevSeeder`.
pub struct ArtworkDevSeeder;

impl ArtworkDevSeeder {
    /// Seeds the demo artwork submissions attached to the seeded demo orders (when none exist yet) and (re)writes
    /// their files into `blobs`, so a wiped blob directory heals on the next start.
    pub async fn seed_if_empty(db: &Database, blobs: &dyn BlobStorage) -> Result<bool, BlobError> {
        let seeded = mp_artwork::db::seed_if_empty(db, &sample_artworks::submissions()).await;
        sample_artworks::seed_files(blobs).await?;
        Ok(seeded)
    }
}

/// Scala `DemoSeeder`: fills an EMPTY database with catalog & pricing PLUS demo customers, orders, delivery
/// settings, artwork submissions and demo staff / customer logins (idempotent).
pub struct DemoSeeder;

impl DemoSeeder {
    /// Seeds an empty database; the demo artworks' files go into `blobs`.
    pub async fn seed_if_empty(
        db: &Database,
        identity: &dyn IdentityService,
        blobs: &dyn BlobStorage,
    ) -> Result<(), BlobError> {
        let (catalog, pricing) =
            crate::PostgresRuntime::seed_catalog_and_pricing_if_empty(db).await;
        let customers = CustomerDevSeeder::seed_if_empty(db).await;
        let ordering = OrderingDevSeeder::seed_if_empty(db).await;
        let artwork = ArtworkDevSeeder::seed_if_empty(db, blobs).await?;
        let logins = sample_identity::register_demo_credentials(identity).await;
        tracing::info!(
            "Dev DB seeder: catalog={catalog} pricing={pricing} customers={customers} ordering={ordering} \
             artwork={artwork} newCredentials={logins}"
        );
        Ok(())
    }
}

/// Scala `DevRuntime`: the local development runtimes behind HTTP (config loading stays in the server).
pub struct DevRuntime;

impl DevRuntime {
    /// Zero-DB in-memory sample showcase runtime (Scala `DevRuntime.memory`).
    pub async fn memory(options: ShowcaseOptions) -> AppRuntime {
        SampleShowcaseRuntime::make(options).await.to_app_runtime()
    }

    /// Local PostgreSQL runtime, seeded with the full demo data set (`seed_demo_data`) or only catalog & pricing
    /// (Scala `DevRuntime.postgres`).
    pub async fn postgres(
        db_config: &mp_platform_db::DbConfig,
        params: PostgresParams,
        seed_demo_data: bool,
    ) -> Result<AppRuntime, String> {
        let svc = PostgresRuntime::init(db_config, params)
            .await
            .map_err(|e| e.message())?;
        if seed_demo_data {
            DemoSeeder::seed_if_empty(&svc.db, &*svc.identity, &*svc.blobs)
                .await
                .map_err(|e| e.to_string())?;
        } else {
            PostgresRuntime::seed_catalog_and_pricing_if_empty(&svc.db).await;
        }
        Ok(svc.to_app_runtime())
    }
}
