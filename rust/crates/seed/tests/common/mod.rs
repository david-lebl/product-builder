//! Test-only port of the catalog → pricing parts of `apps/runtime/showcase/src/test/scala/mpbuilder/sample/
//! DomainBridges.scala` and of `ShowcaseFacade.configureAndQuote` / `pricePreset` / `ShowcaseTestEnv
//! .catalogAndPricing`. (Production code translates in the storefront BFF, `StorefrontTranslators`.)

#![allow(dead_code)]

use std::sync::Arc;

use mp_catalog::{
    CatalogError, CatalogService, CategoryPreset, ComponentSelection, ConfigurationId,
    ConfigurationResult, ConfigureProductCmd, ConfiguredProduct, FinishParams, ImpositionResult,
    PresetId, ProductSpecs,
};
use mp_pricing::{
    DynamicPricingContext, InkBillingKey, PriceQuote, PriceQuoteCmd, PricingComponent,
    PricingError, PricingFinish, PricingService, PricingSubject,
};
use mp_shared::{
    CategoryId, Currency, CustomerId, CustomerSegment, CustomerTier, EventBus, ManufacturingSpeed,
    NonEmptyVec, QuoteId,
};

/// `DomainBridges.presetToConfigureCmd`.
pub fn preset_to_configure_cmd(
    config_id: ConfigurationId,
    category_id: CategoryId,
    preset: &CategoryPreset,
    specs_override: Option<ProductSpecs>,
) -> ConfigureProductCmd {
    let components = preset.components.iter().map(|cp| ComponentSelection {
        key: cp.key.clone(),
        material_id: cp.material_id.clone(),
        printing_method_id: cp.printing_method_id.clone(),
        ink_configuration: cp.ink_configuration.clone(),
        finishes: cp.finishes.clone(),
    });
    ConfigureProductCmd {
        configuration_id: config_id,
        category_id,
        components: NonEmptyVec::from_vec(components.collect()).expect("presets have components"),
        specs: specs_override.unwrap_or_else(|| preset.default_specs.clone()),
    }
}

/// `DomainBridges.toPricingSubject`: a validated `ConfiguredProduct` from `catalog` as a `PricingSubject`.
pub fn to_pricing_subject(
    product: &ConfiguredProduct,
    speed: ManufacturingSpeed,
) -> PricingSubject {
    let components = product.components.iter().map(|comp| {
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
        components: NonEmptyVec::from_vec(components.collect()).expect("non-empty"),
        fold_key: product
            .specs
            .dimensions
            .fold_type_opt()
            .map(|f| f.to_string()),
        binding_key: product.specs.binding.as_ref().map(|b| b.method.to_string()),
        speed,
    }
}

/// `ShowcaseError` (the two failures the specs provoke).
#[derive(Debug)]
pub enum ShowcaseError {
    Catalog(CatalogError),
    Pricing(PricingError),
    PresetNotFound(CategoryId, PresetId),
}

/// `ShowcaseTestEnv.catalogAndPricing` over the seed data.
pub struct Env {
    pub catalog: Arc<dyn CatalogService>,
    pub pricing: Arc<dyn PricingService>,
}

impl Env {
    pub fn new(use_sheet_czk: bool, capacity: DynamicPricingContext) -> Env {
        Env {
            pricing: mp_pricing::memory::service(
                EventBus::new(),
                mp_pricing::constant_capacity(capacity),
                mp_seed::default_pricelists(use_sheet_czk),
                mp_seed::agreements(),
                mp_seed::promo_codes(),
                mp_seed::cost_sheets(),
            ),
            catalog: mp_catalog::memory::service(mp_seed::catalog(), mp_seed::ruleset()),
        }
    }
}

/// The optional quote inputs of `ShowcaseFacade` (Scala default arguments).
#[derive(Debug, Clone, Default)]
pub struct QuoteOpts {
    pub speed: Option<ManufacturingSpeed>,
    pub customer_id: Option<CustomerId>,
    pub customer_tier: Option<CustomerTier>,
    pub customer_segment: Option<CustomerSegment>,
    pub promo_code: Option<String>,
}

pub struct ConfiguredAndQuoted {
    pub configuration: ConfigurationResult,
    pub quote: PriceQuote,
}

/// `ShowcaseFacade.configureAndQuote`.
pub async fn configure_and_quote(
    env: &Env,
    cmd: &ConfigureProductCmd,
    quote_id: &str,
    currency: Currency,
    opts: &QuoteOpts,
) -> Result<ConfiguredAndQuoted, ShowcaseError> {
    let configuration = env
        .catalog
        .configure(cmd)
        .await
        .map_err(ShowcaseError::Catalog)?;
    let subject = to_pricing_subject(
        &configuration.product,
        opts.speed.unwrap_or(ManufacturingSpeed::Standard),
    );
    let quote = env
        .pricing
        .quote(&PriceQuoteCmd {
            quote_id: QuoteId::unchecked(quote_id),
            subject,
            currency,
            customer_id: opts.customer_id.clone(),
            customer_tier: opts.customer_tier,
            customer_segment: opts.customer_segment,
            promo_code: opts.promo_code.clone(),
        })
        .await
        .map_err(ShowcaseError::Pricing)?;
    Ok(ConfiguredAndQuoted {
        configuration,
        quote,
    })
}

/// `ShowcaseFacade.pricePreset`.
pub async fn price_preset(
    env: &Env,
    category_id: &CategoryId,
    preset_id: &str,
    currency: Currency,
    opts: &QuoteOpts,
) -> Result<ConfiguredAndQuoted, ShowcaseError> {
    let category = env
        .catalog
        .get_category(category_id)
        .await
        .map_err(ShowcaseError::Catalog)?;
    let preset = category
        .presets
        .iter()
        .find(|p| p.id.value() == preset_id)
        .ok_or_else(|| {
            ShowcaseError::PresetNotFound(category_id.clone(), PresetId::unchecked(preset_id))
        })?;
    let cmd = preset_to_configure_cmd(
        ConfigurationId::unchecked(format!("cfg-{preset_id}")),
        category_id.clone(),
        preset,
        None,
    );
    configure_and_quote(env, &cmd, &format!("q-{preset_id}"), currency, opts).await
}
