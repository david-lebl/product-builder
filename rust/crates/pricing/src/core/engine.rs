//! Scala `core/PricingEngine.scala`: the pure, language-independent pricing, promo-code and margin engine.
//!
//! Calculation pipeline:
//!   1. Component charges (Material, Cutting, Ink, Finishes) — all rounded `HALF_UP`
//!   2. Order-level variable charges (Category, Process, Method, Fold, Binding, VersionChange)
//!   3. Scoped `VolumeCurve` multiplier (most specific scope wins: cat+method > method > cat > global)
//!   4. Manufacturing speed multiplier + dynamic queue/busy-period surge (capped)
//!   5. Deduplicated one-time setup fees (NOT volume-discounted, NOT speed-multiplied)
//!   6. Minimum order floor (net)
//!   7. Promo code discount (validated against constraints)
//!   8. Tax / VAT calculation (`TaxPolicy`)
//!
//! Scala `Validation` (error-accumulating) becomes `Result<A, Vec<PricingError>>` with the same accumulation
//! order (`zipWithPar` = left errors then right errors; `flatMap` short-circuits). Scala `maxBy` / `min` / `max`
//! keep the *first* / receiver element on ties (it matters for the scale that ends up on the wire), which the
//! helpers below reproduce.

use std::cmp::Reverse;
use std::collections::HashSet;
use std::hash::Hash;

use mp_shared::decimal::round_half_up;
use mp_shared::{
    CategoryId, Currency, Instant, ManufacturingSpeed, Money, NonEmptyVec, Percentage,
    PrintingMethodId, Quantity, QuoteId,
};
use rust_decimal::Decimal;

use super::agreement_resolver;
use crate::error::PricingError;
use crate::models::*;

type V<A> = Result<A, Vec<PricingError>>;

fn zip<A, B>(a: V<A>, b: V<B>) -> V<(A, B)> {
    match (a, b) {
        (Ok(a), Ok(b)) => Ok((a, b)),
        (Err(mut e1), Err(e2)) => {
            e1.extend(e2);
            Err(e1)
        }
        (Err(e), _) | (_, Err(e)) => Err(e),
    }
}

fn fail<A>(e: PricingError) -> V<A> {
    Err(vec![e])
}

fn non_empty(errors: Vec<PricingError>) -> NonEmptyVec<PricingError> {
    NonEmptyVec::from_vec(errors).expect("a failed validation has at least one error")
}

/// Scala `BigDecimal.max`: the receiver when equal.
fn sc_max(a: Decimal, b: Decimal) -> Decimal {
    if a >= b { a } else { b }
}

/// Scala `BigDecimal.min`: the receiver when equal.
fn sc_min(a: Decimal, b: Decimal) -> Decimal {
    if a <= b { a } else { b }
}

/// Scala `maxByOption`: the first element with the greatest key.
fn first_max_by<T, K: Ord>(items: impl Iterator<Item = T>, key: impl Fn(&T) -> K) -> Option<T> {
    items.min_by_key(|t| Reverse(key(t)))
}

/// Scala `distinctBy`: keeps the first occurrence.
fn distinct_by<T, K: Eq + Hash>(
    items: impl IntoIterator<Item = T>,
    key: impl Fn(&T) -> K,
) -> Vec<T> {
    let mut seen = HashSet::new();
    items.into_iter().filter(|t| seen.insert(key(t))).collect()
}

fn line(
    kind: ChargeKind,
    component_key: Option<mp_shared::ComponentKey>,
    unit_price: Money,
    quantity: Decimal,
    total: Money,
) -> ChargeLine {
    ChargeLine {
        kind,
        component_key,
        unit_price,
        quantity,
        total,
    }
}

#[allow(clippy::too_many_arguments)]
pub(crate) fn calculate(
    quote_id: &QuoteId,
    subject: &PricingSubject,
    base_pricelist: &Pricelist,
    context: &DynamicPricingContext,
    agreement: Option<&CustomerPriceAgreement>,
    promo_code: Option<&PromoCode>,
    promo_context: Option<&PromoContext>,
    now: Instant,
) -> Result<PriceQuote, NonEmptyVec<PricingError>> {
    let resolved;
    let pricelist = match agreement {
        Some(ag) => {
            resolved = agreement_resolver::resolve(base_pricelist, ag, &subject.category_id);
            &resolved
        }
        None => base_pricelist,
    };
    let primary_method_id = subject
        .components
        .iter()
        .find_map(|c| c.printing_method_id.as_ref());

    let mut quotes_v: V<Vec<ComponentQuote>> = Ok(Vec::new());
    for comp in subject.components.iter() {
        let q = calculate_component(comp, &subject.category_id, subject.quantity, pricelist);
        quotes_v = zip(quotes_v, q).map(|(mut acc, q)| {
            acc.push(q);
            acc
        });
    }
    let component_quotes = quotes_v.and_then(|list| {
        NonEmptyVec::from_vec(list).ok_or_else(|| {
            vec![PricingError::PricelistNotFound {
                currency: pricelist.currency,
            }]
        })
    });
    let component_quotes = component_quotes.map_err(non_empty)?;

    let order_charges = compute_order_variable_charges(subject, primary_method_id, pricelist);

    let components_net = component_quotes
        .iter()
        .map(ComponentQuote::total_net)
        .reduce(|a, b| a + b)
        .expect("non-empty");
    let charges_net = order_charges
        .iter()
        .fold(Money::ZERO, |acc, l| acc + l.total);
    let variable_subtotal_net = (components_net + charges_net).rounded();

    let volume_multiplier =
        resolve_volume_multiplier(subject, &component_quotes, primary_method_id, pricelist);
    let discounted_subtotal_net = (variable_subtotal_net * volume_multiplier).rounded();

    let (speed_adjustment, after_speed_net) =
        compute_speed_adjustment(subject.speed, pricelist, context, discounted_subtotal_net);

    let setup_fees = collect_setup_fees(subject, primary_method_id, pricelist);
    let total_setup_net = setup_fees
        .iter()
        .fold(Money::ZERO, |acc, l| acc + l.total)
        .rounded();
    let billable_net = (after_speed_net + total_setup_net).rounded();

    let (after_floor_net, minimum_adjustment) = match pricelist.minimum_order_net {
        Some(floor) if billable_net < floor => {
            let delta = (floor - billable_net).rounded();
            let l = line(
                ChargeKind::MinimumOrderAdjustment {
                    floor_net: floor,
                    calculated_net: billable_net,
                },
                None,
                delta,
                Decimal::ONE,
                delta,
            );
            (floor.rounded(), Some(l))
        }
        _ => (billable_net, None),
    };

    let (promo_line, final_net) = match promo_code {
        None => (None, after_floor_net),
        Some(code) => {
            let ctx = promo_context
                .cloned()
                .unwrap_or_else(|| PromoContext::at(now));
            apply_promo_code(
                code,
                &subject.category_id,
                after_floor_net,
                pricelist.currency,
                &ctx,
            )
            .map_err(non_empty)?
        }
    };

    let vat_rate = pricelist.tax_policy.rate_for(&subject.category_id);
    let tax_amount = vat_rate.tax_on_net(final_net);
    let gross = (final_net + tax_amount).rounded();

    Ok(PriceQuote {
        quote_id: quote_id.clone(),
        pricelist_id: pricelist.id.clone(),
        pricelist_version: pricelist.version.clone(),
        currency: pricelist.currency,
        quantity: subject.quantity,
        version_count: subject.version_count,
        component_quotes,
        order_charges,
        variable_subtotal_net,
        volume_multiplier,
        discounted_subtotal_net,
        speed_adjustment,
        setup_fees,
        minimum_adjustment,
        promo_discount: promo_line,
        tax: TaxSummary {
            rate: vat_rate,
            net_amount: final_net,
            tax_amount,
            gross_amount: gross,
        },
        net_total: final_net,
        gross_total: gross,
        calculated_at: now,
    })
}

fn calculate_component(
    comp: &PricingComponent,
    category_id: &CategoryId,
    order_qty: Quantity,
    pricelist: &Pricelist,
) -> V<ComponentQuote> {
    let pm = comp.printing_method_id.as_ref();
    let variable = ChargePhase::VariableDiscountable;

    // Material rate: prefer exact stockFormatId match, fall back to material-wide rate
    let material_entry = comp
        .stock_format_id
        .as_ref()
        .and_then(|sf| {
            find_entry(
                pricelist,
                &PricingTarget::MaterialRate {
                    material_id: comp.material_id.clone(),
                    stock_format_id: Some(sf.clone()),
                },
                variable,
                category_id,
                pm,
            )
        })
        .or_else(|| {
            find_entry(
                pricelist,
                &PricingTarget::MaterialRate {
                    material_id: comp.material_id.clone(),
                    stock_format_id: None,
                },
                variable,
                category_id,
                pm,
            )
        });

    let material_line_v: V<ChargeLine> = match material_entry {
        None => fail(PricingError::MissingMaterialRate {
            material_id: comp.material_id.clone(),
            component_key: comp.key.clone(),
        }),
        Some(entry) => evaluate_rate(
            &entry.rate,
            &entry.target,
            ChargeKind::MaterialCharge {
                material_id: comp.material_id.clone(),
                stock_format_id: comp.stock_format_id.clone(),
            },
            comp,
            order_qty,
            1,
            None,
            None,
        ),
    };

    let cutting_line = if comp.sheets_used > 0 && comp.guillotine_cuts_per_sheet > 0 {
        find_entry(
            pricelist,
            &PricingTarget::GuillotineCutting {},
            variable,
            category_id,
            pm,
        )
        .map(|entry| {
            let cost_per_cut = match &entry.rate {
                RateModel::PerUnit { rate } => *rate,
                RateModel::PerSheet { rate } => *rate,
                RateModel::FlatFee { amount } => *amount,
                _ => Money::ZERO,
            };
            let cost_per_sheet = (cost_per_cut * comp.guillotine_cuts_per_sheet).rounded();
            let total = (cost_per_sheet * comp.sheets_used).rounded();
            line(
                ChargeKind::CuttingCharge {
                    cuts_per_sheet: comp.guillotine_cuts_per_sheet,
                },
                Some(comp.key.clone()),
                cost_per_sheet,
                Decimal::from(comp.sheets_used),
                total,
            )
        })
    } else {
        None
    };

    let ink_line_v: V<Option<ChargeLine>> = match (&comp.printing_method_id, &comp.ink_key) {
        (Some(pm_id), Some(ink_key)) => match find_entry(
            pricelist,
            &PricingTarget::InkRate {
                printing_method_id: pm_id.clone(),
                ink_key: ink_key.clone(),
            },
            variable,
            category_id,
            Some(pm_id),
        ) {
            None => Ok(None),
            Some(entry) => evaluate_rate(
                &entry.rate,
                &entry.target,
                ChargeKind::InkCharge {
                    printing_method_id: pm_id.clone(),
                    ink_key: ink_key.clone(),
                },
                comp,
                order_qty,
                1,
                None,
                None,
            )
            .map(Some),
        },
        _ => Ok(None),
    };

    let mut finish_lines_v: V<Vec<ChargeLine>> = Ok(Vec::new());
    for fin in &comp.finishes {
        let by_id = |sides: bool| {
            find_entry(
                pricelist,
                &PricingTarget::FinishRate {
                    finish_id: fin.finish_id.clone(),
                    multiply_by_sides: sides,
                },
                variable,
                category_id,
                pm,
            )
        };
        let by_type = |sides: bool| {
            find_entry(
                pricelist,
                &PricingTarget::FinishTypeRate {
                    finish_type_key: fin.finish_type_key.clone(),
                    multiply_by_sides: sides,
                },
                variable,
                category_id,
                pm,
            )
        };
        let entry = by_id(true)
            .or_else(|| by_id(false))
            .or_else(|| by_type(true))
            .or_else(|| by_type(false));
        let fin_line_v: V<Option<ChargeLine>> = match entry {
            None => Ok(None),
            Some(entry) => {
                let mult_by_sides = match &entry.target {
                    PricingTarget::FinishRate {
                        multiply_by_sides, ..
                    } => *multiply_by_sides,
                    PricingTarget::FinishTypeRate {
                        multiply_by_sides, ..
                    } => *multiply_by_sides,
                    _ => false,
                };
                let side_mult = if mult_by_sides {
                    fin.side_multiplier
                } else {
                    1
                };
                evaluate_rate(
                    &entry.rate,
                    &entry.target,
                    ChargeKind::FinishCharge {
                        finish_id: fin.finish_id.clone(),
                        finish_type_key: fin.finish_type_key.clone(),
                    },
                    comp,
                    order_qty,
                    side_mult,
                    fin.discrete_param,
                    fin.linear_meters,
                )
                .map(Some)
            }
        };
        finish_lines_v = zip(finish_lines_v, fin_line_v).map(|(mut acc, opt)| {
            acc.extend(opt);
            acc
        });
    }

    zip(zip(material_line_v, ink_line_v), finish_lines_v).map(
        |((material_line, ink_line), finish_lines)| ComponentQuote {
            key: comp.key.clone(),
            material_line,
            cutting_line,
            ink_line,
            finish_lines,
            sheets_used: comp.sheets_used,
        },
    )
}

/// Evaluates ANY `RateModel` — the billing unit is driven by the rate itself, not by the material.
#[allow(clippy::too_many_arguments)]
fn evaluate_rate(
    rate: &RateModel,
    target: &PricingTarget,
    kind: ChargeKind,
    comp: &PricingComponent,
    order_qty: Quantity,
    side_multiplier: i32,
    discrete_param: Option<i32>,
    linear_meters: Option<Decimal>,
) -> V<ChargeLine> {
    let side_mult = Decimal::from(side_multiplier);
    let key = Some(comp.key.clone());
    match rate {
        RateModel::PerUnit { rate } => {
            let qty = Decimal::from(comp.total_flat_units);
            let unit = (*rate * side_mult).rounded();
            let total = (unit * qty).rounded();
            Ok(line(kind, key, unit, qty, total))
        }
        RateModel::PerSheet { rate } => {
            let sheets = if comp.sheets_used > 0 {
                comp.sheets_used
            } else {
                comp.total_flat_units
            };
            let unit = (*rate * side_mult).rounded();
            let total = (unit * Decimal::from(sheets)).rounded();
            Ok(line(kind, key, unit, Decimal::from(sheets), total))
        }
        RateModel::PerSqMeter {
            rate,
            min_billable_area,
        } => {
            let raw_total_area =
                comp.area_per_unit_sq_m.value() * Decimal::from(comp.total_flat_units);
            let billable_area = match min_billable_area {
                Some(min_a) => sc_max(raw_total_area, min_a.value()),
                None => raw_total_area,
            };
            let effective_rate = (*rate * side_mult).rounded();
            let total = (effective_rate * billable_area).rounded();
            Ok(line(kind, key, effective_rate, billable_area, total))
        }
        RateModel::TieredArea { tiers, basis } => {
            let total_area = comp.area_per_unit_sq_m * comp.total_flat_units;
            let lookup_area = match basis {
                AreaTierBasis::PerItemArea => comp.area_per_unit_sq_m,
                AreaTierBasis::TotalJobArea => total_area,
            };
            let selected = first_max_by(tiers.iter().filter(|t| t.min_area <= lookup_area), |t| {
                t.min_area
            });
            match selected {
                None => fail(PricingError::NoMatchingAreaTier {
                    material_id: comp.material_id.clone(),
                    area_sq_m: lookup_area,
                }),
                Some(tier) => {
                    let effective_rate = (tier.rate_per_sq_m * side_mult).rounded();
                    let total = (effective_rate * total_area.value()).rounded();
                    Ok(line(kind, key, effective_rate, total_area.value(), total))
                }
            }
        }
        RateModel::PerLinearMeter { rate } => match linear_meters {
            None => fail(PricingError::MissingLinearLength {
                target: target.clone(),
                component_key: comp.key.clone(),
            }),
            Some(meters) => {
                let total_meters = meters * Decimal::from(order_qty.value());
                let unit_rate = (*rate * side_mult).rounded();
                let total = (unit_rate * total_meters).rounded();
                Ok(line(kind, key, unit_rate, total_meters, total))
            }
        },
        RateModel::PerPerimeterMeter { rate } => {
            let total_perimeter = comp.perimeter_per_unit_m * Decimal::from(comp.total_flat_units);
            let unit_rate = (*rate * side_mult).rounded();
            let total = (unit_rate * total_perimeter).rounded();
            Ok(line(kind, key, unit_rate, total_perimeter, total))
        }
        RateModel::ByDiscreteParam {
            rates,
            scale_by_area,
        } => match discrete_param {
            None => fail(PricingError::MissingDiscreteParam {
                target: target.clone(),
                component_key: comp.key.clone(),
            }),
            Some(pv) => match rates.get(&pv) {
                None => fail(PricingError::MissingDiscreteRate {
                    target: target.clone(),
                    param_value: pv,
                }),
                Some(base_rate) => {
                    let effective_rate = (*base_rate * side_mult).rounded();
                    if *scale_by_area {
                        let total_area =
                            comp.area_per_unit_sq_m.value() * Decimal::from(order_qty.value());
                        let total = (effective_rate * total_area).rounded();
                        Ok(line(kind, key, effective_rate, total_area, total))
                    } else {
                        let qty = Decimal::from(order_qty.value());
                        let total = (effective_rate * qty).rounded();
                        Ok(line(kind, key, effective_rate, qty, total))
                    }
                }
            },
        },
        RateModel::FlatFee { amount } => {
            let rounded = (*amount * side_mult).rounded();
            Ok(line(kind, key, rounded, Decimal::ONE, rounded))
        }
    }
}

fn compute_order_variable_charges(
    subject: &PricingSubject,
    primary_method_id: Option<&PrintingMethodId>,
    pricelist: &Pricelist,
) -> Vec<ChargeLine> {
    let qty = Decimal::from(subject.quantity.value());
    let cat = &subject.category_id;
    let variable = ChargePhase::VariableDiscountable;
    let find =
        |target: PricingTarget| find_entry(pricelist, &target, variable, cat, primary_method_id);

    let mut lines = Vec::new();
    let process_keys = distinct_by(
        subject
            .components
            .iter()
            .filter_map(|c| c.printing_process_key.clone()),
        |k| k.clone(),
    );
    for proc_key in process_keys {
        if let Some(e) = find(PricingTarget::PrintingProcessRate {
            process_key: proc_key.clone(),
        }) {
            lines.push(eval_simple_order_rate(
                &e.rate,
                ChargeKind::PrintingProcessCharge {
                    process_key: proc_key,
                },
                qty,
            ));
        }
    }
    if let Some(e) = find(PricingTarget::CategoryRate {
        category_id: cat.clone(),
    }) {
        lines.push(eval_simple_order_rate(
            &e.rate,
            ChargeKind::CategoryCharge {
                category_id: cat.clone(),
            },
            qty,
        ));
    }
    if let Some(fk) = &subject.fold_key
        && let Some(e) = find(PricingTarget::FoldRate {
            fold_key: fk.clone(),
        })
    {
        lines.push(eval_simple_order_rate(
            &e.rate,
            ChargeKind::FoldCharge {
                fold_key: fk.clone(),
            },
            qty,
        ));
    }
    if let Some(bk) = &subject.binding_key
        && let Some(e) = find(PricingTarget::BindingRate {
            binding_key: bk.clone(),
        })
    {
        lines.push(eval_simple_order_rate(
            &e.rate,
            ChargeKind::BindingCharge {
                binding_key: bk.clone(),
            },
            qty,
        ));
    }
    let extra_versions = subject.version_count.extra_versions();
    if extra_versions > 0
        && let Some(e) = find(PricingTarget::VersionChange {})
    {
        lines.push(eval_simple_order_rate(
            &e.rate,
            ChargeKind::VersionChangeCharge { extra_versions },
            Decimal::from(extra_versions),
        ));
    }
    lines
}

fn eval_simple_order_rate(rate: &RateModel, kind: ChargeKind, qty: Decimal) -> ChargeLine {
    match rate {
        RateModel::FlatFee { amount } => {
            line(kind, None, amount.rounded(), Decimal::ONE, amount.rounded())
        }
        RateModel::PerUnit { rate } | RateModel::PerSheet { rate } => {
            line(kind, None, rate.rounded(), qty, (*rate * qty).rounded())
        }
        _ => line(kind, None, Money::ZERO, qty, Money::ZERO),
    }
}

fn resolve_volume_multiplier(
    subject: &PricingSubject,
    component_quotes: &NonEmptyVec<ComponentQuote>,
    primary_method_id: Option<&PrintingMethodId>,
    pricelist: &Pricelist,
) -> Decimal {
    let total_sheets: i32 = component_quotes.iter().map(|q| q.sheets_used).sum();
    let total_area = subject
        .components
        .iter()
        .map(|c| c.area_per_unit_sq_m.value() * Decimal::from(c.total_flat_units))
        .fold(Decimal::ZERO, |a, b| a + b);

    let basis_priority = |b: VolumeBasis| match b {
        VolumeBasis::TotalPressSheets => 2,
        VolumeBasis::TotalAreaSqM => 1,
        VolumeBasis::FinishedUnits => 0,
    };
    // Prefer highest scope specificity, then TotalPressSheets > TotalAreaSqM > FinishedUnits (first on ties).
    let best_curve = pricelist
        .volume_curves
        .iter()
        .filter(|c| c.scope.matches(&subject.category_id, primary_method_id))
        .filter(|c| match c.basis {
            VolumeBasis::TotalPressSheets => total_sheets > 0,
            VolumeBasis::TotalAreaSqM => total_area > Decimal::ZERO,
            VolumeBasis::FinishedUnits => true,
        })
        .min_by_key(|c| (-c.scope.specificity(), -basis_priority(c.basis)));

    best_curve
        .and_then(|curve| {
            let metric = match curve.basis {
                VolumeBasis::TotalPressSheets => Decimal::from(total_sheets),
                VolumeBasis::TotalAreaSqM => total_area,
                VolumeBasis::FinishedUnits => Decimal::from(subject.quantity.value()),
            };
            first_max_by(curve.tiers.iter().filter(|t| t.matches(metric)), |t| {
                t.min_threshold
            })
            .map(|t| t.multiplier)
        })
        .unwrap_or(Decimal::ONE)
}

pub(crate) fn speed_multiplier_summary(
    speed: ManufacturingSpeed,
    pricelist: &Pricelist,
    context: &DynamicPricingContext,
) -> SpeedMultiplierSummary {
    match pricelist.speed_policies.get(&speed) {
        None => SpeedMultiplierSummary {
            speed,
            base_multiplier: Decimal::ONE,
            effective_multiplier: Decimal::ONE,
            surcharge_percent: Decimal::ZERO,
        },
        Some(policy) => {
            let queue_add = if !policy.subject_to_surge {
                Decimal::ZERO
            } else {
                policy
                    .queue_thresholds
                    .iter()
                    .filter(|t| t.min_utilisation <= context.global_utilisation)
                    .fold(Decimal::ZERO, |acc, t| acc + t.additional_multiplier)
            };
            let busy_add = if !policy.subject_to_surge {
                Decimal::ZERO
            } else {
                context
                    .busy_periods
                    .iter()
                    .fold(Decimal::ZERO, |acc, b| acc + b.additional_multiplier)
            };
            let raw_mult = policy.base_multiplier + queue_add + busy_add;
            let eff_mult = if policy.subject_to_surge {
                sc_min(raw_mult, context.express_multiplier_cap)
            } else {
                policy.base_multiplier
            };
            let pct = round_half_up((eff_mult - Decimal::ONE) * Decimal::ONE_HUNDRED, 0);
            SpeedMultiplierSummary {
                speed,
                base_multiplier: policy.base_multiplier,
                effective_multiplier: eff_mult,
                surcharge_percent: pct,
            }
        }
    }
}

fn compute_speed_adjustment(
    speed: ManufacturingSpeed,
    pricelist: &Pricelist,
    context: &DynamicPricingContext,
    discounted_subtotal_net: Money,
) -> (Option<ChargeLine>, Money) {
    let eff_mult = speed_multiplier_summary(speed, pricelist, context).effective_multiplier;
    if eff_mult == Decimal::ONE {
        (None, discounted_subtotal_net)
    } else {
        let after_speed = (discounted_subtotal_net * eff_mult).rounded();
        let delta = (after_speed - discounted_subtotal_net).rounded();
        let l = line(
            ChargeKind::SpeedAdjustment {
                speed,
                effective_multiplier: eff_mult,
            },
            None,
            delta,
            Decimal::ONE,
            delta,
        );
        (Some(l), after_speed)
    }
}

fn collect_setup_fees(
    subject: &PricingSubject,
    primary_method_id: Option<&PrintingMethodId>,
    pricelist: &Pricelist,
) -> Vec<ChargeLine> {
    let cat = &subject.category_id;
    let setup = ChargePhase::OneTimeSetup;
    let find =
        |target: PricingTarget| find_entry(pricelist, &target, setup, cat, primary_method_id);
    let setup_line = |e: &PriceEntry| {
        let amt = extract_flat(&e.rate);
        line(
            ChargeKind::SetupFee {
                target: e.target.clone(),
            },
            None,
            amt,
            Decimal::ONE,
            amt,
        )
    };

    let all_finishes: Vec<&PricingFinish> = subject
        .components
        .iter()
        .flat_map(|c| c.finishes.iter())
        .collect();
    let distinct_by_id = distinct_by(all_finishes, |f| f.finish_id.clone());

    let mut lines = Vec::new();
    let mut covered_types: HashSet<&str> = HashSet::new();
    for fin in &distinct_by_id {
        let by_id = |sides: bool| {
            find(PricingTarget::FinishRate {
                finish_id: fin.finish_id.clone(),
                multiply_by_sides: sides,
            })
        };
        if let Some(e) = by_id(false).or_else(|| by_id(true)) {
            lines.push(setup_line(e));
            covered_types.insert(&fin.finish_type_key);
        }
    }

    let by_type_candidates: Vec<&PricingFinish> =
        distinct_by(distinct_by_id.iter().copied(), |f| {
            f.finish_type_key.clone()
        })
        .into_iter()
        .filter(|f| !covered_types.contains(f.finish_type_key.as_str()))
        .collect();
    for fin in by_type_candidates {
        let by_type = |sides: bool| {
            find(PricingTarget::FinishTypeRate {
                finish_type_key: fin.finish_type_key.clone(),
                multiply_by_sides: sides,
            })
        };
        if let Some(e) = by_type(false).or_else(|| by_type(true)) {
            lines.push(setup_line(e));
        }
    }

    let method_ids = distinct_by(
        subject
            .components
            .iter()
            .filter_map(|c| c.printing_method_id.clone()),
        |id| id.clone(),
    );
    for pm_id in method_ids {
        if let Some(e) = find_entry(
            pricelist,
            &PricingTarget::PrintingMethodRate {
                printing_method_id: pm_id.clone(),
            },
            setup,
            cat,
            Some(&pm_id),
        ) {
            lines.push(setup_line(e));
        }
    }

    if let Some(fk) = &subject.fold_key
        && let Some(e) = find(PricingTarget::FoldRate {
            fold_key: fk.clone(),
        })
    {
        lines.push(setup_line(e));
    }
    if let Some(bk) = &subject.binding_key
        && let Some(e) = find(PricingTarget::BindingRate {
            binding_key: bk.clone(),
        })
    {
        lines.push(setup_line(e));
    }

    let extra_versions = subject.version_count.extra_versions();
    if extra_versions > 0
        && let Some(e) = find(PricingTarget::VersionChange {})
    {
        let extra = Decimal::from(extra_versions);
        let unit = extract_flat(&e.rate);
        let total = (unit * extra).rounded();
        lines.push(line(
            ChargeKind::VersionChangeCharge { extra_versions },
            None,
            unit,
            extra,
            total,
        ));
    }
    lines
}

/// Validates and evaluates a promo code against a single-item or multi-item cart net total.
pub(crate) fn evaluate_promo<'a>(
    promo: &PromoCode,
    category_ids: impl IntoIterator<Item = &'a CategoryId> + Clone,
    net_before_promo: Money,
    currency: Currency,
    ctx: &PromoContext,
) -> V<PromoEvaluation> {
    let code_str = promo.code.value().to_string();
    let c = &promo.constraints;
    let mut errors = Vec::new();

    if !promo.is_active {
        errors.push(PricingError::PromoCodeInactive {
            code: code_str.clone(),
        });
    }
    let after_start = c.valid_from.is_none_or(|f| ctx.now >= f);
    let before_end = c.valid_until.is_none_or(|u| ctx.now <= u);
    if !(after_start && before_end) {
        errors.push(PricingError::PromoCodeExpired {
            code: code_str.clone(),
        });
    }
    if !c.max_uses.is_none_or(|m| c.current_uses < m) {
        errors.push(PricingError::PromoCodeUsageLimitReached {
            code: code_str.clone(),
        });
    }
    if !c
        .minimum_order_net
        .is_none_or(|min| net_before_promo >= min)
    {
        errors.push(PricingError::PromoCodeNotEligible {
            code: code_str.clone(),
            reason: "Order net total below minimum".to_string(),
        });
    }
    if !(c.allowed_categories.is_empty()
        || category_ids
            .clone()
            .into_iter()
            .any(|id| c.allowed_categories.contains(id)))
    {
        let names = distinct_by(category_ids.into_iter().map(|id| id.value()), |v| *v);
        errors.push(PricingError::PromoCodeNotEligible {
            code: code_str.clone(),
            reason: format!("Categories '{}' not eligible", names.join(", ")),
        });
    }
    if !(c.allowed_segments.is_empty()
        || ctx
            .customer_segment
            .is_some_and(|s| c.allowed_segments.contains(&s)))
    {
        errors.push(PricingError::PromoCodeNotEligible {
            code: code_str.clone(),
            reason: "Customer segment not eligible".to_string(),
        });
    }
    if !(c.allowed_customer_ids.is_empty()
        || ctx
            .customer_id
            .as_ref()
            .is_some_and(|id| c.allowed_customer_ids.contains(id)))
    {
        errors.push(PricingError::PromoCodeNotEligible {
            code: code_str.clone(),
            reason: "Customer not eligible".to_string(),
        });
    }
    if !errors.is_empty() {
        return Err(errors);
    }

    let evaluation = |discount_net: Money, free_delivery: bool| PromoEvaluation {
        code_id: promo.id.clone(),
        code: promo.code.clone(),
        benefit: promo.benefit.clone(),
        discount_net,
        free_delivery,
    };
    match &promo.benefit {
        PromoBenefit::PercentageOff { percent } => {
            let discount = percent
                .of(net_before_promo)
                .at_most(net_before_promo)
                .rounded();
            Ok(evaluation(discount, false))
        }
        PromoBenefit::FixedAmountOff { amount } => {
            if amount.currency != currency {
                fail(PricingError::CurrencyMismatch {
                    expected: currency,
                    actual: amount.currency,
                })
            } else {
                let discount = amount.amount.at_most(net_before_promo).rounded();
                Ok(evaluation(discount, false))
            }
        }
        PromoBenefit::FreeDelivery {} => Ok(evaluation(Money::ZERO, true)),
    }
}

fn apply_promo_code(
    promo: &PromoCode,
    category_id: &CategoryId,
    net_before_promo: Money,
    currency: Currency,
    ctx: &PromoContext,
) -> V<(Option<ChargeLine>, Money)> {
    evaluate_promo(
        promo,
        std::iter::once(category_id),
        net_before_promo,
        currency,
        ctx,
    )
    .map(|eval| {
        if eval.discount_net.is_positive() {
            let l = line(
                ChargeKind::PromoDiscount {
                    code_id: eval.code_id.clone(),
                    code: eval.code.value().to_string(),
                },
                None,
                -eval.discount_net,
                Decimal::ONE,
                -eval.discount_net,
            );
            (Some(l), (net_before_promo - eval.discount_net).rounded())
        } else {
            (None, net_before_promo)
        }
    })
}

/// Calculates production cost & compares it against the net selling price of a quote.
pub(crate) fn analyze_margin(
    subject: &PricingSubject,
    quote: &PriceQuote,
    cost_sheet: &ProductionCostSheet,
    low_margin_threshold: Percentage,
) -> V<MarginAnalysis> {
    if cost_sheet.currency != quote.currency {
        return fail(PricingError::CurrencyMismatch {
            expected: quote.currency,
            actual: cost_sheet.currency,
        });
    }
    let mut direct_cost = Money::ZERO;
    for comp in subject.components.iter() {
        let mat_cost = cost_sheet
            .entries
            .iter()
            .find_map(|e| match &e.target {
                PricingTarget::MaterialRate { material_id, .. }
                    if *material_id == comp.material_id =>
                {
                    Some(&e.rate)
                }
                _ => None,
            })
            .and_then(|r| {
                evaluate_rate(
                    r,
                    &PricingTarget::MaterialRate {
                        material_id: comp.material_id.clone(),
                        stock_format_id: None,
                    },
                    ChargeKind::MaterialCharge {
                        material_id: comp.material_id.clone(),
                        stock_format_id: None,
                    },
                    comp,
                    subject.quantity,
                    1,
                    None,
                    None,
                )
                .ok()
            })
            .map(|l| l.total)
            .unwrap_or(Money::ZERO);

        let mut fin_cost = Money::ZERO;
        for fin in &comp.finishes {
            let fc = cost_sheet
                .entries
                .iter()
                .find_map(|e| match &e.target {
                    PricingTarget::FinishRate { finish_id, .. } if *finish_id == fin.finish_id => {
                        Some(&e.rate)
                    }
                    _ => None,
                })
                .and_then(|r| {
                    evaluate_rate(
                        r,
                        &PricingTarget::FinishRate {
                            finish_id: fin.finish_id.clone(),
                            multiply_by_sides: false,
                        },
                        ChargeKind::FinishCharge {
                            finish_id: fin.finish_id.clone(),
                            finish_type_key: fin.finish_type_key.clone(),
                        },
                        comp,
                        subject.quantity,
                        fin.side_multiplier,
                        fin.discrete_param,
                        fin.linear_meters,
                    )
                    .ok()
                })
                .map(|l| l.total)
                .unwrap_or(Money::ZERO);
            fin_cost += fc;
        }
        direct_cost = direct_cost + mat_cost + fin_cost;
    }

    let prod_cost = (direct_cost * cost_sheet.overhead_factor).rounded();
    let selling = quote.net_total;
    let margin_net = (selling - prod_cost).rounded();
    let margin_pct = if prod_cost.is_positive() {
        round_half_up(
            mp_shared::decimal::div(margin_net.value(), prod_cost.value()) * Decimal::ONE_HUNDRED,
            2,
        )
    } else {
        Decimal::ONE_HUNDRED
    };
    let is_below_cost = selling < prod_cost;

    let warnings = if is_below_cost {
        vec![MarginWarning::BelowProductionCost {
            shortfall: (prod_cost - selling).rounded(),
        }]
    } else if margin_pct < low_margin_threshold.value() {
        vec![MarginWarning::LowMargin {
            actual_percent: Percentage::unchecked(sc_min(
                sc_max(margin_pct, Decimal::ZERO),
                Decimal::ONE_HUNDRED,
            )),
            threshold_percent: low_margin_threshold,
        }]
    } else {
        Vec::new()
    };

    Ok(MarginAnalysis {
        production_cost_net: prod_cost,
        selling_price_net: selling,
        margin_net,
        margin_percent: margin_pct,
        is_below_cost,
        warnings,
    })
}

fn find_entry<'a>(
    pricelist: &'a Pricelist,
    target: &PricingTarget,
    phase: ChargePhase,
    category_id: &CategoryId,
    printing_method_id: Option<&PrintingMethodId>,
) -> Option<&'a PriceEntry> {
    first_max_by(
        pricelist.entries.iter().filter(|e| {
            e.phase == phase
                && e.target == *target
                && e.scope.matches(category_id, printing_method_id)
        }),
        |e| e.scope.specificity(),
    )
}

fn extract_flat(rate: &RateModel) -> Money {
    match rate {
        RateModel::FlatFee { amount } => amount.rounded(),
        RateModel::PerUnit { rate } | RateModel::PerSheet { rate } => rate.rounded(),
        _ => Money::ZERO,
    }
}
