//! Live implementation of [`CatalogService`] (Scala `CatalogServiceLive.scala`).

use std::sync::Arc;

use async_trait::async_trait;
use indexmap::{IndexMap, IndexSet};
use mp_shared::validation::{fail_unless, fail_when};
use mp_shared::{CategoryId, ComponentKey, FinishId, MaterialId, PrintingMethodId, Version};
use rust_decimal::Decimal;

use crate::core::{CatalogRepository, configuration_engine, rule_engine};
use crate::{
    CatalogError, CatalogService, CompatibilityRule, CompatibilityRuleset, ConfigurationResult,
    ConfigureProductCmd, Finish, FinishType, Material, PrintingMethod, ProductCatalog,
    ProductCategory, RuleId, SelectedFinish, ShowcaseListing,
};

pub(crate) struct CatalogServiceLive {
    repo: Arc<dyn CatalogRepository>,
}

impl CatalogServiceLive {
    pub(crate) fn make(repo: Arc<dyn CatalogRepository>) -> Arc<dyn CatalogService> {
        Arc::new(CatalogServiceLive { repo })
    }

    async fn save_catalog(&self, next: ProductCatalog) -> ProductCatalog {
        self.repo.save_catalog(next.clone()).await;
        next
    }

    async fn save_ruleset(&self, next: CompatibilityRuleset) -> CompatibilityRuleset {
        self.repo.save_ruleset(next.clone()).await;
        next
    }

    /// The current catalog with a bumped version, ready to be modified.
    async fn next_catalog(&self) -> ProductCatalog {
        let mut next = (*self.repo.load_catalog().await).clone();
        next.version = bump_version(&next.version);
        next
    }

    fn resolve_partial(
        &self,
        catalog: &ProductCatalog,
        category_id: &CategoryId,
        component_key: &ComponentKey,
        material_id: &MaterialId,
        printing_method_id: Option<&PrintingMethodId>,
    ) -> Result<(ProductCategory, Material, Option<PrintingMethod>), CatalogError> {
        let category =
            catalog
                .categories
                .get(category_id)
                .ok_or_else(|| CatalogError::CategoryNotFound {
                    category_id: category_id.clone(),
                })?;
        category
            .template_for(component_key)
            .ok_or_else(|| CatalogError::UnexpectedComponent {
                category_id: category_id.clone(),
                key: component_key.clone(),
            })?;
        let material =
            catalog
                .materials
                .get(material_id)
                .ok_or_else(|| CatalogError::MaterialNotFound {
                    material_id: material_id.clone(),
                })?;
        let pm = match printing_method_id {
            None => None,
            Some(id) => Some(catalog.printing_methods.get(id).cloned().ok_or_else(|| {
                CatalogError::PrintingMethodNotFound {
                    method_id: id.clone(),
                }
            })?),
        };
        Ok((category.clone(), material.clone(), pm))
    }
}

/// `"2026.1"` → `"2026.2"`, `"7"` → `"8"`, `"v-next"` → `"v-next.1"`.
pub(crate) fn bump_version(v: &Version) -> Version {
    let raw = v.value();
    match raw.rfind('.') {
        Some(idx) => match raw[idx + 1..].parse::<i32>() {
            Ok(n) => Version::unchecked(format!("{}{}", &raw[..=idx], n.wrapping_add(1))),
            Err(_) => Version::unchecked(format!("{raw}.1")),
        },
        None => match raw.parse::<i32>() {
            Ok(n) => Version::unchecked(n.wrapping_add(1).to_string()),
            Err(_) => Version::unchecked(format!("{raw}.1")),
        },
    }
}

/// Ids of the categories with a component template matching `uses`, in catalog order.
fn referencing_categories(
    catalog: &ProductCatalog,
    uses: impl Fn(&crate::ComponentTemplate) -> bool,
) -> Vec<String> {
    catalog
        .categories
        .values()
        .filter(|c| c.components.iter().any(&uses))
        .map(|c| c.id.value().to_string())
        .collect()
}

#[async_trait]
impl CatalogService for CatalogServiceLive {
    async fn get_catalog(&self) -> Arc<ProductCatalog> {
        self.repo.load_catalog().await
    }

    async fn get_category(&self, id: &CategoryId) -> Result<ProductCategory, CatalogError> {
        self.repo
            .load_catalog()
            .await
            .categories
            .get(id)
            .cloned()
            .ok_or_else(|| CatalogError::CategoryNotFound {
                category_id: id.clone(),
            })
    }

    async fn get_material(&self, id: &MaterialId) -> Result<Material, CatalogError> {
        self.repo
            .load_catalog()
            .await
            .materials
            .get(id)
            .cloned()
            .ok_or_else(|| CatalogError::MaterialNotFound {
                material_id: id.clone(),
            })
    }

    async fn get_finish(&self, id: &FinishId) -> Result<Finish, CatalogError> {
        self.repo
            .load_catalog()
            .await
            .finishes
            .get(id)
            .cloned()
            .ok_or_else(|| CatalogError::FinishNotFound {
                finish_id: id.clone(),
            })
    }

    async fn get_printing_method(
        &self,
        id: &PrintingMethodId,
    ) -> Result<PrintingMethod, CatalogError> {
        self.repo
            .load_catalog()
            .await
            .printing_methods
            .get(id)
            .cloned()
            .ok_or_else(|| CatalogError::PrintingMethodNotFound {
                method_id: id.clone(),
            })
    }

    async fn compatible_finishes(
        &self,
        category_id: &CategoryId,
        component_key: &ComponentKey,
        material_id: &MaterialId,
        printing_method_id: Option<&PrintingMethodId>,
        already_selected_finish_ids: &IndexSet<FinishId>,
    ) -> Result<Vec<Finish>, CatalogError> {
        let catalog = self.repo.load_catalog().await;
        let ruleset = self.repo.load_ruleset().await;
        let (category, material, pm) = self.resolve_partial(
            &catalog,
            category_id,
            component_key,
            material_id,
            printing_method_id,
        )?;
        let template = category
            .template_for(component_key)
            .expect("template checked by resolve_partial");
        let existing: Vec<SelectedFinish> = already_selected_finish_ids
            .iter()
            .filter_map(|id| catalog.finishes.get(id))
            .map(|f| SelectedFinish {
                finish: f.clone(),
                applied_side: rule_engine::default_side(&f.side_policy),
                params: None,
            })
            .collect();
        Ok(template
            .allowed_finish_ids
            .iter()
            .filter_map(|id| catalog.finishes.get(id))
            .filter(|f| f.enabled)
            .filter(|fin| {
                already_selected_finish_ids.contains(&fin.id)
                    || rule_engine::is_candidate_finish_compatible(
                        &ruleset,
                        category_id,
                        component_key,
                        &material,
                        pm.as_ref(),
                        &existing,
                        fin,
                    )
            })
            .cloned()
            .collect())
    }

    async fn finish_parameter_limits(
        &self,
        category_id: &CategoryId,
        component_key: &ComponentKey,
        material_id: &MaterialId,
        printing_method_id: Option<&PrintingMethodId>,
    ) -> Result<IndexMap<FinishType, Decimal>, CatalogError> {
        let catalog = self.repo.load_catalog().await;
        let ruleset = self.repo.load_ruleset().await;
        let (_, material, pm) = self.resolve_partial(
            &catalog,
            category_id,
            component_key,
            material_id,
            printing_method_id,
        )?;
        Ok(rule_engine::finish_parameter_limits(
            &ruleset,
            category_id,
            component_key,
            &material,
            pm.as_ref(),
        ))
    }

    async fn configure(
        &self,
        cmd: &ConfigureProductCmd,
    ) -> Result<ConfigurationResult, CatalogError> {
        let catalog = self.repo.load_catalog().await;
        let ruleset = self.repo.load_ruleset().await;
        configuration_engine::configure(cmd, &catalog, &ruleset).map_err(|mut errors| {
            if errors.len() == 1 {
                errors.remove(0)
            } else {
                CatalogError::ConfigurationValidationFailed {
                    errors: mp_shared::NonEmptyVec::from_vec(errors)
                        .expect("a failed validation has at least one error"),
                }
            }
        })
    }

    async fn get_ruleset(&self) -> Arc<CompatibilityRuleset> {
        self.repo.load_ruleset().await
    }

    async fn upsert_category(
        &self,
        category: ProductCategory,
    ) -> Result<ProductCatalog, CatalogError> {
        let mut next = self.next_catalog().await;
        next.categories.insert(category.id.clone(), category);
        Ok(self.save_catalog(next).await)
    }

    async fn delete_category(&self, id: &CategoryId) -> Result<ProductCatalog, CatalogError> {
        let mut next = self.next_catalog().await;
        fail_unless(next.categories.contains_key(id), || {
            CatalogError::CategoryNotFound {
                category_id: id.clone(),
            }
        })?;
        next.categories.shift_remove(id);
        next.showcases.shift_remove(id);
        Ok(self.save_catalog(next).await)
    }

    async fn upsert_material(&self, material: Material) -> Result<ProductCatalog, CatalogError> {
        let mut next = self.next_catalog().await;
        next.materials.insert(material.id.clone(), material);
        Ok(self.save_catalog(next).await)
    }

    async fn delete_material(&self, id: &MaterialId) -> Result<ProductCatalog, CatalogError> {
        let mut next = self.next_catalog().await;
        fail_unless(next.materials.contains_key(id), || {
            CatalogError::MaterialNotFound {
                material_id: id.clone(),
            }
        })?;
        let refs = referencing_categories(&next, |t| t.allowed_material_ids.contains(id));
        fail_when(!refs.is_empty(), || CatalogError::EntityInUse {
            entity_type: "Material".to_string(),
            entity_id: id.value().to_string(),
            used_by: refs.clone(),
        })?;
        next.materials.shift_remove(id);
        Ok(self.save_catalog(next).await)
    }

    async fn upsert_finish(&self, finish: Finish) -> Result<ProductCatalog, CatalogError> {
        let mut next = self.next_catalog().await;
        next.finishes.insert(finish.id.clone(), finish);
        Ok(self.save_catalog(next).await)
    }

    async fn delete_finish(&self, id: &FinishId) -> Result<ProductCatalog, CatalogError> {
        let mut next = self.next_catalog().await;
        fail_unless(next.finishes.contains_key(id), || {
            CatalogError::FinishNotFound {
                finish_id: id.clone(),
            }
        })?;
        let refs = referencing_categories(&next, |t| t.allowed_finish_ids.contains(id));
        fail_when(!refs.is_empty(), || CatalogError::EntityInUse {
            entity_type: "Finish".to_string(),
            entity_id: id.value().to_string(),
            used_by: refs.clone(),
        })?;
        next.finishes.shift_remove(id);
        Ok(self.save_catalog(next).await)
    }

    async fn upsert_printing_method(
        &self,
        method: PrintingMethod,
    ) -> Result<ProductCatalog, CatalogError> {
        let mut next = self.next_catalog().await;
        next.printing_methods.insert(method.id.clone(), method);
        Ok(self.save_catalog(next).await)
    }

    async fn delete_printing_method(
        &self,
        id: &PrintingMethodId,
    ) -> Result<ProductCatalog, CatalogError> {
        let mut next = self.next_catalog().await;
        fail_unless(next.printing_methods.contains_key(id), || {
            CatalogError::PrintingMethodNotFound {
                method_id: id.clone(),
            }
        })?;
        // Scala filters with `_.allowedPrintingMethodIds.contains(id)` on an `Option[Set[_]]`, which compares the
        // whole set with the id and is therefore always false: a printing method is never reported as in use.
        // Kept for parity (see README "Deviations").
        let refs: Vec<String> = Vec::new();
        fail_when(!refs.is_empty(), || CatalogError::EntityInUse {
            entity_type: "PrintingMethod".to_string(),
            entity_id: id.value().to_string(),
            used_by: refs.clone(),
        })?;
        next.printing_methods.shift_remove(id);
        Ok(self.save_catalog(next).await)
    }

    async fn upsert_showcase_listing(
        &self,
        listing: ShowcaseListing,
    ) -> Result<ProductCatalog, CatalogError> {
        let mut next = self.next_catalog().await;
        fail_unless(next.categories.contains_key(&listing.category_id), || {
            CatalogError::CategoryNotFound {
                category_id: listing.category_id.clone(),
            }
        })?;
        next.showcases.insert(listing.category_id.clone(), listing);
        Ok(self.save_catalog(next).await)
    }

    async fn delete_showcase_listing(
        &self,
        category_id: &CategoryId,
    ) -> Result<ProductCatalog, CatalogError> {
        let mut next = self.next_catalog().await;
        next.showcases.shift_remove(category_id);
        Ok(self.save_catalog(next).await)
    }

    async fn upsert_rule(
        &self,
        rule: CompatibilityRule,
    ) -> Result<CompatibilityRuleset, CatalogError> {
        let mut next = (*self.repo.load_ruleset().await).clone();
        if next.rules.iter().any(|r| r.id == rule.id) {
            for existing in next.rules.iter_mut().filter(|r| r.id == rule.id) {
                *existing = rule.clone();
            }
        } else {
            next.rules.push(rule);
        }
        next.version = bump_version(&next.version);
        Ok(self.save_ruleset(next).await)
    }

    async fn delete_rule(&self, id: &RuleId) -> Result<CompatibilityRuleset, CatalogError> {
        let mut next = (*self.repo.load_ruleset().await).clone();
        fail_unless(next.rules.iter().any(|r| &r.id == id), || {
            CatalogError::RuleNotFound {
                rule_id: id.clone(),
            }
        })?;
        next.rules.retain(|r| &r.id != id);
        next.version = bump_version(&next.version);
        Ok(self.save_ruleset(next).await)
    }
}
