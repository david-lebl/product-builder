//! Scala `StorefrontTranslators`: pure anti-corruption translators mapping between the public context APIs
//! (catalog → pricing / ordering / manufacturing, ordering snapshot → catalog command, customers → ordering) without
//! any context depending on another.

use std::collections::BTreeMap;

use mp_catalog::{
    BindingMethod, BindingSpec, CategoryPreset, ComponentSelection, ConfigurationId,
    ConfigureProductCmd, ConfiguredProduct, DeliveryFormat, FinishParams, FinishSelection,
    FinishSide, FinishType, FoilColor, FoldType, ImpositionResult, InkConfiguration, Orientation,
    ProcessInk, ProductDimensions, ProductSpecs, SelectedFinish, SideInk, SpecialInk,
};
use mp_customers::CustomerView;
use mp_manufacturing::FinishingOperation;
use mp_ordering::{
    CartLine, ComponentSnapshot, FinishSnapshot, InkSnapshot, LinePriceSnapshot,
    OrderCustomerSnapshot, OrderLineId, ProductSnapshot, ProductSpecSnapshot, SideInkSnapshot,
    finish_snapshot, product_spec_snapshot, production_note, side_ink_snapshot,
};
use mp_pricing::{InkBillingKey, PriceQuote, PricingComponent, PricingFinish, PricingSubject};
use mp_shared::{
    ArtworkId, CategoryId, ComponentKey, ManufacturingSpeed, NonEmptyString, NonNegativeMm,
    Quantity, VersionCount,
};

pub fn preset_to_configure_cmd(
    config_id: ConfigurationId,
    category_id: CategoryId,
    preset: &CategoryPreset,
    specs_override: Option<ProductSpecs>,
) -> ConfigureProductCmd {
    ConfigureProductCmd {
        configuration_id: config_id,
        category_id,
        components: preset.components.clone().map(|cp| ComponentSelection {
            key: cp.key,
            material_id: cp.material_id,
            printing_method_id: cp.printing_method_id,
            ink_configuration: cp.ink_configuration,
            finishes: cp.finishes,
        }),
        specs: specs_override.unwrap_or_else(|| preset.default_specs.clone()),
    }
}

/// A validated `ConfiguredProduct` as the pricing context's `PricingSubject`.
pub fn to_pricing_subject(
    product: &ConfiguredProduct,
    speed: ManufacturingSpeed,
) -> PricingSubject {
    let components = product.components.clone().map(|comp| {
        let (stock_format_id, sheets_used, cuts_per_sheet) = match &comp.geometry.imposition {
            ImpositionResult::SheetImposition {
                stock_format_id,
                sheets_needed,
                guillotine_cuts_per_sheet,
                ..
            } => (
                Some(stock_format_id.clone()),
                *sheets_needed,
                *guillotine_cuts_per_sheet,
            ),
            ImpositionResult::RollImposition {
                stock_format_id, ..
            } => (Some(stock_format_id.clone()), 0, 0),
            ImpositionResult::DiscreteUnit { .. } => (None, 0, 0),
        };
        let finishes = comp
            .finishes
            .iter()
            .map(|sf| {
                let (discrete_param, linear_meters) = match &sf.params {
                    Some(FinishParams::Scoring { crease_count }) => (Some(*crease_count), None),
                    Some(FinishParams::Grommets { spacing_mm }) => (Some(*spacing_mm), None),
                    Some(FinishParams::Perforation { pitch_mm }) => (Some(*pitch_mm), None),
                    Some(FinishParams::RoundCorners { corner_count, .. }) => {
                        (Some(*corner_count), None)
                    }
                    Some(FinishParams::LinearLength { length_meters }) => {
                        (None, Some(*length_meters))
                    }
                    _ => (None, None),
                };
                PricingFinish {
                    finish_id: sf.id().clone(),
                    finish_type_key: sf.finish_type().to_string(),
                    side_multiplier: sf.side_multiplier(),
                    discrete_param,
                    linear_meters,
                }
            })
            .collect();
        PricingComponent {
            key: comp.key.clone(),
            material_id: comp.material.id.clone(),
            stock_format_id,
            printing_method_id: comp.print.as_ref().map(|p| p.printing_method.id.clone()),
            printing_process_key: comp
                .print
                .as_ref()
                .map(|p| p.printing_method.process_type.to_string()),
            ink_key: comp
                .print
                .as_ref()
                .map(|p| InkBillingKey::new(p.ink.front.notation(), p.ink.back.notation())),
            units_per_product: comp.geometry.units_per_product,
            total_flat_units: comp.geometry.total_flat_units,
            sheets_used,
            guillotine_cuts_per_sheet: cuts_per_sheet,
            area_per_unit_sq_m: comp.geometry.area_per_unit_sq_m,
            perimeter_per_unit_m: comp.geometry.perimeter_per_unit_m,
            finishes,
        }
    });
    PricingSubject {
        category_id: product.category_id.clone(),
        quantity: product.specs.quantity,
        version_count: product.specs.version_count,
        components,
        fold_key: product
            .specs
            .dimensions
            .fold_type_opt()
            .map(|f| f.to_string()),
        binding_key: product.specs.binding.as_ref().map(|b| b.method.to_string()),
        speed,
    }
}

pub fn to_product_snapshot(
    product: &ConfiguredProduct,
    summary_notes: Option<String>,
) -> ProductSnapshot {
    ProductSnapshot {
        category_id: product.category_id.clone(),
        category_name: product.category_name.clone(),
        catalog_version: product.catalog_version.clone(),
        components: product.components.clone().map(|c| {
            let sheets = match &c.geometry.imposition {
                ImpositionResult::SheetImposition { sheets_needed, .. } => *sheets_needed,
                _ => 0,
            };
            ComponentSnapshot {
                key: c.key.clone(),
                material_id: c.material.id.clone(),
                material_name: c.material.name.clone(),
                printing_method_id: c.print.as_ref().map(|p| p.printing_method.id.clone()),
                ink: c.print.as_ref().map(|p| to_ink_snapshot(&p.ink)),
                finishes: c.finishes.iter().map(to_finish_snapshot).collect(),
                flat_size: c.geometry.flat_size,
                finished_size: c.geometry.finished_size,
                sheets_used: sheets,
            }
        }),
        specs: to_product_spec_snapshot(product),
        summary_notes,
    }
}

pub fn to_ink_snapshot(ink: &InkConfiguration) -> InkSnapshot {
    InkSnapshot {
        front: to_side_ink_snapshot(&ink.front),
        back: to_side_ink_snapshot(&ink.back),
    }
}

fn to_side_ink_snapshot(side: &SideInk) -> SideInkSnapshot {
    use side_ink_snapshot::{Process as P, SpecialInk as S};
    SideInkSnapshot {
        process: match side.process {
            ProcessInk::None {} => P::None {},
            ProcessInk::Grayscale {} => P::Grayscale {},
            ProcessInk::CMYK {} => P::CMYK {},
            ProcessInk::ExtendedGamut { channels } => P::ExtendedGamut { channels },
        },
        spot_colors: side.spot_colors,
        special_inks: side
            .special_inks
            .iter()
            .map(|s| match s {
                SpecialInk::White => S::White,
                SpecialInk::MetallicGold => S::MetallicGold,
                SpecialInk::MetallicSilver => S::MetallicSilver,
                SpecialInk::ClearSpotVarnish => S::ClearSpotVarnish,
                SpecialInk::Fluorescent => S::Fluorescent,
            })
            .collect(),
    }
}

/// Bleed when the customer did not choose one: 5 mm for large-format inkjet, 3 mm otherwise.
pub fn default_bleed(product: &ConfiguredProduct) -> NonNegativeMm {
    let large_format = product.components.iter().any(|c| {
        c.print
            .as_ref()
            .is_some_and(|p| p.printing_method.process_type.is_large_format_inkjet())
    });
    NonNegativeMm::unchecked_int(if large_format { 5 } else { 3 })
}

pub fn to_finish_snapshot(sf: &SelectedFinish) -> FinishSnapshot {
    use finish_snapshot::{Params as P, Side};
    FinishSnapshot {
        finish_id: sf.id().clone(),
        name: sf.finish.name.clone(),
        finish_type: sf.finish_type().to_string(),
        side: sf.applied_side.map(|s| match s {
            FinishSide::Front => Side::Front,
            FinishSide::Back => Side::Back,
            FinishSide::Both => Side::Both,
        }),
        params: sf.params.as_ref().map(|p| match p {
            FinishParams::RoundCorners {
                corner_count,
                radius_mm,
            } => P::RoundCorners {
                corner_count: *corner_count,
                radius_mm: *radius_mm,
            },
            FinishParams::FoilStamping { color } => P::FoilStamping {
                color: to_foil_color(*color),
            },
            FinishParams::Grommets { spacing_mm } => P::Grommets {
                spacing_mm: *spacing_mm,
            },
            FinishParams::Perforation { pitch_mm } => P::Perforation {
                pitch_mm: *pitch_mm,
            },
            FinishParams::LinearLength { length_meters } => P::LinearLength {
                length_meters: *length_meters,
            },
            FinishParams::Scoring { crease_count } => P::Scoring {
                crease_count: *crease_count,
            },
        }),
    }
}

fn to_foil_color(c: FoilColor) -> finish_snapshot::FoilColor {
    use finish_snapshot::FoilColor as F;
    match c {
        FoilColor::Gold => F::Gold,
        FoilColor::Silver => F::Silver,
        FoilColor::Copper => F::Copper,
        FoilColor::RoseGold => F::RoseGold,
        FoilColor::Holographic => F::Holographic,
    }
}

fn fold_to_snapshot(ft: FoldType) -> product_spec_snapshot::FoldType {
    use product_spec_snapshot::FoldType as S;
    match ft {
        FoldType::Half => S::Half,
        FoldType::Tri => S::Tri,
        FoldType::Gate => S::Gate,
        FoldType::Accordion => S::Accordion,
        FoldType::ZFold => S::ZFold,
        FoldType::RollFold => S::RollFold,
        FoldType::FrenchFold => S::FrenchFold,
        FoldType::CrossFold => S::CrossFold,
    }
}

fn binding_to_snapshot(m: BindingMethod) -> product_spec_snapshot::BindingMethod {
    use product_spec_snapshot::BindingMethod as S;
    match m {
        BindingMethod::SaddleStitch => S::SaddleStitch,
        BindingMethod::PerfectBinding => S::PerfectBinding,
        BindingMethod::SpiralBinding => S::SpiralBinding,
        BindingMethod::WireOBinding => S::WireOBinding,
        BindingMethod::CaseBinding => S::CaseBinding,
    }
}

pub fn to_product_spec_snapshot(product: &ConfiguredProduct) -> ProductSpecSnapshot {
    use product_spec_snapshot as S;
    let specs = &product.specs;
    ProductSpecSnapshot {
        dimensions: match &specs.dimensions {
            ProductDimensions::Flat2D { size } => S::Dimensions::Flat2D { size: *size },
            ProductDimensions::Folded2D {
                finished_size,
                fold_type,
            } => S::Dimensions::Folded2D {
                finished_size: *finished_size,
                fold_type: fold_to_snapshot(*fold_type),
            },
            ProductDimensions::Box3D {
                box_size,
                custom_blank_size,
            } => S::Dimensions::Box3D {
                box_: *box_size,
                custom_blank_size: *custom_blank_size,
            },
            ProductDimensions::Circular { diameter } => S::Dimensions::Circular {
                diameter: *diameter,
            },
            ProductDimensions::PrintArea {
                area,
                variant_label,
            } => S::Dimensions::PrintArea {
                area: *area,
                variant_label: variant_label.clone(),
            },
        },
        orientation: specs.orientation.map(|o| match o {
            Orientation::Portrait => S::Orientation::Portrait,
            Orientation::Landscape => S::Orientation::Landscape,
        }),
        bleed: specs.bleed.unwrap_or_else(|| default_bleed(product)),
        binding: specs.binding.as_ref().map(|b| S::Binding {
            method: binding_to_snapshot(b.method),
            total_pages: b.total_pages,
            self_cover: b.self_cover,
        }),
        delivery_format: match &specs.delivery_format {
            DeliveryFormat::CutSingles {} => S::DeliveryFormat::CutSingles {},
            DeliveryFormat::KissCutSheets {} => S::DeliveryFormat::KissCutSheets {},
            DeliveryFormat::RollLabels {
                core_diameter_mm,
                unwind_direction,
            } => S::DeliveryFormat::RollLabels {
                core_diameter_mm: *core_diameter_mm,
                unwind_direction: *unwind_direction,
            },
            DeliveryFormat::PackedUnits {} => S::DeliveryFormat::PackedUnits {},
        },
    }
}

// ── Snapshot → configuration (re-opening a cart line in the configurator) ──

/// The configuration request that reproduces a frozen line product. The snapshot keeps the *effective* bleed, so
/// the result requests it explicitly; callers that know the default can drop it again (see the facade).
pub fn to_configure_cmd(
    config_id: ConfigurationId,
    product: &ProductSnapshot,
    quantity: Quantity,
    version_count: VersionCount,
) -> ConfigureProductCmd {
    use product_spec_snapshot as S;
    let specs = &product.specs;
    ConfigureProductCmd {
        configuration_id: config_id,
        category_id: product.category_id.clone(),
        components: product.components.clone().map(|c| ComponentSelection {
            key: c.key,
            material_id: c.material_id,
            printing_method_id: c.printing_method_id,
            ink_configuration: c.ink.as_ref().map(from_ink_snapshot),
            finishes: c.finishes.iter().map(from_finish_snapshot).collect(),
        }),
        specs: ProductSpecs {
            dimensions: match &specs.dimensions {
                S::Dimensions::Flat2D { size } => ProductDimensions::Flat2D { size: *size },
                S::Dimensions::Folded2D {
                    finished_size,
                    fold_type,
                } => ProductDimensions::Folded2D {
                    finished_size: *finished_size,
                    fold_type: fold_from_snapshot(*fold_type),
                },
                S::Dimensions::Box3D {
                    box_,
                    custom_blank_size,
                } => ProductDimensions::Box3D {
                    box_size: *box_,
                    custom_blank_size: *custom_blank_size,
                },
                S::Dimensions::Circular { diameter } => ProductDimensions::Circular {
                    diameter: *diameter,
                },
                S::Dimensions::PrintArea {
                    area,
                    variant_label,
                } => ProductDimensions::PrintArea {
                    area: *area,
                    variant_label: variant_label.clone(),
                },
            },
            quantity,
            version_count,
            orientation: specs.orientation.map(|o| match o {
                S::Orientation::Portrait => Orientation::Portrait,
                S::Orientation::Landscape => Orientation::Landscape,
            }),
            bleed: Some(specs.bleed),
            binding: specs.binding.as_ref().map(|b| BindingSpec {
                method: binding_from_snapshot(b.method),
                total_pages: b.total_pages,
                self_cover: b.self_cover,
            }),
            delivery_format: match specs.delivery_format {
                S::DeliveryFormat::CutSingles {} => DeliveryFormat::CutSingles {},
                S::DeliveryFormat::KissCutSheets {} => DeliveryFormat::KissCutSheets {},
                S::DeliveryFormat::RollLabels {
                    core_diameter_mm,
                    unwind_direction,
                } => DeliveryFormat::RollLabels {
                    core_diameter_mm,
                    unwind_direction,
                },
                S::DeliveryFormat::PackedUnits {} => DeliveryFormat::PackedUnits {},
            },
        },
    }
}

fn fold_from_snapshot(ft: product_spec_snapshot::FoldType) -> FoldType {
    use product_spec_snapshot::FoldType as S;
    match ft {
        S::Half => FoldType::Half,
        S::Tri => FoldType::Tri,
        S::Gate => FoldType::Gate,
        S::Accordion => FoldType::Accordion,
        S::ZFold => FoldType::ZFold,
        S::RollFold => FoldType::RollFold,
        S::FrenchFold => FoldType::FrenchFold,
        S::CrossFold => FoldType::CrossFold,
    }
}

fn binding_from_snapshot(m: product_spec_snapshot::BindingMethod) -> BindingMethod {
    use product_spec_snapshot::BindingMethod as S;
    match m {
        S::SaddleStitch => BindingMethod::SaddleStitch,
        S::PerfectBinding => BindingMethod::PerfectBinding,
        S::SpiralBinding => BindingMethod::SpiralBinding,
        S::WireOBinding => BindingMethod::WireOBinding,
        S::CaseBinding => BindingMethod::CaseBinding,
    }
}

pub fn from_ink_snapshot(ink: &InkSnapshot) -> InkConfiguration {
    InkConfiguration {
        front: from_side_ink_snapshot(&ink.front),
        back: from_side_ink_snapshot(&ink.back),
    }
}

fn from_side_ink_snapshot(side: &SideInkSnapshot) -> SideInk {
    use side_ink_snapshot::{Process as P, SpecialInk as S};
    SideInk {
        process: match side.process {
            P::None {} => ProcessInk::None {},
            P::Grayscale {} => ProcessInk::Grayscale {},
            P::CMYK {} => ProcessInk::CMYK {},
            P::ExtendedGamut { channels } => ProcessInk::ExtendedGamut { channels },
        },
        spot_colors: side.spot_colors,
        special_inks: side
            .special_inks
            .iter()
            .map(|s| match s {
                S::White => SpecialInk::White,
                S::MetallicGold => SpecialInk::MetallicGold,
                S::MetallicSilver => SpecialInk::MetallicSilver,
                S::ClearSpotVarnish => SpecialInk::ClearSpotVarnish,
                S::Fluorescent => SpecialInk::Fluorescent,
            })
            .collect(),
    }
}

/// The frozen side is the side that was applied, so requesting it again reproduces the same finish.
pub fn from_finish_snapshot(f: &FinishSnapshot) -> FinishSelection {
    use finish_snapshot::{Params as P, Side};
    FinishSelection {
        finish_id: f.finish_id.clone(),
        requested_side: f.side.map(|s| match s {
            Side::Front => FinishSide::Front,
            Side::Back => FinishSide::Back,
            Side::Both => FinishSide::Both,
        }),
        params: f.params.as_ref().map(|p| match p {
            P::RoundCorners {
                corner_count,
                radius_mm,
            } => FinishParams::RoundCorners {
                corner_count: *corner_count,
                radius_mm: *radius_mm,
            },
            P::FoilStamping { color } => FinishParams::FoilStamping {
                color: from_foil_color(*color),
            },
            P::Grommets { spacing_mm } => FinishParams::Grommets {
                spacing_mm: *spacing_mm,
            },
            P::Perforation { pitch_mm } => FinishParams::Perforation {
                pitch_mm: *pitch_mm,
            },
            P::LinearLength { length_meters } => FinishParams::LinearLength {
                length_meters: *length_meters,
            },
            P::Scoring { crease_count } => FinishParams::Scoring {
                crease_count: *crease_count,
            },
        }),
    }
}

fn from_foil_color(c: finish_snapshot::FoilColor) -> FoilColor {
    use finish_snapshot::FoilColor as F;
    match c {
        F::Gold => FoilColor::Gold,
        F::Silver => FoilColor::Silver,
        F::Copper => FoilColor::Copper,
        F::RoseGold => FoilColor::RoseGold,
        F::Holographic => FoilColor::Holographic,
    }
}

pub fn to_line_price_snapshot(quote: &PriceQuote) -> LinePriceSnapshot {
    LinePriceSnapshot {
        quote_id: quote.quote_id.clone(),
        pricelist_id: quote.pricelist_id.clone(),
        pricelist_version: quote.pricelist_version.clone(),
        currency: quote.currency,
        net_amount: quote.net_total,
        tax_rate: quote.tax.rate,
        tax_amount: quote.tax.tax_amount,
        gross_amount: quote.gross_total,
    }
}

#[allow(clippy::too_many_arguments)]
pub fn to_cart_line(
    line_id: OrderLineId,
    product: &ConfiguredProduct,
    speed: ManufacturingSpeed,
    quote: &PriceQuote,
    copies: Quantity,
    artwork_ids: BTreeMap<ComponentKey, ArtworkId>,
    production_note: Option<&str>,
) -> CartLine {
    CartLine {
        line_id,
        product: to_product_snapshot(product, None),
        run_quantity: product.specs.quantity,
        version_count: product.specs.version_count,
        speed,
        price: to_line_price_snapshot(quote),
        artwork_ids,
        copies,
        weight_grams: product.weight.as_ref().map(|w| w.total_weight.value()),
        production_note: production_note::normalize(production_note),
    }
}

pub fn to_finishing_operation(finish_type: FinishType) -> Option<FinishingOperation> {
    use FinishType::*;
    match finish_type {
        Lamination | Overlamination | SoftTouchCoating => Some(FinishingOperation::Lamination),
        UVCoating | AqueousCoating | Varnish => Some(FinishingOperation::UVOrAqueousCoating),
        Embossing | Debossing | FoilStamping | Thermography => {
            Some(FinishingOperation::EmbossingOrFoil)
        }
        Embroidery => Some(FinishingOperation::Embroidery),
        DieCut | ContourCut | KissCut | RoundCorners => Some(FinishingOperation::DieOrContourCut),
        Scoring | Perforation => Some(FinishingOperation::ScoringOrPerforation),
        Grommets | Hem | PolePocket | RopeAccessory => {
            Some(FinishingOperation::LargeFormatHardware)
        }
        HardwareAttachment | HeatTransfer | Mounting | Drilling => {
            Some(FinishingOperation::HardwareAssembly)
        }
        EdgePainting | Numbering | ProtectivePackaging => None,
    }
}

pub fn to_order_customer_snapshot(customer: &CustomerView) -> OrderCustomerSnapshot {
    let mut snap = OrderCustomerSnapshot::new(
        Some(customer.id.clone()),
        customer.segment,
        full_name(customer),
        customer.contact.email.clone(),
    );
    snap.phone = customer.contact.phone.clone();
    snap.company_name = customer.company.as_ref().map(|c| c.legal_name.clone());
    snap.company_reg_no = customer
        .company
        .as_ref()
        .map(|c| c.registration_number.clone());
    snap.vat_id = customer.company.as_ref().and_then(|c| c.vat_id.clone());
    snap
}

/// `"<first> <last>"` of the customer's contact person.
pub(crate) fn full_name(customer: &CustomerView) -> NonEmptyString {
    NonEmptyString::unchecked(format!(
        "{} {}",
        customer.contact.first_name.value(),
        customer.contact.last_name.value()
    ))
}
