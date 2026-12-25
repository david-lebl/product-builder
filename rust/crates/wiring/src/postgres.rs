//! The PostgreSQL runtime (Scala `apps/server/prod` `PostgresAdapters` + `PostgresRuntime`).

use std::ops::Deref;
use std::sync::Arc;

use async_trait::async_trait;
use futures::FutureExt;
use mp_artwork::{ArtworkService, ArtworkStoragePolicy};
use mp_catalog::CatalogService;
use mp_customers::{CompanyRegistry, CustomerService};
use mp_design::{DesignServices, PdfRenderer};
use mp_identity::{IdentityService, OtpDeliveryPort};
use mp_manufacturing::ManufacturingService;
use mp_notifications::{NotificationRenderer, NotificationSender, NotificationService};
use mp_notifications_events::DispatchMode;
use mp_ordering::OrderingServices;
use mp_platform_db::{Database, DbConfig, DbError, MigrationSet, PostgresIdSequence};
use mp_pricing::{CapacitySupplier, PricingService};
use mp_shared::{BlobStorage, EventBus, IdSequence};

use crate::acl::CustomerServiceLookupAdapter;
use crate::adapters::ContextAdapters;
use crate::assembly::{AppAssembly, AppServices, AssemblyParams};
use crate::runtime::Readiness;
use crate::runtime::{AppRuntime, Housekeeping};

/// The PostgreSQL adapter family over one [`Database`]. Manufacturing stays in-memory (bootstrap speed policies
/// only) until it gets its own persistence.
pub struct PostgresAdapters {
    db: Database,
}

impl PostgresAdapters {
    pub fn new(db: Database) -> PostgresAdapters {
        PostgresAdapters { db }
    }
}

#[async_trait]
impl ContextAdapters for PostgresAdapters {
    async fn ids(&self) -> Arc<dyn IdSequence> {
        Arc::new(PostgresIdSequence::new(self.db.clone()))
    }

    async fn catalog(&self) -> Arc<dyn CatalogService> {
        mp_catalog::db::service(self.db.clone())
    }

    async fn pricing(&self, bus: EventBus, capacity: CapacitySupplier) -> Arc<dyn PricingService> {
        mp_pricing::db::service(self.db.clone(), bus, capacity)
    }

    async fn customers(&self, bus: EventBus) -> Arc<dyn CustomerService> {
        mp_customers::db::service(self.db.clone(), bus)
    }

    /// Scala `IdentityWiring.postgres`: secure random tokens, customer lookups through `customers`.
    async fn identity(
        &self,
        customers: Arc<dyn CustomerService>,
        bus: EventBus,
        otp_delivery: Arc<dyn OtpDeliveryPort>,
    ) -> Arc<dyn IdentityService> {
        mp_identity::db::service(
            self.db.clone(),
            Arc::new(CustomerServiceLookupAdapter::new(customers)),
            otp_delivery,
            bus,
        )
    }

    /// Bytes travel through the API (no store-issued presigned uploads yet).
    async fn artwork(
        &self,
        bus: EventBus,
        blobs: Arc<dyn BlobStorage>,
        policy: ArtworkStoragePolicy,
    ) -> Arc<dyn ArtworkService> {
        mp_artwork::db::service(self.db.clone(), bus, blobs, policy, None)
    }

    async fn ordering(&self, bus: EventBus) -> OrderingServices {
        mp_ordering::db::services(self.db.clone(), bus)
    }

    async fn manufacturing(&self, bus: EventBus) -> Arc<dyn ManufacturingService> {
        mp_manufacturing::memory::service(bus, Vec::new(), Vec::new(), mp_seed::speed_policies())
    }

    async fn design(
        &self,
        bus: EventBus,
        blobs: Arc<dyn BlobStorage>,
        renderer: Arc<dyn PdfRenderer>,
    ) -> DesignServices {
        mp_design::db::services(self.db.clone(), blobs, Some(bus), renderer)
    }

    async fn notifications(
        &self,
        renderer: Arc<dyn NotificationRenderer>,
        sender: Arc<dyn NotificationSender>,
    ) -> Arc<dyn NotificationService> {
        mp_notifications::db::service(self.db.clone(), renderer, sender)
    }
}

/// The assembled platform over PostgreSQL, plus the database it runs on. Derefs to [`AppServices`].
#[derive(Clone)]
pub struct PostgresServices {
    pub db: Database,
    pub app: AppServices,
}

impl Deref for PostgresServices {
    type Target = AppServices;

    fn deref(&self) -> &AppServices {
        &self.app
    }
}

impl PostgresServices {
    /// `/readyz`: `SELECT 1`, failing with `database unavailable: …`.
    pub fn readiness(&self) -> Readiness {
        let db = self.db.clone();
        Arc::new(move || {
            let db = db.clone();
            async move {
                db.attempt(async |c| {
                    mp_platform_db::sqlx::query("SELECT 1")
                        .execute(&mut *c)
                        .await
                        .map(|_| ())
                })
                .await
                .map_err(|e| format!("database unavailable: {}", e.message()))
            }
            .boxed()
        })
    }

    /// What the HTTP server needs: standard housekeeping, storage label `postgres`, `SELECT 1` readiness.
    pub fn to_app_runtime(&self) -> AppRuntime {
        AppRuntime {
            storefront: self.app.storefront.clone(),
            backoffice: self.app.backoffice.clone(),
            notifications: self.app.notifications.clone(),
            production: self.app.production.clone(),
            blobs: self.app.blobs.clone(),
            housekeeping: Housekeeping::standard(
                self.app.identity.clone(),
                self.app.artwork.clone(),
            ),
            storage_label: "postgres".to_string(),
            readiness: self.readiness(),
        }
    }
}

/// What [`PostgresRuntime::services`] needs besides the database (Scala parameters of `services` / `init`).
#[derive(Clone)]
pub struct PostgresParams {
    pub blobs: Arc<dyn BlobStorage>,
    pub storage_policy: ArtworkStoragePolicy,
    pub company_registry: Arc<dyn CompanyRegistry>,
    /// Scala default: `EmailNotificationRenderer(BrandingSettings())`.
    pub notification_renderer: Arc<dyn NotificationRenderer>,
    /// Scala default: `NotificationSender.logging`.
    pub notification_sender: Arc<dyn NotificationSender>,
    /// The production PDF pipeline is out of scope: pass `StubPdfRenderer::shared()`.
    pub pdf_renderer: Arc<dyn PdfRenderer>,
}

impl PostgresParams {
    /// The Scala defaults for everything but the blob store and company registry: EN/CS e-mail renderer, logging
    /// sender, default storage policy, stub PDF renderer.
    pub fn new(
        blobs: Arc<dyn BlobStorage>,
        company_registry: Arc<dyn CompanyRegistry>,
    ) -> PostgresParams {
        PostgresParams {
            blobs,
            storage_policy: ArtworkStoragePolicy::default(),
            company_registry,
            notification_renderer: Arc::new(
                mp_notifications::templates::EmailNotificationRenderer::default(),
            ),
            notification_sender: mp_notifications::logging_sender(),
            pdf_renderer: mp_design::StubPdfRenderer::shared(),
        }
    }
}

/// PostgreSQL runtime ([`AppAssembly`] over [`PostgresAdapters`]) and the catalog/pricing bootstrap seeder (shared
/// by prod and dev-postgres).
pub struct PostgresRuntime;

impl PostgresRuntime {
    /// Every context's migration set (manufacturing stays in-memory).
    pub fn migration_sets() -> Vec<MigrationSet> {
        vec![
            mp_identity::db::migrations(),
            mp_customers::db::migrations(),
            mp_catalog::db::migrations(),
            mp_pricing::db::migrations(),
            mp_ordering::db::migrations(),
            mp_artwork::db::migrations(),
            mp_design::db::migrations(),
            mp_notifications::db::migrations(),
        ]
    }

    /// [`AppAssembly`] over the [`PostgresAdapters`]: customer notifications are only enqueued by the event
    /// handlers; the dispatcher of [`BackgroundTasks`](crate::BackgroundTasks) sends (and retries) them.
    pub async fn services(db: Database, params: PostgresParams) -> PostgresServices {
        let app = AppAssembly::assemble(
            &PostgresAdapters::new(db.clone()),
            AssemblyParams {
                blobs: params.blobs,
                storage_policy: params.storage_policy,
                pdf_renderer: params.pdf_renderer,
                company_registry: params.company_registry,
                notification_renderer: params.notification_renderer,
                notification_sender: params.notification_sender,
                notification_dispatch: DispatchMode::Background,
                busy_periods: Vec::new(),
            },
        )
        .await;
        PostgresServices { db, app }
    }

    /// Production bootstrap seeder: populates ONLY the product catalog and pricing when empty (idempotent). Never
    /// seeds demo users, staff accounts, customers, orders, or artwork. Returns `(catalog seeded, pricing seeded)`.
    pub async fn seed_catalog_and_pricing_if_empty(db: &Database) -> (bool, bool) {
        let catalog =
            mp_catalog::db::seed_if_empty(db, &mp_seed::catalog(), &mp_seed::ruleset()).await;
        let pricing = mp_pricing::db::seed_if_empty(
            db,
            &mp_seed::default_pricelists(true),
            &mp_seed::agreements(),
            &mp_seed::promo_codes(),
            &mp_seed::cost_sheets(),
        )
        .await;
        tracing::info!("Catalog/pricing bootstrap seeder: catalog={catalog} pricing={pricing}");
        (catalog, pricing)
    }

    /// Opens the Postgres pool, runs every migration and wires all services (seeding is up to the caller).
    pub async fn init(
        db_config: &DbConfig,
        params: PostgresParams,
    ) -> Result<PostgresServices, DbError> {
        let db = Database::connect(db_config, &Self::migration_sets()).await?;
        Ok(Self::services(db, params).await)
    }
}
