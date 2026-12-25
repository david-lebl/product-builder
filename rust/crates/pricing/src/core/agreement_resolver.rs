//! Scala `core/AgreementResolver.scala`: resolves a [`CustomerPriceAgreement`] onto a base [`Pricelist`].

use mp_shared::CategoryId;

use crate::models::*;

/// Every `RateModel` variant receives customer discounts uniformly through [`RateModel::map_money`].
pub(crate) fn resolve(
    base: &Pricelist,
    agreement: &CustomerPriceAgreement,
    category_id: &CategoryId,
) -> Pricelist {
    if agreement.currency != base.currency {
        return base.clone();
    }
    let entries = base
        .entries
        .iter()
        .map(|entry| {
            // One-time setup fees are fixed operational costs and are not percentage-discounted.
            if entry.phase == ChargePhase::OneTimeSetup {
                entry.clone()
            } else {
                adjust_variable_entry(entry, agreement, category_id)
            }
        })
        .collect();
    Pricelist {
        entries,
        volume_curves: agreement
            .custom_volume_curves
            .clone()
            .unwrap_or_else(|| base.volume_curves.clone()),
        minimum_order_net: agreement.minimum_order_override.or(base.minimum_order_net),
        ..base.clone()
    }
}

fn adjust_variable_entry(
    entry: &PriceEntry,
    ag: &CustomerPriceAgreement,
    category_id: &CategoryId,
) -> PriceEntry {
    let discounted = |pct: Option<mp_shared::Percentage>| match pct {
        Some(pct) => PriceEntry {
            rate: entry.rate.map_money(|m| pct.apply_discount(m)),
            ..entry.clone()
        },
        None => entry.clone(),
    };
    let category_or_global = || {
        ag.category_discounts
            .get(category_id)
            .copied()
            .or(ag.global_discount)
    };
    match &entry.target {
        PricingTarget::MaterialRate { material_id, .. } => {
            // Precedence: fixed material rate > material % > category % > global %
            match ag.fixed_material_rates.get(material_id) {
                Some(fixed) => PriceEntry {
                    rate: fixed.clone(),
                    ..entry.clone()
                },
                None => discounted(
                    ag.material_discounts
                        .get(material_id)
                        .copied()
                        .or_else(category_or_global),
                ),
            }
        }
        PricingTarget::FinishRate { finish_id, .. } => {
            // Precedence: finish % > category % > global %
            discounted(
                ag.finish_discounts
                    .get(finish_id)
                    .copied()
                    .or_else(category_or_global),
            )
        }
        // Category % > global % applied uniformly to ink, finish-type, fold, binding, cutting, etc.
        _ => discounted(category_or_global()),
    }
}
