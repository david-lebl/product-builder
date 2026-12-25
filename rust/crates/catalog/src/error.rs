//! Typed domain errors for the Catalog & Configuration bounded context (Scala `CatalogError.scala`).

use mp_shared::validation::IntoErrors;
use mp_shared::{
    CategoryId, ComponentKey, Dimension2D, FinishId, Language, LocalizedString, MaterialId,
    NonEmptyVec, PrintingMethodId,
};
use serde::{Deserialize, Serialize};

use crate::{RuleId, SpecialInk};

/// JSON: wrapped (`{"CategoryNotFound":{"categoryId":"cat-x"}}`). [`message`](CatalogError::message) is the Scala
/// `message` text (also `Display`).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, thiserror::Error)]
#[serde(rename_all_fields = "camelCase")]
#[error("{}", self.message())]
pub enum CatalogError {
    CategoryNotFound {
        category_id: CategoryId,
    },
    MaterialNotFound {
        material_id: MaterialId,
    },
    FinishNotFound {
        finish_id: FinishId,
    },
    PrintingMethodNotFound {
        method_id: PrintingMethodId,
    },
    CategoryDisabled {
        category_id: CategoryId,
    },
    MaterialDisabled {
        material_id: MaterialId,
    },
    FinishDisabled {
        finish_id: FinishId,
    },
    PrintingMethodDisabled {
        method_id: PrintingMethodId,
    },
    MissingRequiredComponent {
        category_id: CategoryId,
        key: ComponentKey,
    },
    UnexpectedComponent {
        category_id: CategoryId,
        key: ComponentKey,
    },
    DuplicateComponent {
        key: ComponentKey,
    },
    MaterialNotAllowed {
        category_id: CategoryId,
        key: ComponentKey,
        material_id: MaterialId,
    },
    FinishNotAllowed {
        category_id: CategoryId,
        key: ComponentKey,
        finish_id: FinishId,
    },
    PrintingMethodNotAllowed {
        category_id: CategoryId,
        key: ComponentKey,
        method_id: PrintingMethodId,
    },
    MissingPrintSpec {
        key: ComponentKey,
    },
    UnexpectedPrintSpec {
        key: ComponentKey,
    },
    InkExceedsMethodColorLimit {
        method_id: PrintingMethodId,
        key: ComponentKey,
        actual: i32,
        max_allowed: i32,
    },
    DoubleSidedNotSupported {
        method_id: PrintingMethodId,
        key: ComponentKey,
    },
    UnsupportedSpecialInk {
        method_id: PrintingMethodId,
        key: ComponentKey,
        ink: SpecialInk,
    },
    InvalidFinishSide {
        finish_id: FinishId,
        detail: String,
    },
    InvalidFinishParameters {
        finish_id: FinishId,
        detail: String,
    },
    MissingRequiredSpecification {
        category_id: CategoryId,
        spec_name: String,
    },
    FlatSizeExceedsAllStockFormats {
        key: ComponentKey,
        material_id: MaterialId,
        flat_size: Dimension2D,
    },
    RuleViolation {
        rule_id: RuleId,
        reason: LocalizedString,
    },
    RuleNotFound {
        rule_id: RuleId,
    },
    EntityInUse {
        entity_type: String,
        entity_id: String,
        #[serde(default)]
        used_by: Vec<String>,
    },
    ConfigurationValidationFailed {
        errors: NonEmptyVec<CatalogError>,
    },
}

impl CatalogError {
    /// The Scala `message` text.
    pub fn message(&self) -> String {
        use CatalogError::*;
        match self {
            CategoryNotFound { category_id } => format!("Category '{category_id}' not found"),
            MaterialNotFound { material_id } => format!("Material '{material_id}' not found"),
            FinishNotFound { finish_id } => format!("Finish '{finish_id}' not found"),
            PrintingMethodNotFound { method_id } => {
                format!("Printing method '{method_id}' not found")
            }
            CategoryDisabled { category_id } => {
                format!("Category '{category_id}' is currently disabled")
            }
            MaterialDisabled { material_id } => {
                format!("Material '{material_id}' is currently disabled")
            }
            FinishDisabled { finish_id } => format!("Finish '{finish_id}' is currently disabled"),
            PrintingMethodDisabled { method_id } => {
                format!("Printing method '{method_id}' is currently disabled")
            }
            MissingRequiredComponent { category_id, key } => {
                format!("Category '{category_id}' requires component '{key}'")
            }
            UnexpectedComponent { category_id, key } => {
                format!("Component '{key}' is not defined for category '{category_id}'")
            }
            DuplicateComponent { key } => format!("Duplicate component '{key}' in configuration"),
            MaterialNotAllowed {
                category_id,
                key,
                material_id,
            } => format!("Material '{material_id}' is not allowed for '{category_id}/{key}'"),
            FinishNotAllowed {
                category_id,
                key,
                finish_id,
            } => format!("Finish '{finish_id}' is not allowed for '{category_id}/{key}'"),
            PrintingMethodNotAllowed {
                category_id,
                key,
                method_id,
            } => format!("Printing method '{method_id}' is not allowed for '{category_id}/{key}'"),
            MissingPrintSpec { key } => format!(
                "Printable component '{key}' requires printing method and ink configuration"
            ),
            UnexpectedPrintSpec { key } => {
                format!("Non-printable component '{key}' must not carry printing method or ink")
            }
            InkExceedsMethodColorLimit {
                method_id,
                key,
                actual,
                max_allowed,
            } => format!(
                "Ink colors ({actual}) on '{key}' exceed method '{method_id}' limit ({max_allowed})"
            ),
            DoubleSidedNotSupported { method_id, key } => format!(
                "Printing method '{method_id}' does not support double-sided printing on '{key}'"
            ),
            UnsupportedSpecialInk {
                method_id,
                key,
                ink,
            } => format!(
                "Printing method '{method_id}' does not support special ink {ink} on '{key}'"
            ),
            InvalidFinishSide { finish_id, detail } => {
                format!("Invalid finish side for '{finish_id}': {detail}")
            }
            InvalidFinishParameters { finish_id, detail } => {
                format!("Invalid finish parameters for '{finish_id}': {detail}")
            }
            MissingRequiredSpecification {
                category_id,
                spec_name,
            } => format!("Category '{category_id}' requires specification: {spec_name}"),
            FlatSizeExceedsAllStockFormats {
                key,
                material_id,
                flat_size,
            } => format!(
                "Flat size {}×{}mm on '{key}' exceeds all stock formats of '{material_id}'",
                flat_size.width, flat_size.height
            ),
            RuleViolation { rule_id, reason } => {
                format!("Rule '{rule_id}' violated: {}", reason.get(Language::En))
            }
            RuleNotFound { rule_id } => format!("Rule '{rule_id}' not found"),
            EntityInUse {
                entity_type,
                entity_id,
                used_by,
            } => format!(
                "Cannot delete {entity_type} '{entity_id}': still referenced by {}",
                used_by.join(", ")
            ),
            ConfigurationValidationFailed { errors } => format!(
                "Configuration failed with {} error(s): {}",
                errors.len(),
                errors
                    .iter()
                    .map(CatalogError::message)
                    .collect::<Vec<_>>()
                    .join("; ")
            ),
        }
    }

    /// The Scala case name (`"CategoryNotFound"`), = the JSON wrapper key.
    pub fn case_name(&self) -> &'static str {
        use CatalogError::*;
        match self {
            CategoryNotFound { .. } => "CategoryNotFound",
            MaterialNotFound { .. } => "MaterialNotFound",
            FinishNotFound { .. } => "FinishNotFound",
            PrintingMethodNotFound { .. } => "PrintingMethodNotFound",
            CategoryDisabled { .. } => "CategoryDisabled",
            MaterialDisabled { .. } => "MaterialDisabled",
            FinishDisabled { .. } => "FinishDisabled",
            PrintingMethodDisabled { .. } => "PrintingMethodDisabled",
            MissingRequiredComponent { .. } => "MissingRequiredComponent",
            UnexpectedComponent { .. } => "UnexpectedComponent",
            DuplicateComponent { .. } => "DuplicateComponent",
            MaterialNotAllowed { .. } => "MaterialNotAllowed",
            FinishNotAllowed { .. } => "FinishNotAllowed",
            PrintingMethodNotAllowed { .. } => "PrintingMethodNotAllowed",
            MissingPrintSpec { .. } => "MissingPrintSpec",
            UnexpectedPrintSpec { .. } => "UnexpectedPrintSpec",
            InkExceedsMethodColorLimit { .. } => "InkExceedsMethodColorLimit",
            DoubleSidedNotSupported { .. } => "DoubleSidedNotSupported",
            UnsupportedSpecialInk { .. } => "UnsupportedSpecialInk",
            InvalidFinishSide { .. } => "InvalidFinishSide",
            InvalidFinishParameters { .. } => "InvalidFinishParameters",
            MissingRequiredSpecification { .. } => "MissingRequiredSpecification",
            FlatSizeExceedsAllStockFormats { .. } => "FlatSizeExceedsAllStockFormats",
            RuleViolation { .. } => "RuleViolation",
            RuleNotFound { .. } => "RuleNotFound",
            EntityInUse { .. } => "EntityInUse",
            ConfigurationValidationFailed { .. } => "ConfigurationValidationFailed",
        }
    }
}

impl IntoErrors<CatalogError> for CatalogError {
    fn into_errors(self) -> Vec<CatalogError> {
        vec![self]
    }
}
