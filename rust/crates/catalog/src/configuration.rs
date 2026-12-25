//! Configuration input & resolved output.

use mp_shared::{
    CategoryId, ComponentKey, Dimension2D, Grams, LocalizedString, MaterialId, NonEmptyVec,
    PositiveMm, PrintingMethodId, SquareMeters, StockFormatId, Version,
};
use rust_decimal::Decimal;
use serde::{Deserialize, Serialize};

use crate::{
    ConfigurationId, FinishSelection, InkConfiguration, Material, PrintingMethod, ProductSpecs,
    RuleId, SelectedFinish,
};

/// Print specification attached ONLY to printable components.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PrintSpec {
    pub printing_method: PrintingMethod,
    pub ink: InkConfiguration,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ComponentSelection {
    pub key: ComponentKey,
    pub material_id: MaterialId,
    pub printing_method_id: Option<PrintingMethodId>,
    pub ink_configuration: Option<InkConfiguration>,
    /// Scala default `List.empty`.
    #[serde(default)]
    pub finishes: Vec<FinishSelection>,
}

impl ComponentSelection {
    /// A printed component without finishes.
    pub fn printed(
        key: ComponentKey,
        material_id: MaterialId,
        printing_method_id: PrintingMethodId,
        ink: InkConfiguration,
    ) -> ComponentSelection {
        ComponentSelection {
            key,
            material_id,
            printing_method_id: Some(printing_method_id),
            ink_configuration: Some(ink),
            finishes: Vec::new(),
        }
    }

    /// An unprinted component (no method, no ink, no finishes).
    pub fn unprinted(key: ComponentKey, material_id: MaterialId) -> ComponentSelection {
        ComponentSelection {
            key,
            material_id,
            printing_method_id: None,
            ink_configuration: None,
            finishes: Vec::new(),
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ConfigureProductCmd {
    pub configuration_id: ConfigurationId,
    pub category_id: CategoryId,
    pub components: NonEmptyVec<ComponentSelection>,
    pub specs: ProductSpecs,
}

/// Press-sheet or roll imposition computed once and shared across pricing, weight, and manufacturing.
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum ImpositionResult {
    SheetImposition {
        stock_format_id: StockFormatId,
        sheet_size: Dimension2D,
        pieces_per_sheet: i32,
        sheets_needed: i32,
        guillotine_cuts_per_sheet: i32,
        waste_ratio: Decimal,
    },
    RollImposition {
        stock_format_id: StockFormatId,
        roll_width: PositiveMm,
        pieces_across_roll: i32,
        linear_meters_used: Decimal,
        total_area_sq_m: SquareMeters,
    },
    DiscreteUnit {
        total_units: i32,
    },
}

#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ComponentGeometry {
    pub finished_size: Dimension2D,
    pub flat_size: Dimension2D,
    pub units_per_product: i32,
    pub total_flat_units: i32,
    pub area_per_unit_sq_m: SquareMeters,
    pub perimeter_per_unit_m: Decimal,
    pub imposition: ImpositionResult,
}

#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ComponentWeight {
    pub key: ComponentKey,
    pub weight_per_product: Grams,
    pub total_weight: Grams,
}

#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WeightSummary {
    pub components: NonEmptyVec<ComponentWeight>,
    pub weight_per_product: Grams,
    pub total_weight: Grams,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ConfiguredComponent {
    pub key: ComponentKey,
    pub material: Material,
    pub print: Option<PrintSpec>,
    #[serde(default)]
    pub finishes: Vec<SelectedFinish>,
    pub geometry: ComponentGeometry,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ConfiguredProduct {
    pub id: ConfigurationId,
    pub catalog_version: Version,
    pub ruleset_version: Version,
    pub category_id: CategoryId,
    pub category_name: LocalizedString,
    pub components: NonEmptyVec<ConfiguredComponent>,
    pub specs: ProductSpecs,
    pub weight: Option<WeightSummary>,
}

#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ConfigurationWarning {
    pub rule_id: RuleId,
    pub reason: LocalizedString,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ConfigurationResult {
    pub product: ConfiguredProduct,
    #[serde(default)]
    pub warnings: Vec<ConfigurationWarning>,
}
