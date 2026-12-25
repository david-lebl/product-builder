//! Public inbound port (Scala `CatalogService.scala`) and the context's domain event.

use std::sync::Arc;

use async_trait::async_trait;
use indexmap::{IndexMap, IndexSet};
use mp_shared::{
    CategoryId, ComponentKey, DomainEvent, FinishId, Instant, MaterialId, PrintingMethodId, Version,
};
use rust_decimal::Decimal;

use crate::{
    CatalogError, CompatibilityRule, CompatibilityRuleset, ConfigurationResult,
    ConfigureProductCmd, Finish, FinishType, Material, PrintingMethod, ProductCatalog,
    ProductCategory, RuleId, ShowcaseListing,
};

/// Published when a catalog / ruleset version goes live. (Declared by Scala but never published there either.)
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CatalogPublished {
    pub catalog_version: Version,
    pub ruleset_version: Version,
    pub occurred_at: Instant,
}

impl DomainEvent for CatalogPublished {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}

/// The catalog module API. Construct with [`crate::memory::service`] or [`crate::db::service`].
#[async_trait]
pub trait CatalogService: Send + Sync {
    /// The active catalog document (shared, cheap to clone).
    async fn get_catalog(&self) -> Arc<ProductCatalog>;
    /// Fails only with `CategoryNotFound`.
    async fn get_category(&self, id: &CategoryId) -> Result<ProductCategory, CatalogError>;
    /// Fails only with `MaterialNotFound`.
    async fn get_material(&self, id: &MaterialId) -> Result<Material, CatalogError>;
    /// Fails only with `FinishNotFound`.
    async fn get_finish(&self, id: &FinishId) -> Result<Finish, CatalogError>;
    /// Fails only with `PrintingMethodNotFound`.
    async fn get_printing_method(
        &self,
        id: &PrintingMethodId,
    ) -> Result<PrintingMethod, CatalogError>;

    /// Finishes compatible with the given partial component selection, evaluated through the SAME canonical
    /// rule engine as full validation (zero drift). Order = the template's `allowed_finish_ids` order.
    /// Scala's default `alreadySelectedFinishIds = Set.empty` → pass `&IndexSet::new()`.
    async fn compatible_finishes(
        &self,
        category_id: &CategoryId,
        component_key: &ComponentKey,
        material_id: &MaterialId,
        printing_method_id: Option<&PrintingMethodId>,
        already_selected_finish_ids: &IndexSet<FinishId>,
    ) -> Result<Vec<Finish>, CatalogError>;

    /// Effective numeric parameter upper bounds for parameterized finishes (e.g. scoring max creases), derived
    /// from the canonical rule engine.
    async fn finish_parameter_limits(
        &self,
        category_id: &CategoryId,
        component_key: &ComponentKey,
        material_id: &MaterialId,
        printing_method_id: Option<&PrintingMethodId>,
    ) -> Result<IndexMap<FinishType, Decimal>, CatalogError>;

    /// Validates and resolves a configuration. One error is returned as is; several are wrapped in
    /// `ConfigurationValidationFailed` (in validation order).
    async fn configure(
        &self,
        cmd: &ConfigureProductCmd,
    ) -> Result<ConfigurationResult, CatalogError>;

    // ── Catalog & ruleset administration (each write bumps the document version) ──
    async fn get_ruleset(&self) -> Arc<CompatibilityRuleset>;
    async fn upsert_category(
        &self,
        category: ProductCategory,
    ) -> Result<ProductCatalog, CatalogError>;
    async fn delete_category(&self, id: &CategoryId) -> Result<ProductCatalog, CatalogError>;
    async fn upsert_material(&self, material: Material) -> Result<ProductCatalog, CatalogError>;
    async fn delete_material(&self, id: &MaterialId) -> Result<ProductCatalog, CatalogError>;
    async fn upsert_finish(&self, finish: Finish) -> Result<ProductCatalog, CatalogError>;
    async fn delete_finish(&self, id: &FinishId) -> Result<ProductCatalog, CatalogError>;
    async fn upsert_printing_method(
        &self,
        method: PrintingMethod,
    ) -> Result<ProductCatalog, CatalogError>;
    async fn delete_printing_method(
        &self,
        id: &PrintingMethodId,
    ) -> Result<ProductCatalog, CatalogError>;
    async fn upsert_showcase_listing(
        &self,
        listing: ShowcaseListing,
    ) -> Result<ProductCatalog, CatalogError>;
    async fn delete_showcase_listing(
        &self,
        category_id: &CategoryId,
    ) -> Result<ProductCatalog, CatalogError>;
    async fn upsert_rule(
        &self,
        rule: CompatibilityRule,
    ) -> Result<CompatibilityRuleset, CatalogError>;
    async fn delete_rule(&self, id: &RuleId) -> Result<CompatibilityRuleset, CatalogError>;
}
