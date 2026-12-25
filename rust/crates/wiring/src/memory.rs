//! The in-memory runtime (Scala `apps/runtime/showcase` `MemoryAdapters` + `SampleShowcaseRuntime`).

use std::ops::Deref;
use std::sync::Arc;

use async_trait::async_trait;
use mp_artwork::{ArtworkService, ArtworkStoragePolicy};
use mp_catalog::CatalogService;
use mp_customers::{CompanyRegistry, CustomerService};
use mp_demo_data::{
    sample_artworks, sample_company_registry, sample_customers, sample_delivery_catalog,
    sample_identity, sample_manufacturing, sample_seed_orders,
};
use mp_design::{DesignServices, PdfRenderer, StubPdfRenderer};
use mp_identity::{IdentityService, InMemoryOtpInbox, OtpDeliveryPort};
use mp_manufacturing::ManufacturingService;
use mp_notifications::templates::{BrandingSettings, EmailNotificationRenderer};
use mp_notifications::{
    NotificationRenderer, NotificationSender, NotificationService, logging_sender,
};
use mp_notifications_events::DispatchMode;
use mp_ordering::OrderingServices;
use mp_pricing::{BusyPeriodMultiplier, CapacitySupplier, PricingService};
use mp_shared::{BlobStorage, EventBus, IdSequence, InMemoryBlobStorage, InMemoryIdSequence};

use crate::acl::CustomerServiceLookupAdapter;
use crate::adapters::ContextAdapters;
use crate::assembly::{AppAssembly, AppServices, AssemblyParams};
use crate::runtime::{AppRuntime, Housekeeping};

/// The in-memory adapter family, seeded with the catalog & pricing bootstrap data (`mp-seed`) and the demo
/// fixtures (`mp-demo-data`): demo customers, staff & customer logins, shop floor and delivery settings, plus — with
/// `seed_sample_orders` — the 4 demo orders and their artworks (whose files go into the runtime's blob storage).
///
/// Every sign-in code is also recorded in `otp_inbox`, so the demo UI and tests can read it back.
pub struct MemoryAdapters {
    otp_inbox: InMemoryOtpInbox,
    use_sheet_czk: bool,
    seed_sample_orders: bool,
}

impl MemoryAdapters {
    /// Scala defaults: `use_sheet_czk = true`, `seed_sample_orders = true`.
    pub fn new(
        otp_inbox: InMemoryOtpInbox,
        use_sheet_czk: bool,
        seed_sample_orders: bool,
    ) -> MemoryAdapters {
        MemoryAdapters {
            otp_inbox,
            use_sheet_czk,
            seed_sample_orders,
        }
    }
}

#[async_trait]
impl ContextAdapters for MemoryAdapters {
    async fn ids(&self) -> Arc<dyn IdSequence> {
        Arc::new(InMemoryIdSequence::default())
    }

    async fn catalog(&self) -> Arc<dyn CatalogService> {
        mp_catalog::memory::service(mp_seed::catalog(), mp_seed::ruleset())
    }

    async fn pricing(&self, bus: EventBus, capacity: CapacitySupplier) -> Arc<dyn PricingService> {
        mp_pricing::memory::service(
            bus,
            capacity,
            mp_seed::default_pricelists(self.use_sheet_czk),
            mp_seed::agreements(),
            mp_seed::promo_codes(),
            mp_seed::cost_sheets(),
        )
    }

    async fn customers(&self, bus: EventBus) -> Arc<dyn CustomerService> {
        mp_customers::memory::service(bus, sample_customers::all())
    }

    async fn identity(
        &self,
        customers: Arc<dyn CustomerService>,
        bus: EventBus,
        otp_delivery: Arc<dyn OtpDeliveryPort>,
    ) -> Arc<dyn IdentityService> {
        let identity = mp_identity::memory::service(
            Arc::new(CustomerServiceLookupAdapter::new(customers)),
            self.otp_inbox.recording(otp_delivery),
            bus,
        );
        sample_identity::register_demo_credentials(&*identity).await;
        identity
    }

    async fn artwork(
        &self,
        bus: EventBus,
        blobs: Arc<dyn BlobStorage>,
        policy: ArtworkStoragePolicy,
    ) -> Arc<dyn ArtworkService> {
        if self.seed_sample_orders {
            // The demo artworks' files go into the configured store; a store failing at start-up is a defect.
            sample_artworks::seed_files(&*blobs)
                .await
                .unwrap_or_else(|e| panic!("seeding the demo artwork files failed: {e}"));
            mp_artwork::memory::service(bus, blobs, policy, sample_artworks::submissions())
        } else {
            mp_artwork::memory::service(bus, blobs, policy, Vec::new())
        }
    }

    async fn ordering(&self, bus: EventBus) -> OrderingServices {
        mp_ordering::memory::services(
            bus,
            if self.seed_sample_orders {
                sample_seed_orders::initial_orders()
            } else {
                Vec::new()
            },
            sample_delivery_catalog::pickup_locations(),
            sample_delivery_catalog::courier_options_by_currency(),
            sample_delivery_catalog::bank_accounts(),
        )
    }

    async fn manufacturing(&self, bus: EventBus) -> Arc<dyn ManufacturingService> {
        mp_manufacturing::memory::service(
            bus,
            sample_manufacturing::employees(),
            sample_manufacturing::machines(),
            mp_seed::speed_policies(),
        )
    }

    async fn design(
        &self,
        bus: EventBus,
        blobs: Arc<dyn BlobStorage>,
        renderer: Arc<dyn PdfRenderer>,
    ) -> DesignServices {
        mp_design::memory::services(blobs, Some(bus), renderer)
    }

    async fn notifications(
        &self,
        renderer: Arc<dyn NotificationRenderer>,
        sender: Arc<dyn NotificationSender>,
    ) -> Arc<dyn NotificationService> {
        mp_notifications::memory::service(renderer, sender)
    }
}

/// Every service of one fully wired, in-memory showcase runtime (all bounded contexts + both BFF facades) plus the
/// demo OTP inbox. Derefs to [`AppServices`] (`rt.storefront`, `rt.orders`, …).
#[derive(Clone)]
pub struct ShowcaseRuntime {
    pub app: AppServices,
    pub otp_inbox: InMemoryOtpInbox,
}

impl Deref for ShowcaseRuntime {
    type Target = AppServices;

    fn deref(&self) -> &AppServices {
        &self.app
    }
}

impl ShowcaseRuntime {
    /// What the HTTP server needs (Scala `DevRuntime.memory`): standard housekeeping, storage label `memory`,
    /// always ready.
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
            storage_label: "memory".to_string(),
            readiness: crate::runtime::always_ready(),
        }
    }
}

/// Builds the manufacturing PDF renderer over the runtime's blob storage (Scala `BlobStorage => PdfRenderer`).
pub type PdfRendererFactory =
    Arc<dyn Fn(Arc<dyn BlobStorage>) -> Arc<dyn PdfRenderer> + Send + Sync>;

/// The parameters of [`SampleShowcaseRuntime::make`]; `Default` = the Scala defaults.
#[derive(Clone)]
pub struct ShowcaseOptions {
    /// CZK pricelist: SRA3 press-sheet (`true`, default) or unit/area pricing.
    pub use_sheet_czk: bool,
    pub busy_periods: Vec<BusyPeriodMultiplier>,
    /// The 4 demo orders and their artworks (default `true`).
    pub seed_sample_orders: bool,
    /// Default: a fresh [`InMemoryBlobStorage`].
    pub blob_storage: Option<Arc<dyn BlobStorage>>,
    pub storage_policy: ArtworkStoragePolicy,
    /// Company registry behind the IČO autofill: offline fixtures by default
    /// ([`sample_company_registry::registry`]); dev servers may pass ARES.
    pub company_registry: Option<Arc<dyn CompanyRegistry>>,
    /// Renders typed notification content into channel payloads (EN/CS e-mails by default).
    pub notification_renderer: Arc<dyn NotificationRenderer>,
    /// Where customer notifications go: logged by default. Sent inline, right away.
    pub notification_sender: Arc<dyn NotificationSender>,
    /// Manufacturing PDF renderer factory (default: the stub renderer).
    pub pdf_renderer: PdfRendererFactory,
}

impl Default for ShowcaseOptions {
    fn default() -> ShowcaseOptions {
        ShowcaseOptions {
            use_sheet_czk: true,
            busy_periods: Vec::new(),
            seed_sample_orders: true,
            blob_storage: None,
            storage_policy: ArtworkStoragePolicy::default(),
            company_registry: None,
            notification_renderer: Arc::new(EmailNotificationRenderer::new(
                BrandingSettings::default(),
            )),
            notification_sender: logging_sender(),
            pdf_renderer: Arc::new(|_| StubPdfRenderer::shared()),
        }
    }
}

/// Backend-less in-memory runtime: [`AppAssembly`] over the [`MemoryAdapters`] (in-memory adapters + `mp-seed` +
/// `mp-demo-data`). Powers `MemoryMain` and the full-graph facade specs without a database.
pub struct SampleShowcaseRuntime;

impl SampleShowcaseRuntime {
    /// Builds a fresh, isolated in-memory runtime. Customer notifications are sent inline, right after they are
    /// enqueued (no background dispatcher).
    pub async fn make(options: ShowcaseOptions) -> ShowcaseRuntime {
        let blobs = options
            .blob_storage
            .unwrap_or_else(|| Arc::new(InMemoryBlobStorage::new()));
        let inbox = InMemoryOtpInbox::new();
        let app = AppAssembly::assemble(
            &MemoryAdapters::new(
                inbox.clone(),
                options.use_sheet_czk,
                options.seed_sample_orders,
            ),
            AssemblyParams {
                pdf_renderer: (options.pdf_renderer)(blobs.clone()),
                blobs,
                storage_policy: options.storage_policy,
                company_registry: options
                    .company_registry
                    .unwrap_or_else(sample_company_registry::registry),
                notification_renderer: options.notification_renderer,
                notification_sender: options.notification_sender,
                notification_dispatch: DispatchMode::Inline,
                busy_periods: options.busy_periods,
            },
        )
        .await;
        ShowcaseRuntime {
            app,
            otp_inbox: inbox,
        }
    }

    /// [`make`](Self::make) with the Scala defaults.
    pub async fn make_default() -> ShowcaseRuntime {
        Self::make(ShowcaseOptions::default()).await
    }
}
