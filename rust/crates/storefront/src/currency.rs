//! Scala `CurrencyConversionService.scala`: the `ExchangeRateProvider` outbound port, its hard-coded adapter and the
//! storefront-layer conversion of quotes and price matrices.

use std::sync::Arc;

use async_trait::async_trait;
use rust_decimal::Decimal;

use mp_pricing::{ChargeLine, PriceQuote, TaxSummary};
use mp_shared::{Currency, Money, Price, decimal};

use crate::models::{ExchangeRateQuote, PriceMatrix, ProductBuilderQuoteResult, StorefrontError};

/// Outbound port providing currency exchange rates to the storefront BFF.
#[async_trait]
pub trait ExchangeRateProvider: Send + Sync {
    /// The multiplier converting 1 unit of `from` into `to`.
    async fn rate(&self, from: Currency, to: Currency) -> Result<Decimal, StorefrontError>;
}

/// Simple hard-coded CZK ↔ EUR adapter (Scala `ExchangeRateProvider.hardcoded`).
pub struct HardcodedExchangeRates {
    czk_per_eur: Decimal,
    eur_per_czk: Decimal,
}

impl HardcodedExchangeRates {
    /// Default hard-coded exchange rate: 1 EUR = 25.00 CZK.
    pub fn default_czk_per_eur() -> Decimal {
        Decimal::new(2500, 2)
    }

    pub fn new(czk_per_eur: Decimal) -> HardcodedExchangeRates {
        HardcodedExchangeRates {
            czk_per_eur,
            eur_per_czk: decimal::div(Decimal::ONE, czk_per_eur),
        }
    }
}

impl Default for HardcodedExchangeRates {
    fn default() -> Self {
        HardcodedExchangeRates::new(Self::default_czk_per_eur())
    }
}

#[async_trait]
impl ExchangeRateProvider for HardcodedExchangeRates {
    async fn rate(&self, from: Currency, to: Currency) -> Result<Decimal, StorefrontError> {
        match (from, to) {
            (a, b) if a == b => Ok(Decimal::ONE),
            (Currency::CZK, Currency::EUR) => Ok(self.eur_per_czk),
            (Currency::EUR, Currency::CZK) => Ok(self.czk_per_eur),
            _ => Err(StorefrontError::UnsupportedCurrencyConversion { from, to }),
        }
    }
}

/// Storefront-layer currency conversion service backed by an [`ExchangeRateProvider`].
#[derive(Clone)]
pub struct CurrencyConversionService {
    provider: Arc<dyn ExchangeRateProvider>,
}

impl Default for CurrencyConversionService {
    /// Scala `CurrencyConversionService.make()`: the hard-coded 25.00 CZK/EUR provider.
    fn default() -> Self {
        CurrencyConversionService::new(Arc::new(HardcodedExchangeRates::default()))
    }
}

impl CurrencyConversionService {
    pub fn new(provider: Arc<dyn ExchangeRateProvider>) -> CurrencyConversionService {
        CurrencyConversionService { provider }
    }

    pub async fn get_exchange_rate(
        &self,
        from: Currency,
        to: Currency,
    ) -> Result<ExchangeRateQuote, StorefrontError> {
        let rate = self.provider.rate(from, to).await?;
        Ok(ExchangeRateQuote { from, to, rate })
    }

    pub async fn convert_money(
        &self,
        amount: Money,
        from: Currency,
        to: Currency,
    ) -> Result<Price, StorefrontError> {
        if from == to {
            Ok(Price::new(amount.rounded(), to))
        } else {
            let r = self.provider.rate(from, to).await?;
            Ok(Price::new((amount * r).rounded(), to))
        }
    }

    pub async fn convert_quote_result(
        &self,
        result: ProductBuilderQuoteResult,
        target_currency: Currency,
    ) -> Result<ProductBuilderQuoteResult, StorefrontError> {
        let source_currency = result.pricing.effective_quote.currency;
        if source_currency == target_currency {
            return Ok(result);
        }
        let rate = self.provider.rate(source_currency, target_currency).await?;
        let conv = |m: Money| (m * rate).rounded();
        let conv_line = |l: &ChargeLine| ChargeLine {
            unit_price: conv(l.unit_price),
            total: conv(l.total),
            ..l.clone()
        };
        let conv_quote = |q: &PriceQuote| {
            let net = conv(q.net_total);
            let tax_a = q.tax.rate.tax_on_net(net);
            let gross = (net + tax_a).rounded();
            let mut out = q.clone();
            out.currency = target_currency;
            out.component_quotes = q.component_quotes.clone().map(|mut cq| {
                cq.material_line = conv_line(&cq.material_line);
                cq.cutting_line = cq.cutting_line.as_ref().map(conv_line);
                cq.ink_line = cq.ink_line.as_ref().map(conv_line);
                cq.finish_lines = cq.finish_lines.iter().map(conv_line).collect();
                cq
            });
            out.order_charges = q.order_charges.iter().map(conv_line).collect();
            out.variable_subtotal_net = conv(q.variable_subtotal_net);
            out.discounted_subtotal_net = conv(q.discounted_subtotal_net);
            out.speed_adjustment = q.speed_adjustment.as_ref().map(conv_line);
            out.setup_fees = q.setup_fees.iter().map(conv_line).collect();
            out.minimum_adjustment = q.minimum_adjustment.as_ref().map(conv_line);
            out.promo_discount = q.promo_discount.as_ref().map(conv_line);
            out.tax = TaxSummary {
                rate: q.tax.rate,
                net_amount: net,
                tax_amount: tax_a,
                gross_amount: gross,
            };
            out.net_total = net;
            out.gross_total = gross;
            out
        };
        let eff_conv = conv_quote(&result.pricing.effective_quote);
        let walk_in_conv = result.pricing.walk_in_base_quote.as_ref().map(conv_quote);
        let savings_net = match &walk_in_conv {
            Some(w) => Some((w.net_total - eff_conv.net_total).rounded()),
            None => result.pricing.savings_net.map(conv),
        };
        let mut out = result;
        out.pricing.effective_quote = eff_conv;
        out.pricing.walk_in_base_quote = walk_in_conv;
        out.pricing.savings_net = savings_net;
        for l in out.localized_breakdown.iter_mut() {
            l.unit_price = conv(l.unit_price);
            l.total = conv(l.total);
        }
        Ok(out)
    }

    pub async fn convert_price_matrix(
        &self,
        matrix: PriceMatrix,
        target_currency: Currency,
    ) -> Result<PriceMatrix, StorefrontError> {
        if matrix.currency == target_currency {
            return Ok(matrix);
        }
        let rate = self.provider.rate(matrix.currency, target_currency).await?;
        let conv = |m: Money| (m * rate).rounded();
        let mut out = matrix;
        out.currency = target_currency;
        for row in out.rows.iter_mut() {
            let q = Decimal::from(row.quantity.value().max(1));
            for c in row.cells.iter_mut() {
                let net = conv(c.net_total);
                let gross = conv(c.gross_total);
                c.net_total = net;
                c.gross_total = gross;
                c.unit_net = Money::new(decimal::div(net.value(), q)).rounded();
                c.unit_gross = Money::new(decimal::div(gross.value(), q)).rounded();
            }
        }
        Ok(out)
    }
}
