//! Physical product specifications.

use mp_shared::{Dimension2D, Dimension3D, NonNegativeMm, PositiveMm, Quantity, VersionCount};
use serde::{Deserialize, Serialize};

mp_shared::named_enum! {
    pub enum Orientation { Portrait, Landscape }
}

mp_shared::named_enum! {
    pub enum FoldType { Half, Tri, Gate, Accordion, ZFold, RollFold, FrenchFold, CrossFold }
}

impl FoldType {
    /// Number of panels along width and height when unfolded into a flat sheet.
    pub fn panel_layout(self) -> (i32, i32) {
        match self {
            FoldType::Half => (2, 1),
            FoldType::Tri
            | FoldType::Gate
            | FoldType::Accordion
            | FoldType::ZFold
            | FoldType::RollFold => (3, 1),
            FoldType::FrenchFold | FoldType::CrossFold => (2, 2),
        }
    }
}

mp_shared::named_enum! {
    pub enum BindingMethod { SaddleStitch, PerfectBinding, SpiralBinding, WireOBinding, CaseBinding }
}

/// Explicit physical dimension semantics per product archetype.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum ProductDimensions {
    /// Flat sheet or wide-format print (business cards, flyers, banners, roll-up film).
    Flat2D { size: Dimension2D },
    /// Folded piece: `finished_size` is the folded size; flat size is derived via `fold_type.panel_layout()`.
    Folded2D {
        finished_size: Dimension2D,
        fold_type: FoldType,
    },
    /// 3D packaging box with optional exact custom dieline flat size. (`box_size` is the Scala / JSON `box`.)
    Box3D {
        #[serde(rename = "box")]
        box_size: Dimension3D,
        custom_blank_size: Option<Dimension2D>,
    },
    /// Circular item (round stickers, pin badges).
    Circular { diameter: PositiveMm },
    /// Discrete promotional item with a defined print area (T-shirt, mug, tote bag).
    PrintArea {
        area: Dimension2D,
        variant_label: Option<String>,
    },
}

impl ProductDimensions {
    pub fn finished_bounding_box(&self) -> Dimension2D {
        match self {
            ProductDimensions::Flat2D { size } => *size,
            ProductDimensions::Folded2D { finished_size, .. } => *finished_size,
            ProductDimensions::Box3D {
                custom_blank_size: Some(flat),
                ..
            } => *flat,
            ProductDimensions::Box3D {
                box_size,
                custom_blank_size: None,
            } => box_size.approximate_blank_2d(),
            ProductDimensions::Circular { diameter } => Dimension2D::new(*diameter, *diameter),
            ProductDimensions::PrintArea { area, .. } => *area,
        }
    }

    pub fn fold_type_opt(&self) -> Option<FoldType> {
        match self {
            ProductDimensions::Folded2D { fold_type, .. } => Some(*fold_type),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BindingSpec {
    pub method: BindingMethod,
    pub total_pages: i32,
    /// Scala default `false`.
    #[serde(default)]
    pub self_cover: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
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

impl Default for DeliveryFormat {
    fn default() -> Self {
        DeliveryFormat::CutSingles {}
    }
}

fn single_version() -> VersionCount {
    VersionCount::SINGLE
}

/// Typed physical specifications of a product (zero fulfillment/speed fields here).
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProductSpecs {
    pub dimensions: ProductDimensions,
    pub quantity: Quantity,
    /// Scala default `VersionCount.single`.
    #[serde(default = "single_version")]
    pub version_count: VersionCount,
    pub orientation: Option<Orientation>,
    pub bleed: Option<NonNegativeMm>,
    pub binding: Option<BindingSpec>,
    /// Scala default `CutSingles`.
    #[serde(default)]
    pub delivery_format: DeliveryFormat,
}

impl ProductSpecs {
    /// `ProductSpecs(dimensions, quantity)` with every other field at its Scala default.
    pub fn new(dimensions: ProductDimensions, quantity: Quantity) -> ProductSpecs {
        ProductSpecs {
            dimensions,
            quantity,
            version_count: VersionCount::SINGLE,
            orientation: None,
            bleed: None,
            binding: None,
            delivery_format: DeliveryFormat::CutSingles {},
        }
    }
}
