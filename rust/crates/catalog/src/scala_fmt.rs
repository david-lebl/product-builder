//! Scala `toString` of the values interpolated into `InvalidFinishSide` / `InvalidFinishParameters` details
//! (`Set(Front, Both)`, `RoundCornersSchema(Set(2, 4),3,10)`, `Scoring(3)`), so the messages match Scala's.

use indexmap::IndexSet;
use rust_decimal::Decimal;

use crate::{FinishParamSchema, FinishParams, FinishSide, FoilColor};

pub(crate) trait ScalaShow {
    fn show(&self) -> String;
}

impl ScalaShow for i32 {
    fn show(&self) -> String {
        self.to_string()
    }
}

/// Scala `BigDecimal.toString` (plain for every value the catalog handles).
impl ScalaShow for Decimal {
    fn show(&self) -> String {
        self.to_string()
    }
}

impl ScalaShow for FinishSide {
    fn show(&self) -> String {
        self.name().to_string()
    }
}

impl ScalaShow for FoilColor {
    fn show(&self) -> String {
        self.name().to_string()
    }
}

/// Immutable `Set`: `Set(a, b)` up to 4 elements, `HashSet(…)` beyond (Scala's `Set1`…`Set4` vs `HashSet`).
impl<T: ScalaShow> ScalaShow for IndexSet<T> {
    fn show(&self) -> String {
        let prefix = if self.len() <= 4 { "Set" } else { "HashSet" };
        let items: Vec<String> = self.iter().map(ScalaShow::show).collect();
        format!("{prefix}({})", items.join(", "))
    }
}

impl ScalaShow for FinishParams {
    fn show(&self) -> String {
        match self {
            FinishParams::RoundCorners {
                corner_count,
                radius_mm,
            } => format!("RoundCorners({corner_count},{radius_mm})"),
            FinishParams::FoilStamping { color } => format!("FoilStamping({})", color.show()),
            FinishParams::Grommets { spacing_mm } => format!("Grommets({spacing_mm})"),
            FinishParams::Perforation { pitch_mm } => format!("Perforation({pitch_mm})"),
            FinishParams::LinearLength { length_meters } => {
                format!("LinearLength({})", length_meters.show())
            }
            FinishParams::Scoring { crease_count } => format!("Scoring({crease_count})"),
        }
    }
}

impl ScalaShow for FinishParamSchema {
    fn show(&self) -> String {
        match self {
            FinishParamSchema::NoParams {} => "NoParams".to_string(),
            FinishParamSchema::RoundCornersSchema {
                allowed_corner_counts,
                min_radius_mm,
                max_radius_mm,
            } => format!(
                "RoundCornersSchema({},{min_radius_mm},{max_radius_mm})",
                allowed_corner_counts.show()
            ),
            FinishParamSchema::FoilColorSchema { allowed_colors } => {
                format!("FoilColorSchema({})", allowed_colors.show())
            }
            FinishParamSchema::GrommetSpacingSchema {
                allowed_spacings_mm,
            } => format!("GrommetSpacingSchema({})", allowed_spacings_mm.show()),
            FinishParamSchema::PerforationSchema {
                min_pitch_mm,
                max_pitch_mm,
            } => format!("PerforationSchema({min_pitch_mm},{max_pitch_mm})"),
            FinishParamSchema::LinearLengthSchema {
                min_meters,
                max_meters,
            } => format!(
                "LinearLengthSchema({},{})",
                min_meters.show(),
                max_meters.show()
            ),
            FinishParamSchema::CreaseCountSchema {
                min_creases,
                max_creases,
            } => format!("CreaseCountSchema({min_creases},{max_creases})"),
        }
    }
}
