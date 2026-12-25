//! Scala `PricingService.scala`: the inbound port, its commands, the domain event, and the capacity supplier
//! (the Scala by-name `capacity: => UIO[DynamicPricingContext]`).

use std::future::Future;
use std::sync::Arc;

use async_trait::async_trait;
use futures::FutureExt;
use futures::future::BoxFuture;
use indexmap::IndexSet;
use mp_shared::{
    CategoryId, Currency, CustomerId, CustomerSegment, CustomerTier, DiscountCodeId, DomainEvent,
    Instant, Money, Percentage, PricelistId, QuoteId,
};
use rust_decimal::Decimal;
use serde::{Deserialize, Serialize};

use crate::error::PricingError;
use crate::models::*;

// ── Domain Events ────────────────────────────────────────────────────────────

/// Published by [`PricingService::quote`] after every successful quote.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct QuoteIssued {
    pub quote_id: QuoteId,
    pub pricelist_id: PricelistId,
    pub currency: Currency,
    pub net_total: Money,
    pub gross_total: Money,
    pub occurred_at: Instant,
}

impl DomainEvent for QuoteIssued {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}

// ── Commands ─────────────────────────────────────────────────────────────────

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PriceQuoteCmd {
    pub quote_id: QuoteId,
    pub subject: PricingSubject,
    pub currency: Currency,
    pub customer_id: Option<CustomerId>,
    pub customer_tier: Option<CustomerTier>,
    pub customer_segment: Option<CustomerSegment>,
    pub promo_code: Option<String>,
}

impl PriceQuoteCmd {
    /// An anonymous quote without promo code (the Scala defaults).
    pub fn new(quote_id: QuoteId, subject: PricingSubject, currency: Currency) -> PriceQuoteCmd {
        PriceQuoteCmd {
            quote_id,
            subject,
            currency,
            customer_id: None,
            customer_tier: None,
            customer_segment: None,
            promo_code: None,
        }
    }
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct EvaluatePromoCmd {
    pub code: String,
    pub order_net_total: Money,
    /// A Scala `Set` (insertion-ordered here; the order shows in the "Categories '…' not eligible" reason).
    #[serde(default)]
    pub category_ids: IndexSet<CategoryId>,
    pub currency: Currency,
    pub customer_id: Option<CustomerId>,
    pub customer_segment: Option<CustomerSegment>,
}

/// Scala default of `analyzeMargin(cmd, lowMarginThreshold = 15%)`.
pub const DEFAULT_LOW_MARGIN_THRESHOLD: Percentage =
    Percentage::unchecked(Decimal::from_parts(15, 0, 0, false, 0));

// ── Capacity supplier ────────────────────────────────────────────────────────

/// Shop-floor load supplier, re-evaluated on **every** quote / `speed_multipliers` call (Scala by-name
/// `capacity: => UIO[DynamicPricingContext]`, wrapped in `ShopCapacityPort.fetching`). Wiring bridges it to the
/// manufacturing capacity; tests use [`constant_capacity`].
pub type CapacitySupplier =
    Arc<dyn Fn() -> BoxFuture<'static, DynamicPricingContext> + Send + Sync>;

/// A [`CapacitySupplier`] from any async closure: `capacity_from(move || { let m = m.clone(); async move { … } })`.
pub fn capacity_from<F, Fut>(f: F) -> CapacitySupplier
where
    F: Fn() -> Fut + Send + Sync + 'static,
    Fut: Future<Output = DynamicPricingContext> + Send + 'static,
{
    Arc::new(move || f().boxed())
}

/// A [`CapacitySupplier`] always answering `ctx` (`DynamicPricingContext::default()` = no surge).
pub fn constant_capacity(ctx: DynamicPricingContext) -> CapacitySupplier {
    capacity_from(move || {
        let ctx = ctx.clone();
        async move { ctx }
    })
}

// ── Public Inbound Port (Module API) ─────────────────────────────────────────

/// Scala `PricingService`. Shared as `Arc<dyn PricingService>` (see `memory::service` / `db::service`).
#[async_trait]
pub trait PricingService: Send + Sync {
    /// Prices `cmd.subject` against the active pricelist of `cmd.currency`, the customer's agreement (specific
    /// customer first, then tier default), the live capacity surge and the optional promo code; publishes
    /// [`QuoteIssued`]. Several engine errors come back as one `PricingValidationFailed`.
    async fn quote(&self, cmd: &PriceQuoteCmd) -> Result<PriceQuote, PricingError>;

    /// Quote + production-cost comparison (cost sheet of `cmd.currency`, else `PricelistNotFound`).
    /// Scala default threshold: [`DEFAULT_LOW_MARGIN_THRESHOLD`].
    async fn analyze_margin(
        &self,
        cmd: &PriceQuoteCmd,
        low_margin_threshold: Percentage,
    ) -> Result<MarginAnalysis, PricingError>;

    async fn evaluate_promo_code(
        &self,
        cmd: &EvaluatePromoCmd,
    ) -> Result<PromoEvaluation, PricingError>;

    /// Atomically increments the usage counter (an unknown id is a no-op; never fails today).
    async fn redeem_promo_code(&self, code_id: &DiscountCodeId) -> Result<(), PricingError>;

    /// One summary per `ManufacturingSpeed` (`Express`, `Standard`, `Economy`). Fails only with
    /// `PricingError::PricelistNotFound`.
    async fn speed_multipliers(
        &self,
        currency: Currency,
    ) -> Result<Vec<SpeedMultiplierSummary>, PricingError>;

    // ── Pricing Administration ─────────────────────────────────────────────────

    /// Sorted by currency name.
    async fn list_pricelists(&self) -> Vec<Pricelist>;
    /// Upsert (one active pricelist per currency).
    async fn save_pricelist(&self, pricelist: Pricelist) -> Result<Pricelist, PricingError>;
    async fn list_agreements(&self) -> Vec<CustomerPriceAgreement>;
    /// Upsert by `(target, currency)`.
    async fn save_agreement(
        &self,
        agreement: CustomerPriceAgreement,
    ) -> Result<CustomerPriceAgreement, PricingError>;
    async fn delete_agreement(&self, target: &AgreementTarget, currency: Currency);
    /// Newest `created_at` first, then by code.
    async fn list_promo_codes(&self) -> Vec<PromoCode>;
    /// Upsert; replaces any promo with the same id or (case-insensitive) code. A `created_at` of [`EPOCH`] is
    /// stamped: kept from the existing promo with that id, else `now`.
    async fn save_promo_code(&self, promo: PromoCode) -> Result<PromoCode, PricingError>;
    /// `PromoCodeNotFound(id)` when unknown.
    async fn set_promo_code_active(
        &self,
        id: &DiscountCodeId,
        active: bool,
    ) -> Result<PromoCode, PricingError>;
    async fn delete_promo_code(&self, id: &DiscountCodeId);
    /// Sorted by currency name.
    async fn list_cost_sheets(&self) -> Vec<ProductionCostSheet>;
    async fn save_cost_sheet(
        &self,
        sheet: ProductionCostSheet,
    ) -> Result<ProductionCostSheet, PricingError>;
}
