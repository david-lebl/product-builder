//! Finishes & schema-validated parameters.

use indexmap::IndexSet;
use mp_shared::{FinishId, LocalizedString};
use rust_decimal::Decimal;
use serde::{Deserialize, Serialize};

mp_shared::named_enum! {
    pub enum FinishCategory { Surface, Decorative, Structural, LargeFormat, Assembly, Packaging }
}

mp_shared::named_enum! {
    /// Also a JSON object key (`Map[FinishType, BigDecimal]` → `{"Scoring": "4"}`).
    pub enum FinishType {
        Lamination, Overlamination, UVCoating, AqueousCoating, SoftTouchCoating, Varnish,
        Embossing, Debossing, FoilStamping, Thermography, EdgePainting, Embroidery,
        DieCut, ContourCut, KissCut, Scoring, Perforation, RoundCorners, Drilling, Numbering, Mounting,
        Grommets, Hem, PolePocket, RopeAccessory,
        HeatTransfer, HardwareAttachment, ProtectivePackaging
    }
}

impl FinishType {
    pub fn category(self) -> FinishCategory {
        use FinishType::*;
        match self {
            Lamination | Overlamination | UVCoating | AqueousCoating | SoftTouchCoating => {
                FinishCategory::Surface
            }
            Embossing | Debossing | FoilStamping | Thermography | EdgePainting | Varnish
            | Embroidery => FinishCategory::Decorative,
            DieCut | ContourCut | KissCut | Scoring | Perforation | RoundCorners | Drilling
            | Numbering | Mounting => FinishCategory::Structural,
            Grommets | Hem | PolePocket | RopeAccessory => FinishCategory::LargeFormat,
            HeatTransfer | HardwareAttachment => FinishCategory::Assembly,
            ProtectivePackaging => FinishCategory::Packaging,
        }
    }
}

mp_shared::named_enum! {
    pub enum FinishSide { Front, Back, Both }
}

/// Single source of truth for how sides work on a finish.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum FinishSidePolicy {
    NotApplicable {},
    Fixed {
        side: FinishSide,
    },
    Selectable {
        #[serde(default)]
        allowed: IndexSet<FinishSide>,
        default: FinishSide,
    },
}

mp_shared::named_enum! {
    pub enum FoilColor { Gold, Silver, Copper, RoseGold, Holographic }
}

/// Parameter schema owned by the `Finish` definition so validation is declarative and exhaustive.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum FinishParamSchema {
    NoParams {},
    RoundCornersSchema {
        #[serde(default)]
        allowed_corner_counts: IndexSet<i32>,
        min_radius_mm: i32,
        max_radius_mm: i32,
    },
    FoilColorSchema {
        #[serde(default)]
        allowed_colors: IndexSet<FoilColor>,
    },
    GrommetSpacingSchema {
        #[serde(default)]
        allowed_spacings_mm: IndexSet<i32>,
    },
    PerforationSchema {
        min_pitch_mm: i32,
        max_pitch_mm: i32,
    },
    LinearLengthSchema {
        min_meters: Decimal,
        max_meters: Decimal,
    },
    CreaseCountSchema {
        min_creases: i32,
        max_creases: i32,
    },
}

impl Default for FinishParamSchema {
    fn default() -> Self {
        FinishParamSchema::NoParams {}
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum FinishParams {
    RoundCorners { corner_count: i32, radius_mm: i32 },
    FoilStamping { color: FoilColor },
    Grommets { spacing_mm: i32 },
    Perforation { pitch_mm: i32 },
    LinearLength { length_meters: Decimal },
    Scoring { crease_count: i32 },
}

impl FinishParams {
    pub fn numeric_metric(&self) -> Option<Decimal> {
        match self {
            FinishParams::Scoring { crease_count } => Some(Decimal::from(*crease_count)),
            FinishParams::Grommets { spacing_mm } => Some(Decimal::from(*spacing_mm)),
            FinishParams::Perforation { pitch_mm } => Some(Decimal::from(*pitch_mm)),
            FinishParams::LinearLength { length_meters } => Some(*length_meters),
            FinishParams::RoundCorners { corner_count, .. } => Some(Decimal::from(*corner_count)),
            FinishParams::FoilStamping { .. } => None,
        }
    }
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Finish {
    pub id: FinishId,
    pub name: LocalizedString,
    pub finish_type: FinishType,
    pub side_policy: FinishSidePolicy,
    /// Scala default `NoParams`.
    #[serde(default)]
    pub param_schema: FinishParamSchema,
    pub description: Option<LocalizedString>,
    /// Scala default `true`.
    #[serde(default = "crate::yes")]
    pub enabled: bool,
}

impl Finish {
    /// The Scala constructor with `paramSchema = NoParams`, no description, enabled.
    pub fn new(
        id: FinishId,
        name: LocalizedString,
        finish_type: FinishType,
        side_policy: FinishSidePolicy,
    ) -> Finish {
        Finish {
            id,
            name,
            finish_type,
            side_policy,
            param_schema: FinishParamSchema::NoParams {},
            description: None,
            enabled: true,
        }
    }
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FinishSelection {
    pub finish_id: FinishId,
    pub requested_side: Option<FinishSide>,
    pub params: Option<FinishParams>,
}

impl FinishSelection {
    /// `FinishSelection(finishId)` (no side, no parameters).
    pub fn new(finish_id: FinishId) -> FinishSelection {
        FinishSelection {
            finish_id,
            requested_side: None,
            params: None,
        }
    }
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SelectedFinish {
    pub finish: Finish,
    pub applied_side: Option<FinishSide>,
    pub params: Option<FinishParams>,
}

impl SelectedFinish {
    pub fn id(&self) -> &FinishId {
        &self.finish.id
    }
    pub fn finish_type(&self) -> FinishType {
        self.finish.finish_type
    }
    /// 2 for `Both` sides, else 1.
    pub fn side_multiplier(&self) -> i32 {
        match self.applied_side {
            Some(FinishSide::Both) => 2,
            _ => 1,
        }
    }
}
