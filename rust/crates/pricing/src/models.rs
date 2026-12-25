//! Scala `PricingModels.scala`: the public pricing model (pricelists, subjects, agreements, promo codes, quotes,
//! cost sheets & margin analysis). Wire format = `modules/json/PricingCodecs.scala`.

use std::collections::BTreeMap;
use std::fmt;

use indexmap::IndexSet;
use mp_shared::{
    CategoryId, ComponentKey, Currency, CustomerId, CustomerSegment, CustomerTier, DiscountCodeId,
    FinishId, Instant, ManufacturingSpeed, MaterialId, Money, NonEmptyString, NonEmptyVec,
    Percentage, Price, PricelistId, PrintingMethodId, Quantity, QuoteId, SquareMeters,
    StockFormatId, TaxRate, Version, VersionCount,
};
use rust_decimal::Decimal;
use serde::{Deserialize, Serialize};

// ── Context-local IDs ────────────────────────────────────────────────────────

mp_shared::string_id! {
    /// Identifier of one entry of a [`Pricelist`] (trimmed, non-empty).
    pub PriceEntryId
}

// ── Orthogonal Pricing Algebra (Target × RateModel × Scope × Phase) ──────────

/// Optional scoping allowing rates and volume curves to specialize by category and/or printing method.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, Default, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PricingScope {
    pub category_id: Option<CategoryId>,
    pub printing_method_id: Option<PrintingMethodId>,
}

impl PricingScope {
    /// Scala `PricingScope.global`.
    pub fn global() -> PricingScope {
        PricingScope::default()
    }
    pub fn for_category(id: CategoryId) -> PricingScope {
        PricingScope {
            category_id: Some(id),
            printing_method_id: None,
        }
    }
    pub fn for_method(id: PrintingMethodId) -> PricingScope {
        PricingScope {
            category_id: None,
            printing_method_id: Some(id),
        }
    }
    pub fn for_category_and_method(cat_id: CategoryId, pm_id: PrintingMethodId) -> PricingScope {
        PricingScope {
            category_id: Some(cat_id),
            printing_method_id: Some(pm_id),
        }
    }

    pub fn matches(&self, cat_id: &CategoryId, pm_id: Option<&PrintingMethodId>) -> bool {
        self.category_id.as_ref().is_none_or(|c| c == cat_id)
            && self
                .printing_method_id
                .as_ref()
                .is_none_or(|p| pm_id == Some(p))
    }

    /// Higher specificity wins when multiple rules match: (cat+pm)=3 > pm=2 > cat=1 > global=0.
    pub fn specificity(&self) -> i32 {
        (if self.category_id.is_some() { 1 } else { 0 })
            + (if self.printing_method_id.is_some() {
                2
            } else {
                0
            })
    }
}

mp_shared::named_enum! {
    pub enum AreaTierBasis {
        /// Tier threshold compared against a single piece's area.
        PerItemArea,
        /// Tier threshold compared against the total job area (`itemArea × quantity`).
        TotalJobArea
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AreaTier {
    pub min_area: SquareMeters,
    pub rate_per_sq_m: Money,
}

fn total_job_area() -> AreaTierBasis {
    AreaTierBasis::TotalJobArea
}

/// Orthogonal rate model: HOW a charge scales — independent of WHAT is charged.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum RateModel {
    PerUnit {
        rate: Money,
    },
    PerSheet {
        rate: Money,
    },
    PerSqMeter {
        rate: Money,
        min_billable_area: Option<SquareMeters>,
    },
    TieredArea {
        tiers: NonEmptyVec<AreaTier>,
        #[serde(default = "total_job_area")]
        basis: AreaTierBasis,
    },
    PerLinearMeter {
        rate: Money,
    },
    PerPerimeterMeter {
        rate: Money,
    },
    /// Discrete lookup table keyed by an integer parameter (e.g. crease count, grommet spacing mm).
    ByDiscreteParam {
        #[serde(default)]
        rates: BTreeMap<i32, Money>,
        #[serde(default)]
        scale_by_area: bool,
    },
    FlatFee {
        amount: Money,
    },
}

impl RateModel {
    /// Applies `f` to every monetary rate of the model (agreements and currency adjustments).
    pub fn map_money(&self, f: impl Fn(Money) -> Money) -> RateModel {
        match self {
            RateModel::PerUnit { rate } => RateModel::PerUnit { rate: f(*rate) },
            RateModel::PerSheet { rate } => RateModel::PerSheet { rate: f(*rate) },
            RateModel::PerSqMeter {
                rate,
                min_billable_area,
            } => RateModel::PerSqMeter {
                rate: f(*rate),
                min_billable_area: *min_billable_area,
            },
            RateModel::TieredArea { tiers, basis } => RateModel::TieredArea {
                tiers: tiers.clone().map(|t| AreaTier {
                    min_area: t.min_area,
                    rate_per_sq_m: f(t.rate_per_sq_m),
                }),
                basis: *basis,
            },
            RateModel::PerLinearMeter { rate } => RateModel::PerLinearMeter { rate: f(*rate) },
            RateModel::PerPerimeterMeter { rate } => {
                RateModel::PerPerimeterMeter { rate: f(*rate) }
            }
            RateModel::ByDiscreteParam {
                rates,
                scale_by_area,
            } => RateModel::ByDiscreteParam {
                rates: rates.iter().map(|(k, v)| (*k, f(*v))).collect(),
                scale_by_area: *scale_by_area,
            },
            RateModel::FlatFee { amount } => RateModel::FlatFee { amount: f(*amount) },
        }
    }
}

mp_shared::named_enum! {
    pub enum ChargePhase {
        /// Variable charges subject to volume curves and manufacturing speed multipliers.
        VariableDiscountable,
        /// One-time tooling/plate/machine setup fee — added AFTER volume discount and speed multiplier.
        OneTimeSetup
    }
}

/// Canonical ink billing key — distinguishes special inks (White, Metallic) from regular 4/1.
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct InkBillingKey {
    pub front_notation: String,
    pub back_notation: String,
}

impl InkBillingKey {
    pub fn new(front: impl Into<String>, back: impl Into<String>) -> InkBillingKey {
        InkBillingKey {
            front_notation: front.into(),
            back_notation: back.into(),
        }
    }

    pub fn notation(&self) -> String {
        format!("{}/{}", self.front_notation, self.back_notation)
    }
}

/// Scala case-class `toString`: `InkBillingKey(4,4)`.
impl fmt::Display for InkBillingKey {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(
            f,
            "InkBillingKey({},{})",
            self.front_notation, self.back_notation
        )
    }
}

/// WHAT is being priced (independent of HOW it scales).
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum PricingTarget {
    MaterialRate {
        material_id: MaterialId,
        stock_format_id: Option<StockFormatId>,
    },
    InkRate {
        printing_method_id: PrintingMethodId,
        ink_key: InkBillingKey,
    },
    FinishRate {
        finish_id: FinishId,
        #[serde(default)]
        multiply_by_sides: bool,
    },
    FinishTypeRate {
        finish_type_key: String,
        #[serde(default)]
        multiply_by_sides: bool,
    },
    PrintingMethodRate {
        printing_method_id: PrintingMethodId,
    },
    PrintingProcessRate {
        process_key: String,
    },
    FoldRate {
        fold_key: String,
    },
    BindingRate {
        binding_key: String,
    },
    CategoryRate {
        category_id: CategoryId,
    },
    GuillotineCutting {},
    VersionChange {},
}

fn scala_option(o: &Option<impl fmt::Display>) -> String {
    match o {
        Some(v) => format!("Some({v})"),
        None => "None".to_string(),
    }
}

/// Scala enum-case `toString` (used verbatim in [`PricingError`](crate::PricingError) messages):
/// `MaterialRate(mat-kraft,None)`, `FinishRate(fin-x,false)`, `GuillotineCutting`.
impl fmt::Display for PricingTarget {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            PricingTarget::MaterialRate {
                material_id,
                stock_format_id,
            } => write!(
                f,
                "MaterialRate({material_id},{})",
                scala_option(stock_format_id)
            ),
            PricingTarget::InkRate {
                printing_method_id,
                ink_key,
            } => write!(f, "InkRate({printing_method_id},{ink_key})"),
            PricingTarget::FinishRate {
                finish_id,
                multiply_by_sides,
            } => write!(f, "FinishRate({finish_id},{multiply_by_sides})"),
            PricingTarget::FinishTypeRate {
                finish_type_key,
                multiply_by_sides,
            } => write!(f, "FinishTypeRate({finish_type_key},{multiply_by_sides})"),
            PricingTarget::PrintingMethodRate { printing_method_id } => {
                write!(f, "PrintingMethodRate({printing_method_id})")
            }
            PricingTarget::PrintingProcessRate { process_key } => {
                write!(f, "PrintingProcessRate({process_key})")
            }
            PricingTarget::FoldRate { fold_key } => write!(f, "FoldRate({fold_key})"),
            PricingTarget::BindingRate { binding_key } => write!(f, "BindingRate({binding_key})"),
            PricingTarget::CategoryRate { category_id } => write!(f, "CategoryRate({category_id})"),
            PricingTarget::GuillotineCutting {} => f.write_str("GuillotineCutting"),
            PricingTarget::VersionChange {} => f.write_str("VersionChange"),
        }
    }
}

fn variable_discountable() -> ChargePhase {
    ChargePhase::VariableDiscountable
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PriceEntry {
    pub id: PriceEntryId,
    pub target: PricingTarget,
    #[serde(default)]
    pub scope: PricingScope,
    #[serde(default = "variable_discountable")]
    pub phase: ChargePhase,
    pub rate: RateModel,
}

impl PriceEntry {
    /// Global scope, `VariableDiscountable` phase (the Scala defaults).
    pub fn new(id: PriceEntryId, target: PricingTarget, rate: RateModel) -> PriceEntry {
        PriceEntry {
            id,
            target,
            scope: PricingScope::global(),
            phase: ChargePhase::VariableDiscountable,
            rate,
        }
    }
}

// ── Scoped Volume Curves, Speed Surge & Tax Policies ─────────────────────────

mp_shared::named_enum! {
    pub enum VolumeBasis { FinishedUnits, TotalPressSheets, TotalAreaSqM }
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct VolumeTier {
    pub min_threshold: Decimal,
    pub max_threshold: Option<Decimal>,
    pub multiplier: Decimal,
}

impl VolumeTier {
    pub fn matches(&self, volume: Decimal) -> bool {
        volume >= self.min_threshold && self.max_threshold.is_none_or(|max| volume <= max)
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct VolumeCurve {
    pub scope: PricingScope,
    pub basis: VolumeBasis,
    pub tiers: NonEmptyVec<VolumeTier>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct QueueThreshold {
    pub min_utilisation: Decimal,
    pub additional_multiplier: Decimal,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BusyPeriodMultiplier {
    pub name: String,
    pub additional_multiplier: Decimal,
}

fn yes() -> bool {
    true
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SpeedSurchargePolicy {
    pub speed: ManufacturingSpeed,
    pub base_multiplier: Decimal,
    #[serde(default)]
    pub queue_thresholds: Vec<QueueThreshold>,
    #[serde(default = "yes")]
    pub subject_to_surge: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TaxPolicy {
    pub default_rate: TaxRate,
    #[serde(default)]
    pub category_overrides: BTreeMap<CategoryId, TaxRate>,
}

impl TaxPolicy {
    pub fn new(default_rate: TaxRate) -> TaxPolicy {
        TaxPolicy {
            default_rate,
            category_overrides: BTreeMap::new(),
        }
    }

    pub fn rate_for(&self, category_id: &CategoryId) -> TaxRate {
        self.category_overrides
            .get(category_id)
            .copied()
            .unwrap_or(self.default_rate)
    }
}

/// Structured pricelist aggregate (one active per currency).
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Pricelist {
    pub id: PricelistId,
    pub version: Version,
    pub currency: Currency,
    #[serde(default)]
    pub entries: Vec<PriceEntry>,
    #[serde(default)]
    pub volume_curves: Vec<VolumeCurve>,
    #[serde(default)]
    pub speed_policies: BTreeMap<ManufacturingSpeed, SpeedSurchargePolicy>,
    pub minimum_order_net: Option<Money>,
    pub tax_policy: TaxPolicy,
}

// ── Pricing Subject (Anti-Corruption Input owned by `pricing`) ───────────────

fn one() -> i32 {
    1
}

/// Finish billing input — decoupled from catalog's internal Finish entity.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PricingFinish {
    pub finish_id: FinishId,
    pub finish_type_key: String,
    #[serde(default = "one")]
    pub side_multiplier: i32,
    pub discrete_param: Option<i32>,
    pub linear_meters: Option<Decimal>,
}

impl PricingFinish {
    /// `sideMultiplier = 1`, no parameters (the Scala defaults).
    pub fn new(finish_id: FinishId, finish_type_key: impl Into<String>) -> PricingFinish {
        PricingFinish {
            finish_id,
            finish_type_key: finish_type_key.into(),
            side_multiplier: 1,
            discrete_param: None,
            linear_meters: None,
        }
    }
}

/// Component billing input — decoupled from catalog's internal ProductComponent.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PricingComponent {
    pub key: ComponentKey,
    pub material_id: MaterialId,
    pub stock_format_id: Option<StockFormatId>,
    pub printing_method_id: Option<PrintingMethodId>,
    pub printing_process_key: Option<String>,
    pub ink_key: Option<InkBillingKey>,
    pub units_per_product: i32,
    pub total_flat_units: i32,
    pub sheets_used: i32,
    pub guillotine_cuts_per_sheet: i32,
    pub area_per_unit_sq_m: SquareMeters,
    pub perimeter_per_unit_m: Decimal,
    #[serde(default)]
    pub finishes: Vec<PricingFinish>,
}

fn single_version() -> VersionCount {
    VersionCount::SINGLE
}

fn standard_speed() -> ManufacturingSpeed {
    ManufacturingSpeed::Standard
}

/// Complete billable subject handed to the pricing engine (zero dependency on `catalog`).
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PricingSubject {
    pub category_id: CategoryId,
    pub quantity: Quantity,
    #[serde(default = "single_version")]
    pub version_count: VersionCount,
    pub components: NonEmptyVec<PricingComponent>,
    pub fold_key: Option<String>,
    pub binding_key: Option<String>,
    #[serde(default = "standard_speed")]
    pub speed: ManufacturingSpeed,
}

impl PricingSubject {
    /// One version, no fold / binding, `Standard` speed (the Scala defaults).
    pub fn new(
        category_id: CategoryId,
        quantity: Quantity,
        components: NonEmptyVec<PricingComponent>,
    ) -> PricingSubject {
        PricingSubject {
            category_id,
            quantity,
            version_count: VersionCount::SINGLE,
            components,
            fold_key: None,
            binding_key: None,
            speed: ManufacturingSpeed::Standard,
        }
    }
}

fn two() -> Decimal {
    Decimal::TWO
}

/// Live shop-floor load feeding the dynamic speed surcharge.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DynamicPricingContext {
    #[serde(default)]
    pub global_utilisation: Decimal,
    #[serde(default)]
    pub busy_periods: Vec<BusyPeriodMultiplier>,
    #[serde(default = "two")]
    pub express_multiplier_cap: Decimal,
}

/// Scala `DynamicPricingContext.default`: utilisation `0`, no busy periods, cap `2`.
impl Default for DynamicPricingContext {
    fn default() -> Self {
        DynamicPricingContext {
            global_utilisation: Decimal::ZERO,
            busy_periods: Vec::new(),
            express_multiplier_cap: Decimal::TWO,
        }
    }
}

// ── Customer Price Agreements (owned by `pricing`, NOT `customers`) ──────────

#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum AgreementTarget {
    SpecificCustomer { customer_id: CustomerId },
    TierDefault { tier: CustomerTier },
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CustomerPriceAgreement {
    pub target: AgreementTarget,
    pub currency: Currency,
    pub global_discount: Option<Percentage>,
    #[serde(default)]
    pub category_discounts: BTreeMap<CategoryId, Percentage>,
    #[serde(default)]
    pub material_discounts: BTreeMap<MaterialId, Percentage>,
    #[serde(default)]
    pub fixed_material_rates: BTreeMap<MaterialId, RateModel>,
    #[serde(default)]
    pub finish_discounts: BTreeMap<FinishId, Percentage>,
    pub custom_volume_curves: Option<Vec<VolumeCurve>>,
    pub minimum_order_override: Option<Money>,
}

impl CustomerPriceAgreement {
    /// An agreement with no discounts yet (the Scala defaults).
    pub fn new(target: AgreementTarget, currency: Currency) -> CustomerPriceAgreement {
        CustomerPriceAgreement {
            target,
            currency,
            global_discount: None,
            category_discounts: BTreeMap::new(),
            material_discounts: BTreeMap::new(),
            fixed_material_rates: BTreeMap::new(),
            finish_discounts: BTreeMap::new(),
            custom_volume_curves: None,
            minimum_order_override: None,
        }
    }
}

// ── Promo Codes / Vouchers ───────────────────────────────────────────────────

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum PromoBenefit {
    PercentageOff { percent: Percentage },
    FixedAmountOff { amount: Price },
    FreeDelivery {},
}

/// Eligibility constraints of a promo code. The sets keep their (decode) order like Scala's small sets; their
/// equality ignores the order.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PromoConstraints {
    pub valid_from: Option<Instant>,
    pub valid_until: Option<Instant>,
    pub max_uses: Option<i32>,
    #[serde(default)]
    pub current_uses: i32,
    pub minimum_order_net: Option<Money>,
    #[serde(default)]
    pub allowed_categories: IndexSet<CategoryId>,
    #[serde(default)]
    pub allowed_segments: IndexSet<CustomerSegment>,
    #[serde(default)]
    pub allowed_customer_ids: IndexSet<CustomerId>,
}

mp_shared::named_enum! {
    pub enum PromoLifecycleStatus { Active, Expired, Exhausted, Inactive }
}

/// Scala `Instant.EPOCH` — the "not stamped yet" `createdAt`.
pub const EPOCH: Instant = chrono::DateTime::UNIX_EPOCH;

fn epoch() -> Instant {
    EPOCH
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PromoCode {
    pub id: DiscountCodeId,
    pub code: NonEmptyString,
    pub benefit: PromoBenefit,
    pub constraints: PromoConstraints,
    pub is_active: bool,
    #[serde(default = "epoch")]
    pub created_at: Instant,
}

impl PromoCode {
    pub fn lifecycle_status(&self, now: Instant) -> PromoLifecycleStatus {
        let c = &self.constraints;
        if !self.is_active {
            PromoLifecycleStatus::Inactive
        } else if c.valid_until.is_some_and(|u| u < now) {
            PromoLifecycleStatus::Expired
        } else if c.max_uses.is_some_and(|max| c.current_uses >= max) {
            PromoLifecycleStatus::Exhausted
        } else {
            PromoLifecycleStatus::Active
        }
    }
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PromoContext {
    pub now: Instant,
    pub customer_id: Option<CustomerId>,
    pub customer_segment: Option<CustomerSegment>,
}

impl PromoContext {
    pub fn at(now: Instant) -> PromoContext {
        PromoContext {
            now,
            customer_id: None,
            customer_segment: None,
        }
    }
}

/// Result of evaluating a promo code against an order/cart net subtotal.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PromoEvaluation {
    pub code_id: DiscountCodeId,
    pub code: NonEmptyString,
    pub benefit: PromoBenefit,
    pub discount_net: Money,
    pub free_delivery: bool,
}

/// Effective speed tier multiplier (including live capacity surge) for storefront display.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SpeedMultiplierSummary {
    pub speed: ManufacturingSpeed,
    pub base_multiplier: Decimal,
    pub effective_multiplier: Decimal,
    pub surcharge_percent: Decimal,
}

// ── Language-Independent Structured Quote Output ─────────────────────────────

/// Typed charge classifier (no localized strings in the pricing engine).
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum ChargeKind {
    MaterialCharge {
        material_id: MaterialId,
        stock_format_id: Option<StockFormatId>,
    },
    CuttingCharge {
        cuts_per_sheet: i32,
    },
    InkCharge {
        printing_method_id: PrintingMethodId,
        ink_key: InkBillingKey,
    },
    FinishCharge {
        finish_id: FinishId,
        finish_type_key: String,
    },
    PrintingMethodCharge {
        printing_method_id: PrintingMethodId,
    },
    PrintingProcessCharge {
        process_key: String,
    },
    CategoryCharge {
        category_id: CategoryId,
    },
    FoldCharge {
        fold_key: String,
    },
    BindingCharge {
        binding_key: String,
    },
    VersionChangeCharge {
        extra_versions: i32,
    },
    SpeedAdjustment {
        speed: ManufacturingSpeed,
        effective_multiplier: Decimal,
    },
    SetupFee {
        target: PricingTarget,
    },
    MinimumOrderAdjustment {
        floor_net: Money,
        calculated_net: Money,
    },
    PromoDiscount {
        code_id: DiscountCodeId,
        code: String,
    },
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ChargeLine {
    pub kind: ChargeKind,
    pub component_key: Option<ComponentKey>,
    pub unit_price: Money,
    pub quantity: Decimal,
    pub total: Money,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ComponentQuote {
    pub key: ComponentKey,
    pub material_line: ChargeLine,
    pub cutting_line: Option<ChargeLine>,
    pub ink_line: Option<ChargeLine>,
    #[serde(default)]
    pub finish_lines: Vec<ChargeLine>,
    pub sheets_used: i32,
}

impl ComponentQuote {
    pub fn total_net(&self) -> Money {
        let mut sum = Money::ZERO + self.material_line.total;
        for l in self
            .cutting_line
            .iter()
            .chain(self.ink_line.iter())
            .chain(self.finish_lines.iter())
        {
            sum += l.total;
        }
        sum.rounded()
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TaxSummary {
    pub rate: TaxRate,
    pub net_amount: Money,
    pub tax_amount: Money,
    pub gross_amount: Money,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PriceQuote {
    pub quote_id: QuoteId,
    pub pricelist_id: PricelistId,
    pub pricelist_version: Version,
    pub currency: Currency,
    pub quantity: Quantity,
    pub version_count: VersionCount,
    pub component_quotes: NonEmptyVec<ComponentQuote>,
    #[serde(default)]
    pub order_charges: Vec<ChargeLine>,
    pub variable_subtotal_net: Money,
    pub volume_multiplier: Decimal,
    pub discounted_subtotal_net: Money,
    pub speed_adjustment: Option<ChargeLine>,
    #[serde(default)]
    pub setup_fees: Vec<ChargeLine>,
    pub minimum_adjustment: Option<ChargeLine>,
    pub promo_discount: Option<ChargeLine>,
    pub tax: TaxSummary,
    pub net_total: Money,
    pub gross_total: Money,
    pub calculated_at: Instant,
}

// ── Production Cost & Margin Analysis ────────────────────────────────────────

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CostEntry {
    pub target: PricingTarget,
    pub rate: RateModel,
}

fn decimal_one() -> Decimal {
    Decimal::ONE
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProductionCostSheet {
    pub currency: Currency,
    #[serde(default)]
    pub entries: Vec<CostEntry>,
    #[serde(default = "decimal_one")]
    pub overhead_factor: Decimal,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum MarginWarning {
    BelowProductionCost {
        shortfall: Money,
    },
    LowMargin {
        actual_percent: Percentage,
        threshold_percent: Percentage,
    },
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MarginAnalysis {
    pub production_cost_net: Money,
    pub selling_price_net: Money,
    pub margin_net: Money,
    pub margin_percent: Decimal,
    pub is_below_cost: bool,
    #[serde(default)]
    pub warnings: Vec<MarginWarning>,
}
