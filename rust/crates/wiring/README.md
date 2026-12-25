# mp-wiring

Rust port of the composition layer: `apps/runtime/wiring` (the ONE service graph), the in-memory runtime of
`apps/runtime/showcase` (`MemoryAdapters`, `SampleShowcaseRuntime`), the PostgreSQL runtime of `apps/server/prod`
(`PostgresAdapters`, `PostgresRuntime`, `IdentityWiring.postgres`), the dev seeding of `apps/server/dev`
(`DemoSeeder`, `*DevSeeder`, `DevRuntime`) and the runtime value + background loops of `apps/server/core`
(`AppRuntime`, `Housekeeping`, the fibers of `AppServer.run`). A library: config loading, the HTTP server and
`main`s belong to `mp-server`. The only crate (besides `mp-server`) that sees every context, both BFFs, `mp-seed`
and `mp-demo-data`.

## Public API

### Assembly

```rust
pub trait ContextAdapters: Send + Sync {          // #[async_trait]; one adapter family
    async fn ids(&self) -> Arc<dyn IdSequence>;
    async fn catalog(&self) -> Arc<dyn CatalogService>;
    async fn pricing(&self, bus: EventBus, capacity: CapacitySupplier) -> Arc<dyn PricingService>;
    async fn customers(&self, bus: EventBus) -> Arc<dyn CustomerService>;
    async fn identity(&self, customers: Arc<dyn CustomerService>, bus: EventBus,
                      otp_delivery: Arc<dyn OtpDeliveryPort>) -> Arc<dyn IdentityService>;
    async fn artwork(&self, bus: EventBus, blobs: Arc<dyn BlobStorage>, policy: ArtworkStoragePolicy) -> Arc<dyn ArtworkService>;
    async fn ordering(&self, bus: EventBus) -> OrderingServices;
    async fn manufacturing(&self, bus: EventBus) -> Arc<dyn ManufacturingService>;
    async fn design(&self, bus: EventBus, blobs: Arc<dyn BlobStorage>, renderer: Arc<dyn PdfRenderer>) -> DesignServices;
    async fn notifications(&self, renderer: Arc<dyn NotificationRenderer>, sender: Arc<dyn NotificationSender>) -> Arc<dyn NotificationService>;
}

pub struct AssemblyParams {                       // the Scala `assemble` parameters
    pub blobs: Arc<dyn BlobStorage>, pub storage_policy: ArtworkStoragePolicy,
    pub pdf_renderer: Arc<dyn PdfRenderer>, pub company_registry: Arc<dyn CompanyRegistry>,
    pub notification_renderer: Arc<dyn NotificationRenderer>, pub notification_sender: Arc<dyn NotificationSender>,
    pub notification_dispatch: DispatchMode,      // Inline (memory) / Background (Postgres); re-exported
    pub busy_periods: Vec<BusyPeriodMultiplier>,
}
AppAssembly::assemble(adapters: &dyn ContextAdapters, params: AssemblyParams).await -> AppServices

#[derive(Clone)] pub struct AppServices {         // every service + both facades over ONE EventBus
    event_bus, catalog, pricing, customers, identity, artwork, carts, checkout_options, orders, manufacturing,
    designs, production, notifications, blobs, id_sequence,
    storefront: Arc<dyn StorefrontFacade>, backoffice: Arc<dyn BackofficeFacade>,
}
```

Order of construction = Scala: bus, ids, manufacturing, catalog, pricing (capacity = `ManufacturingCapacityBridge`
over the live manufacturing load + busy periods), customers, identity (OTP via `NotificationOtpDelivery`), artwork,
design, ordering, notifications, `CustomerNotificationHandler::register` (panics if registered twice — Scala
`orDie`), `StorefrontFacadeLive::make(…, CurrencyConversionService::default())`, `BackofficeFacadeLive::make(…)`.

### ACL adapters

- `CustomerServiceLookupAdapter::new(Arc<dyn CustomerService>)` — identity's `CustomerAccountLookupPort`
  (company legal name or "first last"; inactive reason `Customer account is <Status>`).
- `NotificationOtpDelivery::new(renderer, sender)` — identity's `OtpDeliveryPort`, bypassing the outbox
  (id `otp/<challenge>/email`, TTL in whole minutes, at least 1; failures logged).
- `ManufacturingCapacityBridge::{to_dynamic_pricing_context(&snapshot, busy, cap), supplier(manufacturing, busy),
  DEFAULT_EXPRESS_MULTIPLIER_CAP (= 2)}`.

### In-memory runtime

```rust
MemoryAdapters::new(otp_inbox: InMemoryOtpInbox, use_sheet_czk: bool, seed_sample_orders: bool)
pub struct ShowcaseOptions {                      // Default = Scala defaults
    use_sheet_czk: true, busy_periods: [], seed_sample_orders: true,
    blob_storage: None /* fresh InMemoryBlobStorage */, storage_policy: default,
    company_registry: None /* sample_company_registry::registry() */,
    notification_renderer: EmailNotificationRenderer(BrandingSettings::default()), notification_sender: logging_sender(),
    pdf_renderer: PdfRendererFactory /* |blobs| StubPdfRenderer::shared() */,
}
SampleShowcaseRuntime::make(ShowcaseOptions).await -> ShowcaseRuntime   // also make_default()
pub struct ShowcaseRuntime { pub app: AppServices, pub otp_inbox: InMemoryOtpInbox }  // Deref<Target = AppServices>
ShowcaseRuntime::to_app_runtime(&self) -> AppRuntime                    // storage "memory", always ready
```

Seeds catalog/rules/pricing (`mp-seed`, `use_sheet_czk`), demo customers, demo logins (`register_demo_credentials`),
shop floor + speed policies, delivery settings, and with `seed_sample_orders` the 4 demo orders + artworks (files
put into the blob store; a failing store panics). Notifications dispatch inline.

### PostgreSQL runtime

```rust
PostgresAdapters::new(db: Database)                // manufacturing stays in-memory (speed policies only)
PostgresParams::new(blobs, company_registry)       // + storage_policy, notification_renderer/_sender, pdf_renderer (stub)
PostgresRuntime::migration_sets() -> Vec<MigrationSet>      // identity, customers, catalog, pricing, ordering, artwork, design, notifications
PostgresRuntime::services(db, PostgresParams).await -> PostgresServices   // Background dispatch
PostgresRuntime::init(&DbConfig, PostgresParams).await -> Result<PostgresServices, DbError>  // connect + migrate + services
PostgresRuntime::seed_catalog_and_pricing_if_empty(&db).await -> (bool, bool)   // production bootstrap only
pub struct PostgresServices { pub db: Database, pub app: AppServices }   // Deref<Target = AppServices>
PostgresServices::{readiness() -> Readiness /* SELECT 1, "database unavailable: …" */, to_app_runtime() /* "postgres" */}
```

Identity on Postgres uses secure random tokens (`mp_identity::db::service`); artwork has no direct uploads.

### Dev seeding & runtimes (`apps/server/dev`)

- `CustomerDevSeeder::seed_if_empty(&db) -> bool`, `OrderingDevSeeder::seed_if_empty(&db) -> bool` (pickups,
  couriers flattened, bank accounts, 4 orders), `ArtworkDevSeeder::seed_if_empty(&db, &dyn BlobStorage) ->
  Result<bool, BlobError>` (rows once, files always — a wiped blob dir heals).
- `DemoSeeder::seed_if_empty(&db, &dyn IdentityService, &dyn BlobStorage) -> Result<(), BlobError>` — catalog &
  pricing + all of the above + demo logins; idempotent.
- `DevRuntime::memory(ShowcaseOptions) -> AppRuntime`, `DevRuntime::postgres(&DbConfig, PostgresParams,
  seed_demo_data: bool) -> Result<AppRuntime, String>`.

### Server runtime & background loops (`apps/server/core`)

```rust
#[derive(Clone)] pub struct AppRuntime {
    storefront, backoffice, notifications, production, blobs,
    housekeeping: Vec<Housekeeping>, storage_label: String, readiness: Readiness,
}
pub type Readiness = Arc<dyn Fn() -> BoxFuture<'static, Result<(), String>> + Send + Sync>;  // always_ready()
pub struct Housekeeping { name: String, every: Duration, run: HousekeepingRun /* -> BoxFuture<i32> */ }
Housekeeping::{ended_sessions(identity), expired_uploads(artwork), standard(identity, artwork)}   // hourly
Housekeeping::{run_once(&self) -> Option<i32> /* panic → logged, None */, run_until(self, shutdown)}

BackgroundTasks::spawn(&AppRuntime) -> BackgroundTasks          // housekeeping loops, notification dispatcher (2 s),
BackgroundTasks::spawn_with(&AppRuntime, BackgroundIntervals)   //   production PDF worker (stale recovery once, 1 s)
BackgroundTasks::{token() -> CancellationToken, shutdown(self).await}   // graceful: finish the current round, join
```

Loops are spawned with `mp_shared::time::spawn` (they inherit a `ManualClock`). The server should stop axum with
the same token (`token().cancelled_owned()` as graceful-shutdown signal) and then `shutdown().await`.

## Tests (`cargo test -p mp-wiring`, Docker/colima or `TEST_DATABASE_URL` for the Postgres ones)

Full-graph specs ported from `apps/runtime/showcase/src/test/scala/mpbuilder/sample/` over the memory runtime —
**all scenarios pass**: `storefront_facade.rs` (`StorefrontFacadeSpec`, 18 scenarios, clock pinned to
2025-06-15T12:00Z), `backoffice_facade.rs` (`BackofficeFacadeSpec`, 7), `sample_end_to_end.rs`
(`SampleEndToEndShowcaseSpec`), `customer_notifications.rs` (`CustomerNotificationsSpec`, 4),
`cart_line_configuration_round_trip.rs` (2). Test-only helpers in `tests/common` port `ShowcaseTestEnv`,
`UploadFixtures` and the parts of `DomainBridges` not in `StorefrontTranslators` (`to_preflight_requirement`,
`to_production_spec`). Plus `wiring.rs` (seeding, inline handler, OTP delivery & inbox, lookup adapter, capacity
bridge, housekeeping, background loops & shutdown), `postgres_runtime.rs` (demo seeding idempotence, rebuild, blob
healing, background notifications surviving a restart, production bootstrap only, `init`) and `postgres_facades.rs`
(`PostgresRuntimeSpec` facade scenario over `LocalFileBlobStorage` + `ProdRuntimeSpec` checks).

## Deviations / left out

- Scala default arguments → `AssemblyParams`, `ShowcaseOptions` (`Default`), `PostgresParams::new`.
- Facades/services are `Arc<dyn …>`; `ShowcaseRuntime` / `PostgresServices` wrap `AppServices` (Deref) instead of
  re-declaring / exporting every field.
- The PDF pipeline is out of scope: Postgres and dev runtimes default to `StubPdfRenderer` (Scala:
  `ProductionPdfRenderer`); pass another renderer in the params.
- Config types and env readers (`ProdConfig`, `MemoryConfig`, `DevPostgresConfig`, `BlobConfig`, `MailConfig`,
  `PostgresRuntime.prod`, cached ARES registry) stay with `mp-server`: the functions here take built values
  (`DbConfig`, `Arc<dyn BlobStorage>`, registry, renderer, sender).
- Background loops get graceful shutdown (`CancellationToken`) instead of fiber interruption; the PDF worker loop is
  re-implemented here over `ProductionPdfDispatcher::{recover_once, cycle}` to make it cancellable.
