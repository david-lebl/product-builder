//! mp-catalog — Rust port of the Product Catalog & Configuration bounded context:
//! `modules/catalog/01-c-core` (models, `CatalogService`, `CatalogError`, rule / configuration / geometry engines),
//! `modules/catalog/02-o-memory` ([`memory`]), `modules/catalog/02-o-db` ([`db`]) and the serde encodings of
//! `modules/json/CatalogCodecs.scala`. See `README.md` for the public API and the deviations from Scala.
//!
//! Scala `Set[A]` / `Map[K, V]` are [`IndexSet`] / [`IndexMap`]: they keep the order they were decoded (or built)
//! in, which reproduces the Scala iteration order of every document that came from the Scala codecs (seed data,
//! fixtures), and compare order-insensitively like Scala collections.

#![allow(clippy::upper_case_acronyms)]

mod category;
mod configuration;
mod error;
mod finish;
mod ids;
mod material;
mod printing;
mod rules;
pub(crate) mod scala_fmt;
mod service;
mod specs;

pub(crate) mod core;
pub mod db;
pub mod memory;

#[cfg(test)]
mod tests;

pub use indexmap::{IndexMap, IndexSet};

pub use category::{
    CatalogGroup, CategoryPreset, ComponentPreset, ComponentTemplate, ProductCatalog,
    ProductCategory, ShowcaseListing, SpecRequirements,
};
pub use configuration::{
    ComponentGeometry, ComponentSelection, ComponentWeight, ConfigurationResult,
    ConfigurationWarning, ConfigureProductCmd, ConfiguredComponent, ConfiguredProduct,
    ImpositionResult, PrintSpec, WeightSummary,
};
pub use error::CatalogError;
pub use finish::{
    Finish, FinishCategory, FinishParamSchema, FinishParams, FinishSelection, FinishSide,
    FinishSidePolicy, FinishType, FoilColor, SelectedFinish,
};
pub use ids::{ConfigurationId, PresetId, RuleId};
pub use material::{
    Material, MaterialFamily, MaterialProperty, MaterialWeight, MediaFormat, SurfaceCoating,
};
pub use printing::{
    InkConfiguration, PrintingMethod, PrintingProcessType, ProcessInk, SideInk, SpecialInk,
};
pub use rules::{
    BindingPredicate, CompatibilityRule, CompatibilityRuleset, ComponentPredicate, ConfigPredicate,
    DimensionPredicate, FoldPredicate, QuantityPredicate, RuleScope, RuleSeverity,
};
pub use service::{CatalogPublished, CatalogService};
pub use specs::{
    BindingMethod, BindingSpec, DeliveryFormat, FoldType, Orientation, ProductDimensions,
    ProductSpecs,
};

/// `true` (serde default for Scala `enabled: Boolean = true` and similar fields).
pub(crate) fn yes() -> bool {
    true
}
