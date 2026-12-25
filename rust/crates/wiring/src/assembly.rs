//! Scala `AppAssembly` / `AppServices`: the ONE service graph of the platform.

use std::sync::Arc;

use mp_artwork::{ArtworkService, ArtworkStoragePolicy};
use mp_backoffice::BackofficeFacade;
use mp_catalog::CatalogService;
use mp_customers::{CompanyRegistry, CustomerService};
use mp_design::{DesignProductionService, DesignService, PdfRenderer};
use mp_identity::IdentityService;
use mp_manufacturing::ManufacturingService;
use mp_notifications::{NotificationRenderer, NotificationSender, NotificationService};
use mp_notifications_events::{CustomerNotificationHandler, DispatchMode};
use mp_ordering::{CartService, CheckoutOptionsService, OrderService};
use mp_pricing::{BusyPeriodMultiplier, PricingService};
use mp_shared::{BlobStorage, EventBus, IdSequence};
use mp_storefront::StorefrontFacade;

use crate::acl::{ManufacturingCapacityBridge, NotificationOtpDelivery};
use crate::adapters::ContextAdapters;

/// Every service of one assembled application: all bounded contexts plus both BFF facades over ONE `EventBus`.
#[derive(Clone)]
pub struct AppServices {
    pub event_bus: EventBus,
    pub catalog: Arc<dyn CatalogService>,
    pub pricing: Arc<dyn PricingService>,
    pub customers: Arc<dyn CustomerService>,
    pub identity: Arc<dyn IdentityService>,
    pub artwork: Arc<dyn ArtworkService>,
    pub carts: Arc<dyn CartService>,
    pub checkout_options: Arc<dyn CheckoutOptionsService>,
    pub orders: Arc<dyn OrderService>,
    pub manufacturing: Arc<dyn ManufacturingService>,
    pub designs: Arc<dyn DesignService>,
    pub production: Arc<dyn DesignProductionService>,
    pub notifications: Arc<dyn NotificationService>,
    pub blobs: Arc<dyn BlobStorage>,
    pub id_sequence: Arc<dyn IdSequence>,
    pub storefront: Arc<dyn StorefrontFacade>,
    pub backoffice: Arc<dyn BackofficeFacade>,
}

/// What [`AppAssembly::assemble`] needs besides the adapters (the Scala `assemble` parameters).
#[derive(Clone)]
pub struct AssemblyParams {
    pub blobs: Arc<dyn BlobStorage>,
    pub storage_policy: ArtworkStoragePolicy,
    pub pdf_renderer: Arc<dyn PdfRenderer>,
    pub company_registry: Arc<dyn CompanyRegistry>,
    pub notification_renderer: Arc<dyn NotificationRenderer>,
    pub notification_sender: Arc<dyn NotificationSender>,
    /// `Inline` sends each notification right after it is enqueued (in-memory runtimes); `Background` only enqueues
    /// and leaves sending (and retries) to the dispatcher of [`BackgroundTasks`](crate::BackgroundTasks).
    pub notification_dispatch: DispatchMode,
    /// Seasonal surcharges applied on top of the live shop-floor load (Scala default `Nil`).
    pub busy_periods: Vec<BusyPeriodMultiplier>,
}

/// The ONE service graph of the platform, shared by every runtime (in-memory showcase, `MemoryMain`, dev Postgres,
/// staging & production). The runtimes differ only in their [`ContextAdapters`] and in the [`AssemblyParams`].
pub struct AppAssembly;

impl AppAssembly {
    /// Builds every context over `adapters`, then wires the cross-context concerns exactly once: the `EventBus`, OTP
    /// delivery, customer notifications subscribed to ordering & artwork events, live shop-floor capacity bridged
    /// into pricing, and the storefront & backoffice facades.
    pub async fn assemble(adapters: &dyn ContextAdapters, params: AssemblyParams) -> AppServices {
        let AssemblyParams {
            blobs,
            storage_policy,
            pdf_renderer,
            company_registry,
            notification_renderer,
            notification_sender,
            notification_dispatch,
            busy_periods,
        } = params;
        let bus = EventBus::new();
        let ids = adapters.ids().await;
        let manufacturing = adapters.manufacturing(bus.clone()).await;
        let catalog = adapters.catalog().await;
        let pricing = adapters
            .pricing(
                bus.clone(),
                ManufacturingCapacityBridge::supplier(manufacturing.clone(), busy_periods),
            )
            .await;
        let customers = adapters.customers(bus.clone()).await;
        // Sign-in codes bypass the persistent outbox: plaintext codes are never stored, expired ones never retried.
        let identity = adapters
            .identity(
                customers.clone(),
                bus.clone(),
                Arc::new(NotificationOtpDelivery::new(
                    notification_renderer.clone(),
                    notification_sender.clone(),
                )),
            )
            .await;
        let artwork = adapters
            .artwork(bus.clone(), blobs.clone(), storage_policy)
            .await;
        let design = adapters
            .design(bus.clone(), blobs.clone(), pdf_renderer)
            .await;
        let ordering = adapters.ordering(bus.clone()).await;
        let notifications = adapters
            .notifications(notification_renderer, notification_sender)
            .await;
        // A second handler on the same bus would be a wiring bug: fail loudly.
        CustomerNotificationHandler::register(
            &bus,
            notifications.clone(),
            ordering.orders.clone(),
            ordering.checkout_options.clone(),
            notification_dispatch,
        )
        .expect("customer-notification handler registered twice on one bus");

        let storefront = crate::facades::storefront(crate::facades::StorefrontDeps {
            catalog: catalog.clone(),
            pricing: pricing.clone(),
            customers: customers.clone(),
            identity: identity.clone(),
            artwork: artwork.clone(),
            carts: ordering.carts.clone(),
            checkout_options: ordering.checkout_options.clone(),
            orders: ordering.orders.clone(),
            manufacturing: manufacturing.clone(),
            designs: design.designs.clone(),
            production: design.production.clone(),
            ids: ids.clone(),
            company_registry: company_registry.clone(),
        });
        let backoffice = crate::facades::backoffice(crate::facades::BackofficeDeps {
            catalog: catalog.clone(),
            pricing: pricing.clone(),
            customers: customers.clone(),
            identity: identity.clone(),
            orders: ordering.orders.clone(),
            checkout_options: ordering.checkout_options.clone(),
            artwork: artwork.clone(),
            designs: design.designs.clone(),
            production: design.production.clone(),
            ids: ids.clone(),
            company_registry,
        });

        AppServices {
            event_bus: bus,
            catalog,
            pricing,
            customers,
            identity,
            artwork,
            carts: ordering.carts,
            checkout_options: ordering.checkout_options,
            orders: ordering.orders,
            manufacturing,
            designs: design.designs,
            production: design.production,
            notifications,
            blobs,
            id_sequence: ids,
            storefront,
            backoffice,
        }
    }
}
