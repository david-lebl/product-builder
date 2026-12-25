//! Unified component-scoped compatibility rules.

use std::ops::{BitAnd, BitOr, Not};

use indexmap::IndexSet;
use mp_shared::{
    CategoryId, ComponentKey, Dimension2D, FinishId, LocalizedString, MaterialId, PositiveMm,
    PrintingMethodId, Version,
};
use rust_decimal::Decimal;
use serde::{Deserialize, Serialize};

use crate::{
    BindingMethod, FinishCategory, FinishType, FoldType, MaterialFamily, MaterialProperty,
    PrintingProcessType, ProcessInk, RuleId, SpecialInk, SurfaceCoating,
};

mp_shared::named_enum! {
    pub enum RuleSeverity {
        /// Blocks configuration and checkout.
        Error,
        /// Non-blocking advisory shown to customer / prepress.
        Warning
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum RuleScope {
    Global {},
    Category { category_id: CategoryId },
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum DimensionPredicate {
    MinSize {
        min_width: PositiveMm,
        min_height: PositiveMm,
    },
    MaxSize {
        max_width: PositiveMm,
        max_height: PositiveMm,
    },
    IsSquare {},
    AllowedExactSizes {
        #[serde(default)]
        sizes: IndexSet<Dimension2D>,
    },
}

#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum QuantityPredicate {
    MinQuantity { min: i32 },
    MaxQuantity { max: i32 },
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum BindingPredicate {
    AllowedMethods {
        #[serde(default)]
        methods: IndexSet<BindingMethod>,
    },
    MethodIn {
        #[serde(default)]
        methods: IndexSet<BindingMethod>,
    },
    MinPages {
        min: i32,
    },
    MaxPages {
        max: i32,
    },
    PagesDivisibleBy {
        divisor: i32,
    },
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum FoldPredicate {
    AllowedFolds {
        #[serde(default)]
        folds: IndexSet<FoldType>,
    },
    FoldIs {
        fold: FoldType,
    },
}

/// Predicates evaluated against a single component. Combine with `&`, `|` and `!` (Scala `&&`, `||`, `unary_!`).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum ComponentPredicate {
    AnyComponent {},
    KeyIs {
        key: ComponentKey,
    },
    MaterialIs {
        material_id: MaterialId,
    },
    MaterialFamilyIs {
        family: MaterialFamily,
    },
    SurfaceCoatingIs {
        coating: SurfaceCoating,
    },
    HasMaterialProperty {
        property: MaterialProperty,
    },
    MinGrammage {
        min_gsm: i32,
    },
    MaxGrammage {
        max_gsm: i32,
    },
    HasFinish {
        finish_id: FinishId,
    },
    HasFinishType {
        finish_type: FinishType,
    },
    FinishCategoryCountAtMost {
        category: FinishCategory,
        max_count: i32,
    },
    FinishParamMax {
        finish_type: FinishType,
        max_value: Decimal,
    },
    HasPrintingProcess {
        process_type: PrintingProcessType,
    },
    HasPrintingMethod {
        method_id: PrintingMethodId,
    },
    AllowedProcessInks {
        #[serde(default)]
        inks: IndexSet<ProcessInk>,
    },
    HasSpecialInk {
        ink: SpecialInk,
    },
    MaxColorsPerSide {
        max: i32,
    },
    IsSingleSided {},
    IsPrintable {},
    And {
        left: Box<ComponentPredicate>,
        right: Box<ComponentPredicate>,
    },
    Or {
        left: Box<ComponentPredicate>,
        right: Box<ComponentPredicate>,
    },
    Not {
        inner: Box<ComponentPredicate>,
    },
}

impl BitAnd for ComponentPredicate {
    type Output = ComponentPredicate;
    fn bitand(self, other: ComponentPredicate) -> ComponentPredicate {
        ComponentPredicate::And {
            left: Box::new(self),
            right: Box::new(other),
        }
    }
}
impl BitOr for ComponentPredicate {
    type Output = ComponentPredicate;
    fn bitor(self, other: ComponentPredicate) -> ComponentPredicate {
        ComponentPredicate::Or {
            left: Box::new(self),
            right: Box::new(other),
        }
    }
}
impl Not for ComponentPredicate {
    type Output = ComponentPredicate;
    fn not(self) -> ComponentPredicate {
        ComponentPredicate::Not {
            inner: Box::new(self),
        }
    }
}

/// Predicates evaluated against an entire product configuration with explicit component quantifiers.
/// Combine with `&`, `|` and `!`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum ConfigPredicate {
    Always {},
    ForAllComponents {
        predicate: ComponentPredicate,
    },
    ExistsComponent {
        predicate: ComponentPredicate,
    },
    ForComponent {
        key: ComponentKey,
        predicate: ComponentPredicate,
    },
    DimensionCheck {
        predicate: DimensionPredicate,
    },
    QuantityCheck {
        predicate: QuantityPredicate,
    },
    BindingCheck {
        predicate: BindingPredicate,
    },
    FoldCheck {
        predicate: FoldPredicate,
    },
    And {
        left: Box<ConfigPredicate>,
        right: Box<ConfigPredicate>,
    },
    Or {
        left: Box<ConfigPredicate>,
        right: Box<ConfigPredicate>,
    },
    Not {
        inner: Box<ConfigPredicate>,
    },
}

impl BitAnd for ConfigPredicate {
    type Output = ConfigPredicate;
    fn bitand(self, other: ConfigPredicate) -> ConfigPredicate {
        ConfigPredicate::And {
            left: Box::new(self),
            right: Box::new(other),
        }
    }
}
impl BitOr for ConfigPredicate {
    type Output = ConfigPredicate;
    fn bitor(self, other: ConfigPredicate) -> ConfigPredicate {
        ConfigPredicate::Or {
            left: Box::new(self),
            right: Box::new(other),
        }
    }
}
impl Not for ConfigPredicate {
    type Output = ConfigPredicate;
    fn not(self) -> ConfigPredicate {
        ConfigPredicate::Not {
            inner: Box::new(self),
        }
    }
}

/// Implication rule: `if (when) then (must_hold)` with localized reason and severity.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CompatibilityRule {
    pub id: RuleId,
    pub scope: RuleScope,
    pub severity: RuleSeverity,
    pub when: ConfigPredicate,
    pub must_hold: ConfigPredicate,
    pub reason: LocalizedString,
    /// Scala default `true`.
    #[serde(default = "crate::yes")]
    pub enabled: bool,
}

/// The active compatibility ruleset document (JSONB `catalog.documents['ruleset']`).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CompatibilityRuleset {
    pub version: Version,
    #[serde(default)]
    pub rules: Vec<CompatibilityRule>,
}
