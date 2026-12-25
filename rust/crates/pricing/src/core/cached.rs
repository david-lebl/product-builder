//! Scala `core/CachedPricingRepositories.scala`: read-through, write-invalidated in-memory copies of the
//! document-shaped pricing configuration (pricelists, customer agreements, production cost sheets), so a quote
//! doesn't re-read and re-decode them from storage. Each decorator loads the whole (small) set once via
//! `list_all` and answers lookups from memory; every save/delete through it drops the copy (see
//! [`CachedValue`] for the race semantics).
//!
//! Promo codes are deliberately NOT cached: their usage counters change on every redemption. The copies are
//! per-process (one application instance per database).

use std::sync::Arc;

use async_trait::async_trait;
use mp_shared::{CachedValue, Currency, CustomerId, CustomerTier};

use super::ports::*;
use crate::models::*;

fn cache<A, R>(
    underlying: Arc<R>,
    load: fn(Arc<R>) -> futures::future::BoxFuture<'static, Vec<A>>,
) -> CachedValue<Arc<Vec<Arc<A>>>>
where
    A: Send + Sync + 'static,
    R: ?Sized + Send + Sync + 'static,
{
    CachedValue::new(move || {
        let fut = load(underlying.clone());
        async move { Arc::new(fut.await.into_iter().map(Arc::new).collect()) }
    })
}

pub(crate) struct CachedPricelistRepository {
    underlying: Arc<dyn PricelistRepository>,
    all: CachedValue<Arc<Vec<Arc<Pricelist>>>>,
}

pub(crate) fn pricelists(underlying: Arc<dyn PricelistRepository>) -> Arc<dyn PricelistRepository> {
    let all = cache(underlying.clone(), |r| {
        Box::pin(async move { r.list_all().await })
    });
    Arc::new(CachedPricelistRepository { underlying, all })
}

#[async_trait]
impl PricelistRepository for CachedPricelistRepository {
    async fn find_active(&self, currency: Currency) -> Option<Arc<Pricelist>> {
        self.all
            .get()
            .await
            .iter()
            .find(|p| p.currency == currency)
            .cloned()
    }

    async fn list_all(&self) -> Vec<Pricelist> {
        self.all.get().await.iter().map(|a| (**a).clone()).collect()
    }

    async fn save(&self, pricelist: &Pricelist) {
        let _guard = Invalidate(&self.all);
        self.underlying.save(pricelist).await;
    }
}

pub(crate) struct CachedAgreementRepository {
    underlying: Arc<dyn CustomerAgreementRepository>,
    all: CachedValue<Arc<Vec<Arc<CustomerPriceAgreement>>>>,
}

pub(crate) fn agreements(
    underlying: Arc<dyn CustomerAgreementRepository>,
) -> Arc<dyn CustomerAgreementRepository> {
    let all = cache(underlying.clone(), |r| {
        Box::pin(async move { r.list_all().await })
    });
    Arc::new(CachedAgreementRepository { underlying, all })
}

impl CachedAgreementRepository {
    async fn find(
        &self,
        target: &AgreementTarget,
        currency: Currency,
    ) -> Option<Arc<CustomerPriceAgreement>> {
        self.all
            .get()
            .await
            .iter()
            .find(|a| a.target == *target && a.currency == currency)
            .cloned()
    }
}

#[async_trait]
impl CustomerAgreementRepository for CachedAgreementRepository {
    async fn find_for_customer(
        &self,
        customer_id: &CustomerId,
        currency: Currency,
    ) -> Option<Arc<CustomerPriceAgreement>> {
        let target = AgreementTarget::SpecificCustomer {
            customer_id: customer_id.clone(),
        };
        self.find(&target, currency).await
    }

    async fn find_for_tier(
        &self,
        tier: CustomerTier,
        currency: Currency,
    ) -> Option<Arc<CustomerPriceAgreement>> {
        self.find(&AgreementTarget::TierDefault { tier }, currency)
            .await
    }

    async fn list_all(&self) -> Vec<CustomerPriceAgreement> {
        self.all.get().await.iter().map(|a| (**a).clone()).collect()
    }

    async fn save(&self, agreement: &CustomerPriceAgreement) {
        let _guard = Invalidate(&self.all);
        self.underlying.save(agreement).await;
    }

    async fn delete(&self, target: &AgreementTarget, currency: Currency) {
        let _guard = Invalidate(&self.all);
        self.underlying.delete(target, currency).await;
    }
}

pub(crate) struct CachedCostSheetRepository {
    underlying: Arc<dyn CostSheetRepository>,
    all: CachedValue<Arc<Vec<Arc<ProductionCostSheet>>>>,
}

pub(crate) fn cost_sheets(
    underlying: Arc<dyn CostSheetRepository>,
) -> Arc<dyn CostSheetRepository> {
    let all = cache(underlying.clone(), |r| {
        Box::pin(async move { r.list_all().await })
    });
    Arc::new(CachedCostSheetRepository { underlying, all })
}

#[async_trait]
impl CostSheetRepository for CachedCostSheetRepository {
    async fn find_active(&self, currency: Currency) -> Option<Arc<ProductionCostSheet>> {
        self.all
            .get()
            .await
            .iter()
            .find(|s| s.currency == currency)
            .cloned()
    }

    async fn list_all(&self) -> Vec<ProductionCostSheet> {
        self.all.get().await.iter().map(|a| (**a).clone()).collect()
    }

    async fn save(&self, sheet: &ProductionCostSheet) {
        let _guard = Invalidate(&self.all);
        self.underlying.save(sheet).await;
    }
}

/// Scala `.ensuring(all.invalidate)`: drops the copy when the write finishes, fails or is cancelled.
struct Invalidate<'a, A: Clone + Send + Sync + 'static>(&'a CachedValue<A>);

impl<A: Clone + Send + Sync + 'static> Drop for Invalidate<'_, A> {
    fn drop(&mut self) {
        self.0.invalidate();
    }
}
