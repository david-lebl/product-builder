//! Construction of the two BFF facades over the assembled contexts (Scala `AppAssembly`'s
//! `StorefrontFacadeLive.make` / `BackofficeFacadeLive.make` calls).

use std::sync::Arc;

use mp_artwork::ArtworkService;
use mp_backoffice::{BackofficeFacade, BackofficeFacadeLive};
use mp_catalog::CatalogService;
use mp_customers::{CompanyRegistry, CustomerService};
use mp_design::{DesignProductionService, DesignService};
use mp_identity::IdentityService;
use mp_manufacturing::ManufacturingService;
use mp_ordering::{CartService, CheckoutOptionsService, OrderService};
use mp_pricing::PricingService;
use mp_shared::IdSequence;
use mp_storefront::{CurrencyConversionService, StorefrontFacade, StorefrontFacadeLive};

pub(crate) struct StorefrontDeps {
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
    pub ids: Arc<dyn IdSequence>,
    pub company_registry: Arc<dyn CompanyRegistry>,
}

pub(crate) struct BackofficeDeps {
    pub catalog: Arc<dyn CatalogService>,
    pub pricing: Arc<dyn PricingService>,
    pub customers: Arc<dyn CustomerService>,
    pub identity: Arc<dyn IdentityService>,
    pub orders: Arc<dyn OrderService>,
    pub checkout_options: Arc<dyn CheckoutOptionsService>,
    pub artwork: Arc<dyn ArtworkService>,
    pub designs: Arc<dyn DesignService>,
    pub production: Arc<dyn DesignProductionService>,
    pub ids: Arc<dyn IdSequence>,
    pub company_registry: Arc<dyn CompanyRegistry>,
}

pub(crate) fn storefront(d: StorefrontDeps) -> Arc<dyn StorefrontFacade> {
    StorefrontFacadeLive::make(
        d.catalog,
        d.pricing,
        d.customers,
        d.identity,
        d.artwork,
        d.carts,
        d.checkout_options,
        d.orders,
        d.manufacturing,
        d.designs,
        d.production,
        d.ids,
        d.company_registry,
        CurrencyConversionService::default(),
    )
}

pub(crate) fn backoffice(d: BackofficeDeps) -> Arc<dyn BackofficeFacade> {
    BackofficeFacadeLive::make(
        d.catalog,
        d.pricing,
        d.customers,
        d.identity,
        d.orders,
        d.checkout_options,
        d.artwork,
        d.designs,
        d.production,
        d.ids,
        d.company_registry,
    )
}
