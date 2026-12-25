//! Scala `core/PricingServiceLive.scala`.

use std::cmp::Reverse;
use std::sync::Arc;

use async_trait::async_trait;
use mp_shared::{
    Currency, CustomerId, CustomerTier, DiscountCodeId, EventBus, ManufacturingSpeed, Percentage,
    time,
};

use super::engine;
use super::ports::*;
use crate::error::PricingError;
use crate::models::*;
use crate::service::*;

pub(crate) struct PricingServiceLive {
    pricelists: Arc<dyn PricelistRepository>,
    agreements: Arc<dyn CustomerAgreementRepository>,
    promo_codes: Arc<dyn PromoCodeRepository>,
    cost_sheets: Arc<dyn CostSheetRepository>,
    capacity: CapacitySupplier,
    event_bus: EventBus,
}

impl PricingServiceLive {
    pub(crate) fn make(
        pricelists: Arc<dyn PricelistRepository>,
        agreements: Arc<dyn CustomerAgreementRepository>,
        promo_codes: Arc<dyn PromoCodeRepository>,
        cost_sheets: Arc<dyn CostSheetRepository>,
        capacity: CapacitySupplier,
        event_bus: EventBus,
    ) -> Arc<dyn PricingService> {
        Arc::new(PricingServiceLive {
            pricelists,
            agreements,
            promo_codes,
            cost_sheets,
            capacity,
            event_bus,
        })
    }

    async fn find_pricelist(&self, currency: Currency) -> Result<Arc<Pricelist>, PricingError> {
        self.pricelists
            .find_active(currency)
            .await
            .ok_or(PricingError::PricelistNotFound { currency })
    }

    async fn resolve_agreement(
        &self,
        customer_id: Option<&CustomerId>,
        customer_tier: Option<CustomerTier>,
        currency: Currency,
    ) -> Option<Arc<CustomerPriceAgreement>> {
        if let Some(cid) = customer_id
            && let Some(found) = self.agreements.find_for_customer(cid, currency).await
        {
            return Some(found);
        }
        match customer_tier {
            Some(t) => self.agreements.find_for_tier(t, currency).await,
            None => None,
        }
    }
}

#[async_trait]
impl PricingService for PricingServiceLive {
    async fn quote(&self, cmd: &PriceQuoteCmd) -> Result<PriceQuote, PricingError> {
        let now = time::now();
        let pricelist = self.find_pricelist(cmd.currency).await?;
        let context = (self.capacity)().await;
        let agreement = self
            .resolve_agreement(cmd.customer_id.as_ref(), cmd.customer_tier, cmd.currency)
            .await;
        let promo = match &cmd.promo_code {
            None => None,
            Some(code) => Some(
                self.promo_codes
                    .find_by_code(code)
                    .await
                    .ok_or_else(|| PricingError::PromoCodeNotFound { code: code.clone() })?,
            ),
        };
        let promo_ctx = PromoContext {
            now,
            customer_id: cmd.customer_id.clone(),
            customer_segment: cmd.customer_segment,
        };
        let q = engine::calculate(
            &cmd.quote_id,
            &cmd.subject,
            &pricelist,
            &context,
            agreement.as_deref(),
            promo.as_ref(),
            Some(&promo_ctx),
            now,
        )
        .map_err(PricingError::from_accumulated)?;
        self.event_bus
            .publish(QuoteIssued {
                quote_id: q.quote_id.clone(),
                pricelist_id: q.pricelist_id.clone(),
                currency: q.currency,
                net_total: q.net_total,
                gross_total: q.gross_total,
                occurred_at: now,
            })
            .await;
        Ok(q)
    }

    async fn analyze_margin(
        &self,
        cmd: &PriceQuoteCmd,
        low_margin_threshold: Percentage,
    ) -> Result<MarginAnalysis, PricingError> {
        let q = self.quote(cmd).await?;
        let cost_sheet = self.cost_sheets.find_active(cmd.currency).await.ok_or(
            PricingError::PricelistNotFound {
                currency: cmd.currency,
            },
        )?;
        engine::analyze_margin(&cmd.subject, &q, &cost_sheet, low_margin_threshold)
            .map_err(|errs| errs.into_iter().next().expect("non-empty"))
    }

    async fn evaluate_promo_code(
        &self,
        cmd: &EvaluatePromoCmd,
    ) -> Result<PromoEvaluation, PricingError> {
        let now = time::now();
        let promo = self
            .promo_codes
            .find_by_code(&cmd.code)
            .await
            .ok_or_else(|| PricingError::PromoCodeNotFound {
                code: cmd.code.clone(),
            })?;
        let ctx = PromoContext {
            now,
            customer_id: cmd.customer_id.clone(),
            customer_segment: cmd.customer_segment,
        };
        engine::evaluate_promo(
            &promo,
            &cmd.category_ids,
            cmd.order_net_total,
            cmd.currency,
            &ctx,
        )
        .map_err(|errs| {
            PricingError::from_accumulated(
                mp_shared::NonEmptyVec::from_vec(errs).expect("non-empty"),
            )
        })
    }

    async fn redeem_promo_code(&self, code_id: &DiscountCodeId) -> Result<(), PricingError> {
        self.promo_codes.increment_usage(code_id).await;
        Ok(())
    }

    async fn speed_multipliers(
        &self,
        currency: Currency,
    ) -> Result<Vec<SpeedMultiplierSummary>, PricingError> {
        let pricelist = self.find_pricelist(currency).await?;
        let context = (self.capacity)().await;
        Ok(ManufacturingSpeed::ALL
            .iter()
            .map(|speed| engine::speed_multiplier_summary(*speed, &pricelist, &context))
            .collect())
    }

    // ── Pricing Administration ─────────────────────────────────────────────────

    async fn list_pricelists(&self) -> Vec<Pricelist> {
        let mut all = self.pricelists.list_all().await;
        all.sort_by_key(|p| p.currency.name());
        all
    }

    async fn save_pricelist(&self, pricelist: Pricelist) -> Result<Pricelist, PricingError> {
        self.pricelists.save(&pricelist).await;
        Ok(pricelist)
    }

    async fn list_agreements(&self) -> Vec<CustomerPriceAgreement> {
        self.agreements.list_all().await
    }

    async fn save_agreement(
        &self,
        agreement: CustomerPriceAgreement,
    ) -> Result<CustomerPriceAgreement, PricingError> {
        self.agreements.save(&agreement).await;
        Ok(agreement)
    }

    async fn delete_agreement(&self, target: &AgreementTarget, currency: Currency) {
        self.agreements.delete(target, currency).await
    }

    async fn list_promo_codes(&self) -> Vec<PromoCode> {
        let mut all = self.promo_codes.list_all().await;
        all.sort_by(|a, b| {
            (Reverse(a.created_at), a.code.value()).cmp(&(Reverse(b.created_at), b.code.value()))
        });
        all
    }

    async fn save_promo_code(&self, promo: PromoCode) -> Result<PromoCode, PricingError> {
        let now = time::now();
        let existing = self.promo_codes.find_by_id(&promo.id).await;
        let stamped = match existing {
            Some(prev) if promo.created_at == EPOCH => PromoCode {
                created_at: prev.created_at,
                ..promo
            },
            None if promo.created_at == EPOCH => PromoCode {
                created_at: now,
                ..promo
            },
            _ => promo,
        };
        self.promo_codes.save(&stamped).await;
        Ok(stamped)
    }

    async fn set_promo_code_active(
        &self,
        id: &DiscountCodeId,
        active: bool,
    ) -> Result<PromoCode, PricingError> {
        let promo = self.promo_codes.find_by_id(id).await.ok_or_else(|| {
            PricingError::PromoCodeNotFound {
                code: id.value().to_string(),
            }
        })?;
        let updated = PromoCode {
            is_active: active,
            ..promo
        };
        self.promo_codes.save(&updated).await;
        Ok(updated)
    }

    async fn delete_promo_code(&self, id: &DiscountCodeId) {
        self.promo_codes.delete(id).await
    }

    async fn list_cost_sheets(&self) -> Vec<ProductionCostSheet> {
        let mut all = self.cost_sheets.list_all().await;
        all.sort_by_key(|s| s.currency.name());
        all
    }

    async fn save_cost_sheet(
        &self,
        sheet: ProductionCostSheet,
    ) -> Result<ProductionCostSheet, PricingError> {
        self.cost_sheets.save(&sheet).await;
        Ok(sheet)
    }
}
