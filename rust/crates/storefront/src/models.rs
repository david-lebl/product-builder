//! Storefront BFF contract models — Scala `modules/storefront/01-c-api` `StorefrontModels.scala` (+ the wire
//! encodings of `StorefrontApiCodecs`).

use std::collections::BTreeMap;

use rust_decimal::Decimal;
use serde::{Deserialize, Serialize};

use mp_artwork::{ArtworkError, ArtworkSubmissionView, ColorSpace, ExtractedFileSpecs, FileUpload};
use mp_catalog::{
    CatalogError, ConfigurationResult, ConfigureProductCmd, PresetId, ProductCatalog,
};
use mp_customers::{CompanyLookupError, CustomerError, CustomerView};
use mp_design::DesignError;
use mp_identity::{AuthSession, IdentityError, SessionToken};
use mp_manufacturing::ManufacturingError;
use mp_ordering::{
    AppliedPromoSnapshot, CartLine, DeliveryOptionChoice, DeliveryOptionQuote, DeliverySelection,
    OrderAccessKey, OrderCustomerSnapshot, OrderError, OrderLineId, OrderStatus, OrderView,
    PaymentInstructions, PaymentMethod, PaymentOption,
};
use mp_pricing::{ChargeKind, ChargeLine, PriceQuote, PricingError, PricingTarget};
use mp_shared::{
    Address, ArtworkId, CategoryId, ComponentKey, Currency, DesignId, Dimension2D, Language,
    ManufacturingSpeed, Money, NonNegativeMm, OrderId, Quantity, decimal,
};

// ── Errors ───────────────────────────────────────────────────────────────────

/// Scala `StorefrontError`. Wire: `{"Case": {…}}` (singleton cases `{"NotACustomerSession": {}}`); the wrapper
/// cases carry the inner error's message.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, thiserror::Error)]
#[serde(rename_all_fields = "camelCase")]
#[error("{}", self.message())]
pub enum StorefrontError {
    CatalogFailure {
        error: CatalogError,
    },
    PricingFailure {
        error: PricingError,
    },
    CustomerFailure {
        error: CustomerError,
    },
    IdentityFailure {
        error: IdentityError,
    },
    ArtworkFailure {
        error: ArtworkError,
    },
    DesignFailure {
        error: DesignError,
    },
    OrderFailure {
        error: OrderError,
    },
    ManufacturingFailure {
        error: ManufacturingError,
    },
    PresetNotFound {
        category_id: CategoryId,
        preset_id: PresetId,
    },
    NotACustomerSession {},
    NotAShopperSession {},
    OrderNotOwned {
        order_id: OrderId,
    },
    OrderAlreadyAcceptedForArtwork {
        order_id: OrderId,
        status: OrderStatus,
    },
    PaymentMethodNotAllowed {
        method: PaymentMethod,
        reason: String,
    },
    UnsupportedCurrencyConversion {
        from: Currency,
        to: Currency,
    },
    DraftArtworkNotOwned {
        artwork_id: ArtworkId,
    },
    CompanyLookupFailure {
        error: CompanyLookupError,
    },
}

impl StorefrontError {
    /// The Scala `message` text.
    pub fn message(&self) -> String {
        use StorefrontError::*;
        match self {
            CatalogFailure { error } => error.message(),
            PricingFailure { error } => error.message(),
            CustomerFailure { error } => error.message(),
            IdentityFailure { error } => error.message(),
            ArtworkFailure { error } => error.message(),
            DesignFailure { error } => error.message(),
            OrderFailure { error } => error.message(),
            ManufacturingFailure { error } => error.message(),
            PresetNotFound {
                category_id,
                preset_id,
            } => format!("Preset '{preset_id}' not found in category '{category_id}'"),
            NotACustomerSession {} => "This requires signing in with a customer account".to_string(),
            NotAShopperSession {} => {
                "Staff sessions cannot use the storefront; continue as a guest or sign in as a customer"
                    .to_string()
            }
            OrderNotOwned { order_id } => {
                format!("Order '{order_id}' does not belong to the signed-in customer")
            }
            OrderAlreadyAcceptedForArtwork { order_id, status } => format!(
                "Artwork uploads are locked for order '{order_id}' because it is already in status {status}"
            ),
            PaymentMethodNotAllowed { method, reason } => {
                format!("Payment method {method} is not allowed: {reason}")
            }
            UnsupportedCurrencyConversion { from, to } => {
                format!("Currency conversion from {from} to {to} is not supported")
            }
            DraftArtworkNotOwned { artwork_id } => {
                format!("Artwork '{artwork_id}' is not a draft of this session")
            }
            CompanyLookupFailure { error } => error.message(),
        }
    }

    /// `IdentityFailure(SessionNotFound)` — the answer for a missing / unknown session.
    pub fn session_not_found() -> StorefrontError {
        StorefrontError::IdentityFailure {
            error: IdentityError::SessionNotFound {},
        }
    }
}

impl mp_api_kernel::server::ApiErrorMessage for StorefrontError {
    fn api_message(&self) -> String {
        self.message()
    }
}

/// Exchange rate quote returned by the storefront currency conversion service.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ExchangeRateQuote {
    pub from: Currency,
    pub to: Currency,
    pub rate: Decimal,
}

// ── Artwork Upload Payload ───────────────────────────────────────────────────

fn d300() -> i32 {
    300
}
fn d3() -> i32 {
    3
}
fn cmyk() -> ColorSpace {
    ColorSpace::CMYK
}
fn yes() -> bool {
    true
}

/// Customer artwork submission (draft or order line): the staged uploads to claim plus the print specifications the
/// client measured. The file's name, format and size come from the verified upload, never from this payload.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ArtworkUploadPayload {
    pub file: FileUpload,
    #[serde(default = "d300")]
    pub resolution_dpi: i32,
    #[serde(default = "d3")]
    pub bleed_mm: i32,
    #[serde(default = "cmyk")]
    pub color_space: ColorSpace,
    pub page_count: Option<i32>,
    #[serde(default = "yes")]
    pub fonts_embedded: bool,
    #[serde(default)]
    pub has_unflattened_transparency: bool,
    pub trim_size_override: Option<Dimension2D>,
    /// When attached from Design Studio, links this draft/order artwork to the source design.
    pub design_id: Option<DesignId>,
}

impl ArtworkUploadPayload {
    /// The payload with every Scala default.
    pub fn new(file: FileUpload) -> ArtworkUploadPayload {
        ArtworkUploadPayload {
            file,
            resolution_dpi: 300,
            bleed_mm: 3,
            color_space: ColorSpace::CMYK,
            page_count: None,
            fonts_embedded: true,
            has_unflattened_transparency: false,
            trim_size_override: None,
            design_id: None,
        }
    }

    pub fn extracted_specs(&self, trim_size: Dimension2D, page_count: i32) -> ExtractedFileSpecs {
        ExtractedFileSpecs {
            resolution_dpi: self.resolution_dpi,
            trim_size,
            bleed: NonNegativeMm::unchecked_int(self.bleed_mm.max(0)),
            color_space: self.color_space,
            page_count,
            fonts_embedded: self.fonts_embedded,
            has_unflattened_transparency: self.has_unflattened_transparency,
        }
    }
}

// ── Product Builder & Dual-Pricing Models ────────────────────────────────────

/// Speed tier option rendered as a card in the Product Builder form.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SpeedTierOption {
    pub speed: ManufacturingSpeed,
    pub available: bool,
    pub unavailable_reason: Option<String>,
    pub base_multiplier: Decimal,
    pub effective_multiplier: Decimal,
    pub surcharge_percent: Decimal,
}

/// Effective quote + optional walk-in comparison quote so logged-in B2B customers see their savings.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DualPriceQuote {
    pub effective_quote: PriceQuote,
    pub walk_in_base_quote: Option<PriceQuote>,
    pub savings_net: Option<Money>,
    pub savings_percent: Option<Decimal>,
}

/// Localized presentation line derived from language-independent `ChargeKind` + `ProductCatalog`.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LocalizedChargeLine {
    pub label: String,
    pub component_key: Option<ComponentKey>,
    pub unit_price: Money,
    pub quantity: Decimal,
    pub total: Money,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProductBuilderQuoteResult {
    pub configuration: ConfigurationResult,
    pub pricing: DualPriceQuote,
    #[serde(default)]
    pub speed_options: Vec<SpeedTierOption>,
    #[serde(default)]
    pub localized_breakdown: Vec<LocalizedChargeLine>,
}

// ── Quantity & Speed Price Matrix (Tier Table) ───────────────────────────────

/// One (quantity, speed) cell inside the Quantity & Speed Price Matrix.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PriceMatrixCell {
    pub speed: ManufacturingSpeed,
    pub available: bool,
    pub unavailable_reason: Option<String>,
    pub net_total: Money,
    pub gross_total: Money,
    pub unit_net: Money,
    pub unit_gross: Money,
}

/// One quantity tier row, with cells for each speed and the volume savings vs the smallest tier's per-piece price.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PriceMatrixRow {
    pub quantity: Quantity,
    #[serde(default)]
    pub cells: Vec<PriceMatrixCell>,
    pub volume_multiplier: Decimal,
    pub savings_vs_smallest_percent: Option<Decimal>,
}

/// Quantity × ManufacturingSpeed price comparison table for a product configuration.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PriceMatrix {
    pub currency: Currency,
    #[serde(default)]
    pub speeds: Vec<ManufacturingSpeed>,
    #[serde(default)]
    pub rows: Vec<PriceMatrixRow>,
}

/// Scala `object PriceMatrixTiers`.
pub struct PriceMatrixTiers;

impl PriceMatrixTiers {
    /// Canonical print-run ladder spanning single-piece large-format runs through high-volume offset runs.
    pub const LADDER: [i32; 13] = [1, 2, 5, 10, 25, 50, 100, 250, 500, 1000, 2500, 5000, 10000];

    /// Picks 5 stable quantity tiers suited to a product's typical run size (`anchor_qty`):
    /// sheet print (100–1,000) → `100 / 250 / 500 / 1,000 / 2,500`; single-unit (1–5) → `1 / 2 / 5 / 10 / 25`;
    /// otherwise the 5 ladder values nearest the anchor in log space, sorted ascending.
    pub fn for_anchor(anchor_qty: i32) -> Vec<Quantity> {
        let clamped = anchor_qty.max(1);
        let ints: Vec<i32> = if (100..=1000).contains(&clamped) {
            vec![100, 250, 500, 1000, 2500]
        } else if clamped <= 5 {
            vec![1, 2, 5, 10, 25]
        } else {
            let dist = |q: i32| ((q as f64).ln() - (clamped as f64).ln()).abs();
            let mut candidates: Vec<i32> = Vec::new();
            for q in std::iter::once(clamped).chain(Self::LADDER) {
                if !candidates.contains(&q) {
                    candidates.push(q);
                }
            }
            // Scala `sortBy` is stable: equal distances keep their order.
            candidates.sort_by(|a, b| dist(*a).total_cmp(&dist(*b)));
            let mut picked: Vec<i32> = candidates.into_iter().take(5).collect();
            picked.sort();
            picked
        };
        ints.into_iter().map(Quantity::unchecked).collect()
    }
}

// ── Auth Models ──────────────────────────────────────────────────────────────

/// The caller's storefront session (guest or signed-in customer) and, when signed in, their customer account.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ShopperSession {
    pub session: AuthSession,
    pub customer: Option<CustomerView>,
}

impl ShopperSession {
    pub fn token(&self) -> &SessionToken {
        &self.session.token
    }

    pub fn is_signed_in(&self) -> bool {
        self.customer.is_some()
    }

    /// The signed-in person's name; empty for a guest.
    pub fn display_name(&self) -> String {
        self.session
            .display_name()
            .map(|n| n.value().to_string())
            .unwrap_or_default()
    }
}

/// A successful sign-in: the customer's session, and the guest cart lines that could not join the customer's cart
/// because it is in another currency (normally none).
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SignedIn {
    pub session: ShopperSession,
    #[serde(default)]
    pub dropped_cart_lines: Vec<CartLine>,
}

/// A cart line re-opened in the configurator ("Edit" / "Copy as alternative").
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CartLineConfiguration {
    pub line_id: OrderLineId,
    pub cmd: ConfigureProductCmd,
    pub speed: ManufacturingSpeed,
    pub copies: Quantity,
    #[serde(default)]
    pub artworks: BTreeMap<ComponentKey, ArtworkSubmissionView>,
    pub production_note: Option<String>,
}

// ── Checkout & Order History Models ──────────────────────────────────────────

pub(crate) fn standard() -> ManufacturingSpeed {
    ManufacturingSpeed::Standard
}
pub(crate) fn one() -> Quantity {
    Quantity::ONE
}

/// A single "buy now" item. Carries only the configuration — never a price: it is re-configured and re-priced
/// server-side on every options / preview / submit call.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct QuickOrderItem {
    pub cmd: ConfigureProductCmd,
    pub currency: Currency,
    #[serde(default = "standard")]
    pub speed: ManufacturingSpeed,
    #[serde(default = "one")]
    pub copies: Quantity,
    #[serde(default)]
    pub artwork_ids: BTreeMap<ComponentKey, ArtworkId>,
    pub production_note: Option<String>,
}

impl QuickOrderItem {
    /// The item with the Scala defaults (standard speed, one copy, no artworks, no note).
    pub fn new(cmd: ConfigureProductCmd, currency: Currency) -> QuickOrderItem {
        QuickOrderItem {
            cmd,
            currency,
            speed: ManufacturingSpeed::Standard,
            copies: Quantity::ONE,
            artwork_ids: BTreeMap::new(),
            production_note: None,
        }
    }
}

/// Checkout either consumes the session shopper's cart (clearing it on submit) or orders a single quick item.
/// JSON: `{"FromCart": {}}` / `{"QuickSingleLine": {"item": …}}`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
#[allow(clippy::large_enum_variant)]
pub enum CheckoutSource {
    FromCart {},
    QuickSingleLine { item: QuickOrderItem },
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CheckoutPrefill {
    pub customer: Option<CustomerView>,
    pub billing_address: Option<Address>,
    #[serde(default)]
    pub shipping_addresses: Vec<Address>,
    pub invoice_approved: bool,
    pub invoice_due_days: Option<i32>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CheckoutOptionsView {
    pub prefill: CheckoutPrefill,
    #[serde(default)]
    pub delivery_options: Vec<DeliveryOptionQuote>,
    #[serde(default)]
    pub payment_options: Vec<PaymentOption>,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CheckoutPreview {
    #[serde(default)]
    pub lines: Vec<CartLine>,
    pub currency: Currency,
    pub items_net_total: Money,
    pub promo_discount_net: Money,
    pub applied_promo: Option<AppliedPromoSnapshot>,
    pub delivery: Option<DeliverySelection>,
    pub shipping_net: Money,
    pub tax_total: Money,
    pub grand_total_gross: Money,
    pub total_weight_grams: Option<Decimal>,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SubmitCheckoutCmd {
    pub source: CheckoutSource,
    pub customer: OrderCustomerSnapshot,
    pub billing_address: Address,
    pub delivery_choice: DeliveryOptionChoice,
    pub payment_method: PaymentMethod,
    pub promo_code: Option<String>,
    pub customer_note: Option<String>,
}

/// How a storefront caller reaches one placed order: as the signed-in customer who placed it, or — a guest order —
/// through the secret key of the link e-mailed with it (any storefront session holding it may follow the order).
/// No wire form (the HTTP layer maps it to `/me/orders/{id}` or `/order-link` + `X-Order-Key`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum OrderAccess {
    Mine(OrderId),
    Link(OrderAccessKey),
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CheckoutConfirmation {
    pub order: OrderView,
    pub payment_instructions: PaymentInstructions,
}

// ── Pure Localized Charge Formatter (BFF Presentation Layer) ─────────────────

/// Scala `object ChargeFormatter`.
pub struct ChargeFormatter;

impl ChargeFormatter {
    pub fn format_quote(
        quote: &PriceQuote,
        catalog: &ProductCatalog,
        lang: Language,
    ) -> Vec<LocalizedChargeLine> {
        let mut out = Vec::new();
        for cq in quote.component_quotes.iter() {
            let lines = std::iter::once(&cq.material_line)
                .chain(cq.cutting_line.iter())
                .chain(cq.ink_line.iter())
                .chain(cq.finish_lines.iter());
            out.extend(lines.map(|l| Self::to_localized(l, catalog, lang)));
        }
        let rest = quote
            .order_charges
            .iter()
            .chain(quote.speed_adjustment.iter())
            .chain(quote.setup_fees.iter())
            .chain(quote.minimum_adjustment.iter())
            .chain(quote.promo_discount.iter());
        out.extend(rest.map(|l| Self::to_localized(l, catalog, lang)));
        out
    }

    pub fn to_localized(
        line: &ChargeLine,
        catalog: &ProductCatalog,
        lang: Language,
    ) -> LocalizedChargeLine {
        LocalizedChargeLine {
            label: Self::label_for(&line.kind, catalog, lang),
            component_key: line.component_key.clone(),
            unit_price: line.unit_price,
            quantity: line.quantity,
            total: line.total,
        }
    }

    pub fn label_for(kind: &ChargeKind, catalog: &ProductCatalog, lang: Language) -> String {
        let is_cs = lang == Language::Cs;
        let method_name = |id: &mp_shared::PrintingMethodId| {
            catalog
                .printing_methods
                .get(id)
                .map(|m| m.name.get(lang).to_string())
                .unwrap_or_else(|| id.value().to_string())
        };
        match kind {
            ChargeKind::MaterialCharge { material_id, .. } => catalog
                .materials
                .get(material_id)
                .map(|m| m.name.get(lang).to_string())
                .unwrap_or_else(|| material_id.value().to_string()),
            ChargeKind::CuttingCharge { cuts_per_sheet } => {
                if is_cs {
                    format!("Řezání ({cuts_per_sheet} řezů/arch)")
                } else {
                    format!("Guillotine cutting ({cuts_per_sheet} cuts/sheet)")
                }
            }
            ChargeKind::InkCharge {
                printing_method_id,
                ink_key,
            } => {
                let pm = method_name(printing_method_id);
                if is_cs {
                    format!("Tisk {pm} ({})", ink_key.notation())
                } else {
                    format!("{pm} ink ({})", ink_key.notation())
                }
            }
            ChargeKind::FinishCharge {
                finish_id,
                finish_type_key,
            } => catalog
                .finishes
                .get(finish_id)
                .map(|f| f.name.get(lang).to_string())
                .unwrap_or_else(|| finish_type_key.clone()),
            ChargeKind::PrintingMethodCharge { printing_method_id } => {
                method_name(printing_method_id)
            }
            ChargeKind::PrintingProcessCharge { process_key } => {
                if is_cs {
                    format!("Tiskový proces ({process_key})")
                } else {
                    format!("Printing process ({process_key})")
                }
            }
            ChargeKind::CategoryCharge { category_id } => catalog
                .categories
                .get(category_id)
                .map(|c| c.name.get(lang).to_string())
                .unwrap_or_else(|| category_id.value().to_string()),
            ChargeKind::FoldCharge { fold_key } => {
                if is_cs {
                    format!("Skládání ({fold_key})")
                } else {
                    format!("Folding ({fold_key})")
                }
            }
            ChargeKind::BindingCharge { binding_key } => {
                if is_cs {
                    format!("Vazba ({binding_key})")
                } else {
                    format!("Binding ({binding_key})")
                }
            }
            ChargeKind::VersionChangeCharge { extra_versions } => {
                if is_cs {
                    format!("Změna grafické verze (+{extra_versions})")
                } else {
                    format!("Artwork version change (+{extra_versions})")
                }
            }
            ChargeKind::SpeedAdjustment {
                speed,
                effective_multiplier,
            } => {
                let pct = decimal::round_half_up(
                    (*effective_multiplier - Decimal::ONE) * Decimal::ONE_HUNDRED,
                    0,
                );
                let sign = if pct >= Decimal::ZERO {
                    format!("+{}%", decimal::plain(&pct))
                } else {
                    format!("{}%", decimal::plain(&pct))
                };
                if is_cs {
                    format!("Rychlost výroby ({speed:?}, {sign})")
                } else {
                    format!("Production speed ({speed:?}, {sign})")
                }
            }
            ChargeKind::SetupFee { target } => {
                let target_label = match target {
                    PricingTarget::FinishRate { finish_id, .. } => catalog
                        .finishes
                        .get(finish_id)
                        .map(|f| f.name.get(lang).to_string())
                        .unwrap_or_else(|| finish_id.value().to_string()),
                    PricingTarget::FinishTypeRate {
                        finish_type_key, ..
                    } => finish_type_key.clone(),
                    PricingTarget::PrintingMethodRate { printing_method_id } => {
                        method_name(printing_method_id)
                    }
                    PricingTarget::FoldRate { fold_key } => fold_key.clone(),
                    PricingTarget::BindingRate { binding_key } => binding_key.clone(),
                    other => other.to_string(),
                };
                if is_cs {
                    format!("Příprava výroby — {target_label}")
                } else {
                    format!("Setup fee — {target_label}")
                }
            }
            ChargeKind::MinimumOrderAdjustment { floor_net, .. } => {
                let floor = decimal::plain(&floor_net.value());
                if is_cs {
                    format!("Dorovnání minimální objednávky ({floor})")
                } else {
                    format!("Minimum order adjustment ({floor})")
                }
            }
            ChargeKind::PromoDiscount { code, .. } => {
                if is_cs {
                    format!("Slevový kód {code}")
                } else {
                    format!("Promo code {code}")
                }
            }
        }
    }
}
