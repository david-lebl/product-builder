//! Shared tax / promo calculation helper (Scala `TotalsCalculator`).

use rust_decimal::Decimal;

use mp_shared::{Money, TaxRate, decimal};

/// Computes `(raw lines net, effective discount, tax total)` when a cart/order-level promo discount applies.
///
/// When all lines share a tax rate, this matches `tax_rate.tax_on_net(discounted_net)` exactly; for mixed tax rates
/// it prorates the discount proportionally across each line's net value.
pub(crate) fn compute_lines_net_and_tax(
    lines_net_and_rate: &[(Money, TaxRate)],
    promo_discount_net: Money,
) -> (Money, Money, Money) {
    let raw_net = lines_net_and_rate
        .iter()
        .map(|(m, _)| *m)
        .sum::<Money>()
        .rounded();
    let eff_discount = promo_discount_net
        .at_most(raw_net)
        .at_least(Money::ZERO)
        .rounded();
    let net_after_disc = (raw_net - eff_discount).rounded();

    let tax_total = if !raw_net.is_positive() || !net_after_disc.is_positive() {
        Money::ZERO
    } else {
        let mut distinct_rates: Vec<TaxRate> = Vec::new();
        for (_, rate) in lines_net_and_rate {
            if !distinct_rates.contains(rate) {
                distinct_rates.push(*rate);
            }
        }
        if let [single] = distinct_rates.as_slice() {
            single.tax_on_net(net_after_disc)
        } else {
            let ratio = decimal::div(net_after_disc.value(), raw_net.value());
            lines_net_and_rate
                .iter()
                .map(|(line_net, rate)| rate.tax_on_net((*line_net * ratio).rounded()))
                .sum::<Money>()
                .rounded()
        }
    };
    (raw_net, eff_discount, tax_total)
}

/// The total weight when every line has one (and there is at least one line), else `None`.
pub(crate) fn aggregate_weight(weights: &[Option<Decimal>]) -> Option<Decimal> {
    if !weights.is_empty() && weights.iter().all(Option::is_some) {
        Some(weights.iter().flatten().copied().sum())
    } else {
        None
    }
}
