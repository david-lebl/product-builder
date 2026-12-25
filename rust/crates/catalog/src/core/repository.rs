//! Outbound port for loading and persisting the active catalog and compatibility ruleset
//! (Scala `CatalogRepository.scala`).

use std::sync::Arc;

use async_trait::async_trait;
use mp_shared::CachedValue;

use crate::{CompatibilityRuleset, ProductCatalog};

#[async_trait]
pub(crate) trait CatalogRepository: Send + Sync {
    async fn load_catalog(&self) -> Arc<ProductCatalog>;
    async fn load_ruleset(&self) -> Arc<CompatibilityRuleset>;
    async fn save_catalog(&self, _catalog: ProductCatalog) {}
    async fn save_ruleset(&self, _ruleset: CompatibilityRuleset) {}
}

/// Keeps the catalog & ruleset documents in memory between calls (see [`CachedValue`]); every save through this
/// repository invalidates the corresponding copy. Writes that bypass it (another application instance, manual
/// SQL) are not seen until restart.
pub(crate) fn cached(underlying: Arc<dyn CatalogRepository>) -> Arc<dyn CatalogRepository> {
    let for_catalog = underlying.clone();
    let for_ruleset = underlying.clone();
    let catalog = CachedValue::new(move || {
        let repo = for_catalog.clone();
        async move { repo.load_catalog().await }
    });
    let ruleset = CachedValue::new(move || {
        let repo = for_ruleset.clone();
        async move { repo.load_ruleset().await }
    });
    Arc::new(CachedCatalogRepository {
        underlying,
        catalog,
        ruleset,
    })
}

struct CachedCatalogRepository {
    underlying: Arc<dyn CatalogRepository>,
    catalog: CachedValue<Arc<ProductCatalog>>,
    ruleset: CachedValue<Arc<CompatibilityRuleset>>,
}

/// Invalidates the cache when dropped — also when the save panics or is cancelled (Scala `.ensuring`).
struct InvalidateOnDrop<'a, A: Clone + Send + Sync + 'static>(&'a CachedValue<A>);

impl<A: Clone + Send + Sync + 'static> Drop for InvalidateOnDrop<'_, A> {
    fn drop(&mut self) {
        self.0.invalidate();
    }
}

#[async_trait]
impl CatalogRepository for CachedCatalogRepository {
    async fn load_catalog(&self) -> Arc<ProductCatalog> {
        self.catalog.get().await
    }

    async fn load_ruleset(&self) -> Arc<CompatibilityRuleset> {
        self.ruleset.get().await
    }

    async fn save_catalog(&self, value: ProductCatalog) {
        let _invalidate = InvalidateOnDrop(&self.catalog);
        self.underlying.save_catalog(value).await;
    }

    async fn save_ruleset(&self, value: CompatibilityRuleset) {
        let _invalidate = InvalidateOnDrop(&self.ruleset);
        self.underlying.save_ruleset(value).await;
    }
}
