//! Categories, component templates, presets, showcase listings and the catalog document.

use indexmap::{IndexMap, IndexSet};
use mp_shared::{
    CategoryId, ComponentKey, FinishId, LocalizedString, MaterialId, NonEmptyVec, PrintingMethodId,
    Version,
};
use serde::{Deserialize, Serialize};

use crate::{
    Finish, FinishSelection, InkConfiguration, Material, PresetId, PrintingMethod, ProductSpecs,
};

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ComponentTemplate {
    pub key: ComponentKey,
    pub label: LocalizedString,
    /// Scala default `true`.
    #[serde(default = "crate::yes")]
    pub required: bool,
    /// Scala default `true`.
    #[serde(default = "crate::yes")]
    pub printable: bool,
    #[serde(default)]
    pub allowed_material_ids: IndexSet<MaterialId>,
    /// Scala default `Set.empty`.
    #[serde(default)]
    pub allowed_finish_ids: IndexSet<FinishId>,
    /// `None` = the category's `allowed_printing_method_ids` apply.
    pub allowed_printing_method_ids: Option<IndexSet<PrintingMethodId>>,
}

impl ComponentTemplate {
    /// Required, printable, no finishes, category printing methods (the Scala defaults).
    pub fn new(
        key: ComponentKey,
        label: LocalizedString,
        allowed_material_ids: IndexSet<MaterialId>,
    ) -> ComponentTemplate {
        ComponentTemplate {
            key,
            label,
            required: true,
            printable: true,
            allowed_material_ids,
            allowed_finish_ids: IndexSet::new(),
            allowed_printing_method_ids: None,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Hash, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SpecRequirements {
    #[serde(default)]
    pub requires_folded_dimensions: bool,
    #[serde(default)]
    pub requires_binding: bool,
    #[serde(default)]
    pub requires_orientation: bool,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ComponentPreset {
    pub key: ComponentKey,
    pub material_id: MaterialId,
    pub printing_method_id: Option<PrintingMethodId>,
    pub ink_configuration: Option<InkConfiguration>,
    /// Scala default `List.empty`.
    #[serde(default)]
    pub finishes: Vec<FinishSelection>,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CategoryPreset {
    pub id: PresetId,
    pub name: LocalizedString,
    pub description: Option<LocalizedString>,
    pub components: NonEmptyVec<ComponentPreset>,
    pub default_specs: ProductSpecs,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProductCategory {
    pub id: CategoryId,
    pub name: LocalizedString,
    pub components: NonEmptyVec<ComponentTemplate>,
    /// Scala default `SpecRequirements()`.
    #[serde(default)]
    pub spec_requirements: SpecRequirements,
    /// Scala default `Set.empty` (= any method).
    #[serde(default)]
    pub allowed_printing_method_ids: IndexSet<PrintingMethodId>,
    /// Scala default `List.empty`.
    #[serde(default)]
    pub presets: Vec<CategoryPreset>,
    pub description: Option<LocalizedString>,
    /// Scala default `true`.
    #[serde(default = "crate::yes")]
    pub enabled: bool,
}

impl ProductCategory {
    /// The Scala constructor with every defaulted field at its default.
    pub fn new(
        id: CategoryId,
        name: LocalizedString,
        components: NonEmptyVec<ComponentTemplate>,
    ) -> ProductCategory {
        ProductCategory {
            id,
            name,
            components,
            spec_requirements: SpecRequirements::default(),
            allowed_printing_method_ids: IndexSet::new(),
            presets: Vec::new(),
            description: None,
            enabled: true,
        }
    }

    pub fn template_for(&self, key: &ComponentKey) -> Option<&ComponentTemplate> {
        self.components.iter().find(|t| &t.key == key)
    }

    pub fn is_multi_component(&self) -> bool {
        self.components.len() > 1
    }
}

mp_shared::named_enum! {
    pub enum CatalogGroup { Sheet, LargeFormat, Bound, Specialty, Promotional }
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ShowcaseListing {
    pub category_id: CategoryId,
    pub group: CatalogGroup,
    pub tagline: LocalizedString,
    pub detailed_description: LocalizedString,
    /// Scala default `0`.
    #[serde(default)]
    pub sort_order: i32,
    pub image_url: Option<String>,
    /// Scala default `true`.
    #[serde(default = "crate::yes")]
    pub enabled: bool,
}

/// The active product catalog document (JSONB `catalog.documents['catalog']`).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProductCatalog {
    pub version: Version,
    #[serde(default)]
    pub categories: IndexMap<CategoryId, ProductCategory>,
    #[serde(default)]
    pub materials: IndexMap<MaterialId, Material>,
    #[serde(default)]
    pub finishes: IndexMap<FinishId, Finish>,
    #[serde(default)]
    pub printing_methods: IndexMap<PrintingMethodId, PrintingMethod>,
    /// Scala default `Map.empty`.
    #[serde(default)]
    pub showcases: IndexMap<CategoryId, ShowcaseListing>,
}
