//! Scala `core/PricingPorts.scala`: outbound repository ports (crate-private, implemented by `memory` and `db`).

use std::sync::Arc;

use async_trait::async_trait;
use mp_shared::{Currency, CustomerId, CustomerTier, DiscountCodeId};

use crate::models::*;

#[async_trait]
pub(crate) trait PricelistRepository: Send + Sync {
    /// The active pricelist of `currency` (`None` → the service fails with `PricelistNotFound`).
    async fn find_active(&self, currency: Currency) -> Option<Arc<Pricelist>>;
    async fn list_all(&self) -> Vec<Pricelist>;
    async fn save(&self, pricelist: &Pricelist);
}

#[async_trait]
pub(crate) trait CustomerAgreementRepository: Send + Sync {
    async fn find_for_customer(
        &self,
        customer_id: &CustomerId,
        currency: Currency,
    ) -> Option<Arc<CustomerPriceAgreement>>;
    async fn find_for_tier(
        &self,
        tier: CustomerTier,
        currency: Currency,
    ) -> Option<Arc<CustomerPriceAgreement>>;
    async fn list_all(&self) -> Vec<CustomerPriceAgreement>;
    async fn save(&self, agreement: &CustomerPriceAgreement);
    async fn delete(&self, target: &AgreementTarget, currency: Currency);
}

#[async_trait]
pub(crate) trait PromoCodeRepository: Send + Sync {
    /// Case-insensitive, trimmed lookup.
    async fn find_by_code(&self, code: &str) -> Option<PromoCode>;
    async fn find_by_id(&self, id: &DiscountCodeId) -> Option<PromoCode>;
    async fn list_all(&self) -> Vec<PromoCode>;
    /// Replaces any promo with the same id or code.
    async fn save(&self, promo: &PromoCode);
    async fn delete(&self, id: &DiscountCodeId);
    /// Atomic redemption counter.
    async fn increment_usage(&self, code_id: &DiscountCodeId);
}

#[async_trait]
pub(crate) trait CostSheetRepository: Send + Sync {
    async fn find_active(&self, currency: Currency) -> Option<Arc<ProductionCostSheet>>;
    async fn list_all(&self) -> Vec<ProductionCostSheet>;
    async fn save(&self, sheet: &ProductionCostSheet);
}
