//! Materials & stock formats.

use indexmap::IndexSet;
use mp_shared::{
    Dimension2D, Grams, LocalizedString, MaterialId, NonEmptyVec, NonNegativeMm, PaperWeight,
    PositiveMm, StockFormatId,
};
use serde::{Deserialize, Serialize};

mp_shared::named_enum! {
    pub enum MaterialFamily {
        Paper, Synthetic, Adhesive, Vinyl, Cardboard, RigidBoard, Fabric, Ceramic, Metal, Wood, Hardware
    }
}

mp_shared::named_enum! {
    /// Intrinsic substrate surface coating (distinct from post-press applied finishes).
    pub enum SurfaceCoating {
        Uncoated, CoatedGloss, CoatedSilk, CoatedMatte, NaturalTextured, TransparentFilm, Metallic, Glazed
    }
}

mp_shared::named_enum! {
    pub enum MaterialProperty {
        Recyclable, WaterResistant, TearResistant, SelfAdhesive, Transparent, SmoothSurface, Textured, Writable,
        OutdoorRated, FoodSafe, Carbonless
    }
}

/// Physical weight or thickness representation appropriate to the substrate family.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum MaterialWeight {
    /// Paper, fabric, or vinyl banner grammage (g/m²).
    Grammage { weight: PaperWeight },
    /// Rigid board or plastic sheet thickness (mm) with optional area density for weight estimates.
    Thickness {
        thickness_mm: PositiveMm,
        density_gsm: Option<PaperWeight>,
    },
    /// Fixed weight per discrete blank item (e.g. ceramic mug 320 g, aluminum roll-up stand 2000 g).
    UnitWeight { grams: Grams },
}

impl MaterialWeight {
    pub fn grammage_gsm(&self) -> Option<i32> {
        match self {
            MaterialWeight::Grammage { weight } => Some(weight.gsm()),
            MaterialWeight::Thickness {
                density_gsm: Some(w),
                ..
            } => Some(w.gsm()),
            MaterialWeight::Thickness {
                density_gsm: None, ..
            } => None,
            MaterialWeight::UnitWeight { .. } => None,
        }
    }
}

/// Physical stock/media format owned by the catalog (NOT duplicated across currency pricelists).
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum MediaFormat {
    SheetStock {
        format_id: StockFormatId,
        sheet_size: Dimension2D,
        default_bleed: NonNegativeMm,
        default_gutter: NonNegativeMm,
    },
    RollStock {
        format_id: StockFormatId,
        roll_width: PositiveMm,
        printable_width: PositiveMm,
        max_length: Option<PositiveMm>,
    },
    DiscreteBlank {
        blank_size: Option<Dimension2D>,
    },
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Material {
    pub id: MaterialId,
    pub name: LocalizedString,
    pub family: MaterialFamily,
    pub surface_coating: SurfaceCoating,
    pub weight: MaterialWeight,
    pub stock_formats: NonEmptyVec<MediaFormat>,
    /// Scala default `Set.empty`.
    #[serde(default)]
    pub properties: IndexSet<MaterialProperty>,
    pub description: Option<LocalizedString>,
    /// Scala default `true`.
    #[serde(default = "crate::yes")]
    pub enabled: bool,
}

impl Material {
    /// The Scala constructor with every defaulted field at its default (no properties / description, enabled).
    pub fn new(
        id: MaterialId,
        name: LocalizedString,
        family: MaterialFamily,
        surface_coating: SurfaceCoating,
        weight: MaterialWeight,
        stock_formats: NonEmptyVec<MediaFormat>,
    ) -> Material {
        Material {
            id,
            name,
            family,
            surface_coating,
            weight,
            stock_formats,
            properties: IndexSet::new(),
            description: None,
            enabled: true,
        }
    }
}
