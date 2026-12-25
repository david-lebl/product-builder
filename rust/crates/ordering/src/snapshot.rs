//! Immutable order snapshots (Scala `OrderingApi.scala`, "Immutable Order Snapshots"): the frozen production
//! specification and valuation persisted with a cart / order line. These types mirror the catalog's configuration
//! model so an order line carries the complete production specification without `ordering` depending on `catalog`
//! (translated by the BFF ACLs).
//!
//! Scala nests some enums in companion objects (`FinishSnapshot.Side`); here they live in the modules
//! [`finish_snapshot`], [`side_ink_snapshot`] and [`product_spec_snapshot`] (`finish_snapshot::Side`).

use std::collections::BTreeSet;

use serde::{Deserialize, Serialize};

use mp_shared::{
    CategoryId, ComponentKey, Currency, Dimension2D, DiscountCodeId, FinishId, LocalizedString,
    MaterialId, Money, NonEmptyString, NonEmptyVec, NonNegativeMm, PricelistId, PrintingMethodId,
    QuoteId, TaxRate, Version,
};

// ── Finishes ─────────────────────────────────────────────────────────────────

/// Scala `object FinishSnapshot` (nested enums).
pub mod finish_snapshot {
    use rust_decimal::Decimal;
    use serde::{Deserialize, Serialize};

    mp_shared::named_enum! {
        pub enum Side { Front, Back, Both }
    }

    mp_shared::named_enum! {
        pub enum FoilColor { Gold, Silver, Copper, RoseGold, Holographic }
    }

    /// Finish settings. JSON: `{"RoundCorners": {"cornerCount": 4, "radiusMm": 3}}`.
    #[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
    #[serde(rename_all_fields = "camelCase")]
    pub enum Params {
        RoundCorners { corner_count: i32, radius_mm: i32 },
        FoilStamping { color: FoilColor },
        Grommets { spacing_mm: i32 },
        Perforation { pitch_mm: i32 },
        LinearLength { length_meters: Decimal },
        Scoring { crease_count: i32 },
    }
}

/// Frozen finish selection of a component: which finish, on which side, with which settings.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FinishSnapshot {
    pub finish_id: FinishId,
    pub name: LocalizedString,
    /// Catalog `FinishType` key (e.g. `Lamination`, `RoundCorners`).
    pub finish_type: String,
    /// `None` when the finish has no side (e.g. die cut, grommets).
    pub side: Option<finish_snapshot::Side>,
    /// `None` when the finish takes no settings.
    pub params: Option<finish_snapshot::Params>,
}

// ── Inks ─────────────────────────────────────────────────────────────────────

/// Scala `object SideInkSnapshot` (nested enums).
pub mod side_ink_snapshot {
    use serde::{Deserialize, Serialize};

    /// Process colour of one side. JSON: `{"CMYK": {}}`, `{"ExtendedGamut": {"channels": 7}}`.
    #[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
    #[serde(rename_all_fields = "camelCase")]
    #[allow(clippy::upper_case_acronyms)]
    pub enum Process {
        None {},
        Grayscale {},
        CMYK {},
        ExtendedGamut { channels: i32 },
    }

    impl Process {
        pub fn channel_count(&self) -> i32 {
            match self {
                Process::None {} => 0,
                Process::Grayscale {} => 1,
                Process::CMYK {} => 4,
                Process::ExtendedGamut { channels } => *channels,
            }
        }
    }

    mp_shared::named_enum! {
        /// Declared in the catalog's `SpecialInk` order (the notation sorts by it). JSON: the case name.
        pub enum SpecialInk { White, MetallicGold, MetallicSilver, ClearSpotVarnish, Fluorescent }
    }

    impl SpecialInk {
        /// Notation code (`W`, `Au`, `Ag`, `V`, `Fl`).
        pub fn code(self) -> &'static str {
            match self {
                SpecialInk::White => "W",
                SpecialInk::MetallicGold => "Au",
                SpecialInk::MetallicSilver => "Ag",
                SpecialInk::ClearSpotVarnish => "V",
                SpecialInk::Fluorescent => "Fl",
            }
        }
    }
}

/// Frozen ink channels of one printed side (mirror of the catalog `SideInk`). Kept structured, not as a notation
/// string, because notations are ambiguous (`4` is CMYK or four spot colours) and a cart line must be re-openable
/// in the configurator exactly as it was configured.
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SideInkSnapshot {
    pub process: side_ink_snapshot::Process,
    #[serde(default)]
    pub spot_colors: i32,
    /// A Scala `Set`; kept in declaration order (the notation's order).
    #[serde(default)]
    pub special_inks: BTreeSet<side_ink_snapshot::SpecialInk>,
}

impl SideInkSnapshot {
    pub fn new(process: side_ink_snapshot::Process) -> SideInkSnapshot {
        SideInkSnapshot {
            process,
            spot_colors: 0,
            special_inks: BTreeSet::new(),
        }
    }

    pub fn blank() -> SideInkSnapshot {
        SideInkSnapshot::new(side_ink_snapshot::Process::None {})
    }

    pub fn grayscale() -> SideInkSnapshot {
        SideInkSnapshot::new(side_ink_snapshot::Process::Grayscale {})
    }

    pub fn cmyk() -> SideInkSnapshot {
        SideInkSnapshot::new(side_ink_snapshot::Process::CMYK {})
    }

    pub fn total_channels(&self) -> i32 {
        self.process.channel_count() + self.spot_colors.max(0) + self.special_inks.len() as i32
    }

    pub fn is_blank(&self) -> bool {
        self.total_channels() == 0
    }

    /// Same notation as the catalog `SideInk` (`4`, `4+W`, `1`, `0`).
    pub fn notation(&self) -> String {
        let base = self.process.channel_count() + self.spot_colors.max(0);
        if self.special_inks.is_empty() {
            base.to_string()
        } else {
            let codes: Vec<&str> = self.special_inks.iter().map(|s| s.code()).collect();
            format!("{base}+{}", codes.join("+"))
        }
    }
}

/// Frozen ink configuration of a printed component (mirror of the catalog `InkConfiguration`).
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct InkSnapshot {
    pub front: SideInkSnapshot,
    pub back: SideInkSnapshot,
}

impl InkSnapshot {
    pub fn cmyk4_0() -> InkSnapshot {
        InkSnapshot {
            front: SideInkSnapshot::cmyk(),
            back: SideInkSnapshot::blank(),
        }
    }

    pub fn cmyk4_4() -> InkSnapshot {
        InkSnapshot {
            front: SideInkSnapshot::cmyk(),
            back: SideInkSnapshot::cmyk(),
        }
    }

    pub fn notation(&self) -> String {
        format!("{}/{}", self.front.notation(), self.back.notation())
    }

    pub fn is_double_sided(&self) -> bool {
        !self.back.is_blank()
    }
}

// ── Components & product ─────────────────────────────────────────────────────

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ComponentSnapshot {
    pub key: ComponentKey,
    pub material_id: MaterialId,
    pub material_name: LocalizedString,
    pub printing_method_id: Option<PrintingMethodId>,
    /// `None` for unprinted components.
    pub ink: Option<InkSnapshot>,
    #[serde(default)]
    pub finishes: Vec<FinishSnapshot>,
    pub flat_size: Dimension2D,
    pub finished_size: Dimension2D,
    pub sheets_used: i32,
}

impl ComponentSnapshot {
    pub fn ink_notation(&self) -> Option<String> {
        self.ink.as_ref().map(InkSnapshot::notation)
    }

    pub fn is_double_sided_print(&self) -> bool {
        self.ink.as_ref().is_some_and(InkSnapshot::is_double_sided)
    }

    /// Whether the customer has to supply artwork for this component.
    pub fn is_printed(&self) -> bool {
        self.ink
            .as_ref()
            .is_some_and(|i| !i.front.is_blank() || !i.back.is_blank())
    }
}

/// Scala `object ProductSpecSnapshot` (nested types).
pub mod product_spec_snapshot {
    use mp_shared::{Dimension2D, Dimension3D, PositiveMm};
    use serde::{Deserialize, Serialize};

    mp_shared::named_enum! {
        pub enum Orientation { Portrait, Landscape }
    }

    mp_shared::named_enum! {
        pub enum FoldType { Half, Tri, Gate, Accordion, ZFold, RollFold, FrenchFold, CrossFold }
    }

    /// JSON: `{"Flat2D": {"size": {…}}}`, `{"Box3D": {"box": {…}, "customBlankSize"?: {…}}}`, …
    #[serde_with::skip_serializing_none]
    #[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
    #[serde(rename_all_fields = "camelCase")]
    pub enum Dimensions {
        Flat2D {
            size: Dimension2D,
        },
        Folded2D {
            finished_size: Dimension2D,
            fold_type: FoldType,
        },
        Box3D {
            #[serde(rename = "box")]
            box_: Dimension3D,
            #[serde(default)]
            custom_blank_size: Option<Dimension2D>,
        },
        Circular {
            diameter: PositiveMm,
        },
        PrintArea {
            area: Dimension2D,
            #[serde(default)]
            variant_label: Option<String>,
        },
    }

    mp_shared::named_enum! {
        pub enum BindingMethod { SaddleStitch, PerfectBinding, SpiralBinding, WireOBinding, CaseBinding }
    }

    #[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
    #[serde(rename_all = "camelCase")]
    pub struct Binding {
        pub method: BindingMethod,
        pub total_pages: i32,
        pub self_cover: bool,
    }

    /// JSON: `{"CutSingles": {}}`, `{"RollLabels": {"coreDiameterMm": 76, "unwindDirection": 1}}`, …
    #[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
    #[serde(rename_all_fields = "camelCase")]
    pub enum DeliveryFormat {
        CutSingles {},
        KissCutSheets {},
        RollLabels {
            core_diameter_mm: i32,
            unwind_direction: i32,
        },
        PackedUnits {},
    }
}

/// Frozen physical specification of the ordered product (catalog `ProductSpecs` without quantity/versions, which
/// live on the line itself).
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProductSpecSnapshot {
    pub dimensions: product_spec_snapshot::Dimensions,
    /// `None` for products without an orientation (e.g. circular, packaging).
    pub orientation: Option<product_spec_snapshot::Orientation>,
    /// Effective bleed: the customer's choice or the default for the printing process, resolved when frozen.
    pub bleed: NonNegativeMm,
    /// `None` for unbound products.
    pub binding: Option<product_spec_snapshot::Binding>,
    pub delivery_format: product_spec_snapshot::DeliveryFormat,
}

/// Frozen product specification snapshot persisted with an order line (JSONB `product` column).
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProductSnapshot {
    pub category_id: CategoryId,
    pub category_name: LocalizedString,
    pub catalog_version: Version,
    pub components: NonEmptyVec<ComponentSnapshot>,
    pub specs: ProductSpecSnapshot,
    pub summary_notes: Option<String>,
}

impl ProductSnapshot {
    /// The component with `key`, else the first one.
    pub fn component(&self, key: &ComponentKey) -> &ComponentSnapshot {
        self.components
            .iter()
            .find(|c| &c.key == key)
            .unwrap_or_else(|| self.components.first())
    }

    pub fn bleed(&self) -> NonNegativeMm {
        self.specs.bleed
    }

    /// Pages the customer's artwork for `key` must have: the bound page count for a booklet body (minus a separate
    /// 4-page cover), otherwise one page per printed side.
    pub fn expected_artwork_pages(&self, key: &ComponentKey) -> i32 {
        let comp = self.component(key);
        let sides = if comp.is_double_sided_print() { 2 } else { 1 };
        match &self.specs.binding {
            Some(b) if comp.key == ComponentKey::body() => {
                let cover_pages = if b.self_cover { 0 } else { 4 };
                (b.total_pages - cover_pages).max(1)
            }
            _ => sides,
        }
    }
}

// ── Valuation ────────────────────────────────────────────────────────────────

/// Frozen commercial valuation snapshot persisted with an order line (per 1 copy/set).
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LinePriceSnapshot {
    pub quote_id: QuoteId,
    pub pricelist_id: PricelistId,
    pub pricelist_version: Version,
    pub currency: Currency,
    pub net_amount: Money,
    pub tax_rate: TaxRate,
    pub tax_amount: Money,
    pub gross_amount: Money,
}

/// Frozen cart/order-level promo code discount snapshot (validated by `pricing`).
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AppliedPromoSnapshot {
    pub code_id: DiscountCodeId,
    pub code: NonEmptyString,
    pub discount_net: Money,
    #[serde(default)]
    pub free_delivery: bool,
}
