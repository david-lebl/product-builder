package mpbuilder.catalog
package core

import mpbuilder.shared.*
import kyo.*

/** Outbound port for loading and persisting the active catalog and compatibility ruleset. */
private[catalog] trait CatalogRepository:
  def loadCatalog: AppIO[ProductCatalog]
  def loadRuleset: AppIO[CompatibilityRuleset]
  def saveCatalog(catalog: ProductCatalog): AppIO[Unit]       = Kyo.unit
  def saveRuleset(ruleset: CompatibilityRuleset): AppIO[Unit] = Kyo.unit

private[catalog] object CatalogRepository:

  /** Keeps the catalog & ruleset documents in memory between calls (see [[mpbuilder.shared.CachedValue]]);
    * every save through this repository invalidates the corresponding copy. Writes that bypass it (another
    * application instance, manual SQL) are not seen until restart.
    */
  def cached(underlying: CatalogRepository)(using Frame): CatalogRepository < Sync =
    for
      catalog <- CachedValue.init(CallContext.asSystem("catalog-cache")(underlying.loadCatalog))
      ruleset <- CachedValue.init(CallContext.asSystem("catalog-cache")(underlying.loadRuleset))
    yield new CachedCatalogRepository(underlying, catalog, ruleset)

  private final class CachedCatalogRepository(
      underlying: CatalogRepository,
      catalog: CachedValue[ProductCatalog],
      ruleset: CachedValue[CompatibilityRuleset]
  ) extends CatalogRepository:

    override def loadCatalog: AppIO[ProductCatalog]       = catalog.get
    override def loadRuleset: AppIO[CompatibilityRuleset] = ruleset.get

    override def saveCatalog(value: ProductCatalog): AppIO[Unit] =
      Sync.ensure(catalog.invalidate)(underlying.saveCatalog(value))

    override def saveRuleset(value: CompatibilityRuleset): AppIO[Unit] =
      Sync.ensure(ruleset.invalidate)(underlying.saveRuleset(value))
