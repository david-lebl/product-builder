//! Pure geometry, imposition, and weight engine (Scala `GeometryResolver.scala`).
//!
//! Computes flat vs finished size, units per product, optimal sheet/roll imposition, and physical weight ONCE per
//! configured product.

use mp_shared::decimal::{div, round_half_up};
use mp_shared::{ComponentKey, Dimension2D, Grams, NonEmptyVec, NonNegativeMm, Quantity};
use rust_decimal::Decimal;
use rust_decimal::prelude::ToPrimitive;

use crate::core::Validated;
use crate::{
    BindingMethod, CatalogError, ComponentGeometry, ComponentWeight, ConfiguredComponent,
    ImpositionResult, Material, MaterialWeight, MediaFormat, ProductDimensions, ProductSpecs,
    WeightSummary,
};

pub(crate) fn resolve_component_geometry(
    key: &ComponentKey,
    material: &Material,
    printable: bool,
    specs: &ProductSpecs,
) -> Validated<ComponentGeometry> {
    let finished_size = specs.dimensions.finished_bounding_box();
    let flat_size = derive_flat_size(key, printable, specs);
    let units_per_product = derive_units_per_product(key, printable, specs);
    let total_flat_units = units_per_product.wrapping_mul(specs.quantity.value());

    compute_imposition(key, material, &flat_size, total_flat_units, specs.bleed).map(|imp| {
        ComponentGeometry {
            finished_size,
            flat_size,
            units_per_product,
            total_flat_units,
            area_per_unit_sq_m: flat_size.area_sq_m(),
            perimeter_per_unit_m: flat_size.perimeter_meters(),
            imposition: imp,
        }
    })
}

/// The unfolded flat sheet size of a component: non-printable blanks keep their finished bounding box, folded
/// products unfold along `fold_type.panel_layout()`, saddle-stitch cover & body sheets are spreads (2× width).
pub(crate) fn derive_flat_size(
    key: &ComponentKey,
    printable: bool,
    specs: &ProductSpecs,
) -> Dimension2D {
    if !printable {
        return specs.dimensions.finished_bounding_box();
    }
    match &specs.dimensions {
        ProductDimensions::Folded2D {
            finished_size,
            fold_type,
        } => {
            let (cols, rows) = fold_type.panel_layout();
            Dimension2D::new(finished_size.width * cols, finished_size.height * rows)
        }
        other => {
            let base = other.finished_bounding_box();
            let is_saddle_stitch_spread = specs
                .binding
                .as_ref()
                .is_some_and(|b| b.method == BindingMethod::SaddleStitch)
                && (*key == ComponentKey::cover() || *key == ComponentKey::body());
            if is_saddle_stitch_spread {
                Dimension2D::new(base.width * 2, base.height)
            } else {
                base
            }
        }
    }
}

/// How many flat sheets/units of this component one finished product needs.
pub(crate) fn derive_units_per_product(
    key: &ComponentKey,
    printable: bool,
    specs: &ProductSpecs,
) -> i32 {
    if !printable || *key != ComponentKey::body() {
        return 1;
    }
    match &specs.binding {
        None => 1,
        Some(b) => {
            let cover_pages = if b.self_cover {
                0
            } else {
                match b.method {
                    BindingMethod::SaddleStitch
                    | BindingMethod::PerfectBinding
                    | BindingMethod::CaseBinding => 4,
                    BindingMethod::SpiralBinding | BindingMethod::WireOBinding => 2,
                }
            };
            let body_pages = (b.total_pages - cover_pages).max(0);
            let pages_per_sheet = match b.method {
                BindingMethod::SaddleStitch => 4,
                _ => 2,
            };
            ceil_div(body_pages, pages_per_sheet).max(1)
        }
    }
}

/// Scala `math.ceil(a.toDouble / b).toInt`.
fn ceil_div(a: i32, b: i32) -> i32 {
    (a as f64 / b as f64).ceil() as i32
}

/// Scala `BigDecimal.toBigInt.toInt` of a quotient (truncation toward zero).
fn trunc_quotient(a: Decimal, b: Decimal) -> i32 {
    div(a, b).trunc().to_i32().unwrap_or(i32::MAX)
}

/// Picks the best stock format on `material` (minimizing press sheets or fitting roll width).
pub(crate) fn compute_imposition(
    key: &ComponentKey,
    material: &Material,
    flat_size: &Dimension2D,
    total_flat_units: i32,
    bleed_override: Option<NonNegativeMm>,
) -> Validated<ImpositionResult> {
    let exceeds = || {
        vec![CatalogError::FlatSizeExceedsAllStockFormats {
            key: key.clone(),
            material_id: material.id.clone(),
            flat_size: *flat_size,
        }]
    };

    let sheets: Vec<_> = material
        .stock_formats
        .iter()
        .filter_map(|f| match f {
            MediaFormat::SheetStock {
                format_id,
                sheet_size,
                default_bleed,
                default_gutter,
            } => Some((format_id, sheet_size, *default_bleed, *default_gutter)),
            _ => None,
        })
        .collect();

    if !sheets.is_empty() {
        let mut best: Option<ImpositionResult> = None;
        let mut best_key: Option<(i32, Decimal)> = None;
        for (format_id, sheet_size, default_bleed, gutter) in sheets {
            let bleed = bleed_override.unwrap_or(default_bleed);
            let pps = nest_on_sheet(sheet_size, flat_size, bleed, gutter);
            if pps <= 0 {
                continue;
            }
            let sheets_needed = ceil_div(total_flat_units, pps);
            let used_area = flat_size.area_sq_m().value() * Decimal::from(pps);
            let sheet_area = sheet_size.area_sq_m().value();
            let waste_ratio = if sheet_area > Decimal::ZERO {
                let raw = Decimal::ONE - div(used_area, sheet_area);
                round_half_up(
                    if raw >= Decimal::ZERO {
                        raw
                    } else {
                        Decimal::ZERO
                    },
                    4,
                )
            } else {
                Decimal::ZERO
            };
            // Scala `minByOption((sheetsNeeded, wasteRatio))`: the first minimum wins.
            let candidate_key = (sheets_needed, waste_ratio);
            if best_key.is_none_or(|k| candidate_key < k) {
                best_key = Some(candidate_key);
                best = Some(ImpositionResult::SheetImposition {
                    stock_format_id: format_id.clone(),
                    sheet_size: *sheet_size,
                    pieces_per_sheet: pps,
                    sheets_needed,
                    guillotine_cuts_per_sheet: (pps - 1).max(0),
                    waste_ratio,
                });
            }
        }
        return best.ok_or_else(exceeds);
    }

    let rolls: Vec<_> = material
        .stock_formats
        .iter()
        .filter_map(|f| match f {
            MediaFormat::RollStock {
                format_id,
                roll_width,
                printable_width,
                ..
            } => Some((format_id, *roll_width, *printable_width)),
            _ => None,
        })
        .collect();

    if !rolls.is_empty() {
        let w = flat_size.width.value();
        let h = flat_size.height.value();
        let mut best: Option<ImpositionResult> = None;
        let mut best_key: Option<Decimal> = None;
        for (format_id, roll_width, printable_width) in rolls {
            let pw = printable_width.value();
            let (across, step_mm) = if w <= pw && h <= pw {
                let a1 = trunc_quotient(pw, w);
                let a2 = trunc_quotient(pw, h);
                if a1 >= a2 { (a1, h) } else { (a2, w) }
            } else if w <= pw {
                (trunc_quotient(pw, w), h)
            } else if h <= pw {
                (trunc_quotient(pw, h), w)
            } else {
                (0, Decimal::ZERO)
            };
            if across <= 0 {
                continue;
            }
            let rows_needed = ceil_div(total_flat_units, across);
            let linear_meters = round_half_up(
                div(Decimal::from(rows_needed) * step_mm, Decimal::from(1000)),
                3,
            );
            if best_key.is_none_or(|k| linear_meters < k) {
                best_key = Some(linear_meters);
                best = Some(ImpositionResult::RollImposition {
                    stock_format_id: format_id.clone(),
                    roll_width,
                    pieces_across_roll: across,
                    linear_meters_used: linear_meters,
                    total_area_sq_m: flat_size.area_sq_m() * total_flat_units,
                });
            }
        }
        return best.ok_or_else(exceeds);
    }

    Ok(ImpositionResult::DiscreteUnit {
        total_units: total_flat_units,
    })
}

fn nest_on_sheet(
    sheet: &Dimension2D,
    item: &Dimension2D,
    bleed: NonNegativeMm,
    gutter: NonNegativeMm,
) -> i32 {
    let two = Decimal::TWO;
    let ew = item.width.value() + two * bleed.value();
    let eh = item.height.value() + two * bleed.value();
    let g = gutter.value();
    let count = |w: Decimal, h: Decimal| -> i32 {
        let cols = trunc_quotient(sheet.width.value() + g, w + g);
        let rows = trunc_quotient(sheet.height.value() + g, h + g);
        if cols > 0 && rows > 0 {
            cols.wrapping_mul(rows)
        } else {
            0
        }
    };
    count(ew, eh).max(count(eh, ew))
}

/// Physical weight for all material weight models; `None` when any component has no usable weight model.
pub(crate) fn compute_weight(
    components: &NonEmptyVec<ConfiguredComponent>,
    quantity: Quantity,
) -> Option<WeightSummary> {
    let mut weights = Vec::with_capacity(components.len());
    for comp in components.iter() {
        let units = Decimal::from(comp.geometry.units_per_product);
        let raw = match &comp.material.weight {
            MaterialWeight::Grammage { weight: w }
            | MaterialWeight::Thickness {
                density_gsm: Some(w),
                ..
            } => comp.geometry.area_per_unit_sq_m.value() * Decimal::from(w.gsm()) * units,
            MaterialWeight::Thickness {
                density_gsm: None, ..
            } => return None,
            MaterialWeight::UnitWeight { grams } => grams.value() * units,
        };
        let per_product = Grams::unchecked(round_half_up(raw, 2));
        weights.push(ComponentWeight {
            key: comp.key.clone(),
            weight_per_product: per_product,
            total_weight: per_product * quantity.value(),
        });
    }
    let weights = NonEmptyVec::from_vec(weights)?;
    let per_product = weights
        .iter()
        .skip(1)
        .fold(weights.first().weight_per_product, |acc, w| {
            acc + w.weight_per_product
        });
    Some(WeightSummary {
        components: weights,
        weight_per_product: per_product,
        total_weight: per_product * quantity.value(),
    })
}
