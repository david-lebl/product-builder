//! In-memory catalog adapter (Scala `02-o-memory` `CatalogMemory`): the repository and the [`CatalogService`]
//! over it, starting from the given documents. Supports live admin edits.

use std::sync::{Arc, RwLock};

use async_trait::async_trait;

use crate::core::{CatalogRepository, CatalogServiceLive};
use crate::{CatalogService, CompatibilityRuleset, ProductCatalog};

/// Mutable in-memory `CatalogRepository` (Scala `InMemoryCatalogRepository`, a ZIO `Ref` per document).
pub(crate) struct InMemoryCatalogRepository {
    catalog: RwLock<Arc<ProductCatalog>>,
    ruleset: RwLock<Arc<CompatibilityRuleset>>,
}

#[async_trait]
impl CatalogRepository for InMemoryCatalogRepository {
    async fn load_catalog(&self) -> Arc<ProductCatalog> {
        self.catalog.read().expect("catalog lock").clone()
    }
    async fn load_ruleset(&self) -> Arc<CompatibilityRuleset> {
        self.ruleset.read().expect("ruleset lock").clone()
    }
    async fn save_catalog(&self, catalog: ProductCatalog) {
        *self.catalog.write().expect("catalog lock") = Arc::new(catalog);
    }
    async fn save_ruleset(&self, ruleset: CompatibilityRuleset) {
        *self.ruleset.write().expect("ruleset lock") = Arc::new(ruleset);
    }
}

/// Scala `CatalogMemory.repository(catalog, ruleset)`.
pub(crate) fn repository(
    catalog: ProductCatalog,
    ruleset: CompatibilityRuleset,
) -> Arc<InMemoryCatalogRepository> {
    Arc::new(InMemoryCatalogRepository {
        catalog: RwLock::new(Arc::new(catalog)),
        ruleset: RwLock::new(Arc::new(ruleset)),
    })
}

/// Scala `CatalogMemory.service(catalog, ruleset)`: a `CatalogService` over an in-memory repository seeded with the
/// given documents.
pub fn service(catalog: ProductCatalog, ruleset: CompatibilityRuleset) -> Arc<dyn CatalogService> {
    CatalogServiceLive::make(repository(catalog, ruleset))
}
