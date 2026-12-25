//! Scala `ContextAdapters`: every bounded context's services built over ONE adapter family.

use std::sync::Arc;

use async_trait::async_trait;
use mp_artwork::{ArtworkService, ArtworkStoragePolicy};
use mp_catalog::CatalogService;
use mp_customers::CustomerService;
use mp_design::{DesignServices, PdfRenderer};
use mp_identity::{IdentityService, OtpDeliveryPort};
use mp_manufacturing::ManufacturingService;
use mp_notifications::{NotificationRenderer, NotificationSender, NotificationService};
use mp_ordering::OrderingServices;
use mp_pricing::{CapacitySupplier, PricingService};
use mp_shared::{BlobStorage, EventBus, IdSequence};

/// Every bounded context's services built over ONE adapter family: the in-memory adapters
/// ([`MemoryAdapters`](crate::MemoryAdapters): the showcase, `MemoryMain`) or the PostgreSQL ones
/// ([`PostgresAdapters`](crate::PostgresAdapters)).
///
/// Each method builds a single context from its own adapters plus what [`AppAssembly`](crate::AppAssembly) hands
/// it (the shared `EventBus`, blob storage, cross-context suppliers). Seed data is the implementation's business,
/// never the assembly's. Cross-context wiring (event handlers, capacity bridge, BFF facades) lives in
/// [`AppAssembly`](crate::AppAssembly) only.
#[async_trait]
pub trait ContextAdapters: Send + Sync {
    /// Business identifiers (order numbers, …) drawn by both facades.
    async fn ids(&self) -> Arc<dyn IdSequence>;

    async fn catalog(&self) -> Arc<dyn CatalogService>;

    /// `capacity` is re-evaluated on every quote (live shop-floor load bridged from manufacturing).
    async fn pricing(&self, bus: EventBus, capacity: CapacitySupplier) -> Arc<dyn PricingService>;

    async fn customers(&self, bus: EventBus) -> Arc<dyn CustomerService>;

    /// `customers` backs IČO / DIČ / e-mail account lookups; `otp_delivery` sends sign-in codes (a
    /// [`NotificationOtpDelivery`](crate::NotificationOtpDelivery)).
    async fn identity(
        &self,
        customers: Arc<dyn CustomerService>,
        bus: EventBus,
        otp_delivery: Arc<dyn OtpDeliveryPort>,
    ) -> Arc<dyn IdentityService>;

    async fn artwork(
        &self,
        bus: EventBus,
        blobs: Arc<dyn BlobStorage>,
        policy: ArtworkStoragePolicy,
    ) -> Arc<dyn ArtworkService>;

    async fn ordering(&self, bus: EventBus) -> OrderingServices;

    async fn manufacturing(&self, bus: EventBus) -> Arc<dyn ManufacturingService>;

    async fn design(
        &self,
        bus: EventBus,
        blobs: Arc<dyn BlobStorage>,
        renderer: Arc<dyn PdfRenderer>,
    ) -> DesignServices;

    /// The notification outbox; [`AppAssembly`](crate::AppAssembly) subscribes it to ordering & artwork events.
    async fn notifications(
        &self,
        renderer: Arc<dyn NotificationRenderer>,
        sender: Arc<dyn NotificationSender>,
    ) -> Arc<dyn NotificationService>;
}
