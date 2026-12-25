//! Scala `02-o-memory` `PricingMemory`: in-memory repositories and the `PricingService` over them.

use std::collections::BTreeMap;
use std::sync::{Arc, Mutex, RwLock};

use async_trait::async_trait;
use indexmap::IndexMap;
use mp_shared::{Currency, CustomerId, CustomerTier, DiscountCodeId, EventBus};

use crate::core::ports::*;
use crate::core::service_live::PricingServiceLive;
use crate::models::*;
use crate::service::{CapacitySupplier, PricingService};

/// In-memory `PricingService` whose shop-floor load is re-read from `capacity` on every quote (bridged from the
/// manufacturing capacity in wiring, or [`constant_capacity`](crate::constant_capacity) in tests), starting from
/// the given records (Scala `PricingMemory.service`).
pub fn service(
    event_bus: EventBus,
    capacity: CapacitySupplier,
    pricelists: Vec<Pricelist>,
    agreements: Vec<CustomerPriceAgreement>,
    promo_codes: Vec<PromoCode>,
    cost_sheets: Vec<ProductionCostSheet>,
) -> Arc<dyn PricingService> {
    PricingServiceLive::make(
        Arc::new(InMemoryPricelistRepository::new(pricelists)),
        Arc::new(InMemoryCustomerAgreementRepository::new(agreements)),
        Arc::new(InMemoryPromoCodeRepository::new(promo_codes)),
        Arc::new(InMemoryCostSheetRepository::new(cost_sheets)),
        capacity,
        event_bus,
    )
}

fn normalize_code(raw: &str) -> String {
    raw.trim().to_uppercase()
}

/// One active pricelist per currency.
pub(crate) struct InMemoryPricelistRepository {
    by_currency: RwLock<BTreeMap<Currency, Arc<Pricelist>>>,
}

impl InMemoryPricelistRepository {
    pub(crate) fn new(pricelists: Vec<Pricelist>) -> Self {
        InMemoryPricelistRepository {
            by_currency: RwLock::new(
                pricelists
                    .into_iter()
                    .map(|p| (p.currency, Arc::new(p)))
                    .collect(),
            ),
        }
    }
}

#[async_trait]
impl PricelistRepository for InMemoryPricelistRepository {
    async fn find_active(&self, currency: Currency) -> Option<Arc<Pricelist>> {
        self.by_currency.read().unwrap().get(&currency).cloned()
    }

    async fn list_all(&self) -> Vec<Pricelist> {
        self.by_currency
            .read()
            .unwrap()
            .values()
            .map(|a| (**a).clone())
            .collect()
    }

    async fn save(&self, pricelist: &Pricelist) {
        self.by_currency
            .write()
            .unwrap()
            .insert(pricelist.currency, Arc::new(pricelist.clone()));
    }
}

pub(crate) struct InMemoryCustomerAgreementRepository {
    agreements: RwLock<Vec<Arc<CustomerPriceAgreement>>>,
}

impl InMemoryCustomerAgreementRepository {
    pub(crate) fn new(agreements: Vec<CustomerPriceAgreement>) -> Self {
        InMemoryCustomerAgreementRepository {
            agreements: RwLock::new(agreements.into_iter().map(Arc::new).collect()),
        }
    }

    fn find(
        &self,
        target: &AgreementTarget,
        currency: Currency,
    ) -> Option<Arc<CustomerPriceAgreement>> {
        self.agreements
            .read()
            .unwrap()
            .iter()
            .find(|a| a.currency == currency && a.target == *target)
            .cloned()
    }
}

#[async_trait]
impl CustomerAgreementRepository for InMemoryCustomerAgreementRepository {
    async fn find_for_customer(
        &self,
        customer_id: &CustomerId,
        currency: Currency,
    ) -> Option<Arc<CustomerPriceAgreement>> {
        let target = AgreementTarget::SpecificCustomer {
            customer_id: customer_id.clone(),
        };
        self.find(&target, currency)
    }

    async fn find_for_tier(
        &self,
        tier: CustomerTier,
        currency: Currency,
    ) -> Option<Arc<CustomerPriceAgreement>> {
        self.find(&AgreementTarget::TierDefault { tier }, currency)
    }

    async fn list_all(&self) -> Vec<CustomerPriceAgreement> {
        self.agreements
            .read()
            .unwrap()
            .iter()
            .map(|a| (**a).clone())
            .collect()
    }

    async fn save(&self, agreement: &CustomerPriceAgreement) {
        let mut list = self.agreements.write().unwrap();
        list.retain(|a| !(a.target == agreement.target && a.currency == agreement.currency));
        list.push(Arc::new(agreement.clone()));
    }

    async fn delete(&self, target: &AgreementTarget, currency: Currency) {
        self.agreements
            .write()
            .unwrap()
            .retain(|a| !(a.target == *target && a.currency == currency));
    }
}

/// Promo codes keyed by their normalized (trimmed, upper-cased) code.
pub(crate) struct InMemoryPromoCodeRepository {
    by_code: Mutex<IndexMap<String, PromoCode>>,
}

impl InMemoryPromoCodeRepository {
    pub(crate) fn new(promos: Vec<PromoCode>) -> Self {
        InMemoryPromoCodeRepository {
            by_code: Mutex::new(
                promos
                    .into_iter()
                    .map(|p| (normalize_code(p.code.value()), p))
                    .collect(),
            ),
        }
    }
}

#[async_trait]
impl PromoCodeRepository for InMemoryPromoCodeRepository {
    async fn find_by_code(&self, code: &str) -> Option<PromoCode> {
        self.by_code
            .lock()
            .unwrap()
            .get(&normalize_code(code))
            .cloned()
    }

    async fn find_by_id(&self, id: &DiscountCodeId) -> Option<PromoCode> {
        self.by_code
            .lock()
            .unwrap()
            .values()
            .find(|p| p.id == *id)
            .cloned()
    }

    async fn list_all(&self) -> Vec<PromoCode> {
        self.by_code.lock().unwrap().values().cloned().collect()
    }

    async fn save(&self, promo: &PromoCode) {
        let mut m = self.by_code.lock().unwrap();
        m.retain(|_, existing| existing.id != promo.id);
        m.insert(normalize_code(promo.code.value()), promo.clone());
    }

    async fn delete(&self, id: &DiscountCodeId) {
        self.by_code.lock().unwrap().retain(|_, p| p.id != *id);
    }

    async fn increment_usage(&self, code_id: &DiscountCodeId) {
        for promo in self.by_code.lock().unwrap().values_mut() {
            if promo.id == *code_id {
                promo.constraints.current_uses += 1;
            }
        }
    }
}

pub(crate) struct InMemoryCostSheetRepository {
    by_currency: RwLock<BTreeMap<Currency, Arc<ProductionCostSheet>>>,
}

impl InMemoryCostSheetRepository {
    pub(crate) fn new(sheets: Vec<ProductionCostSheet>) -> Self {
        InMemoryCostSheetRepository {
            by_currency: RwLock::new(
                sheets
                    .into_iter()
                    .map(|s| (s.currency, Arc::new(s)))
                    .collect(),
            ),
        }
    }
}

#[async_trait]
impl CostSheetRepository for InMemoryCostSheetRepository {
    async fn find_active(&self, currency: Currency) -> Option<Arc<ProductionCostSheet>> {
        self.by_currency.read().unwrap().get(&currency).cloned()
    }

    async fn list_all(&self) -> Vec<ProductionCostSheet> {
        self.by_currency
            .read()
            .unwrap()
            .values()
            .map(|a| (**a).clone())
            .collect()
    }

    async fn save(&self, sheet: &ProductionCostSheet) {
        self.by_currency
            .write()
            .unwrap()
            .insert(sheet.currency, Arc::new(sheet.clone()));
    }
}
