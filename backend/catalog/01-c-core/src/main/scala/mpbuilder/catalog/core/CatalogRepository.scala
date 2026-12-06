package mpbuilder.catalog
package core

import kyo.*

/** Outbound port for loading and persisting the active catalog and compatibility ruleset. */
private[catalog] trait CatalogRepository:
  def loadCatalog: ProductCatalog < Async
  def loadRuleset: CompatibilityRuleset < Async
  def saveCatalog(catalog: ProductCatalog): Unit < Async        = Kyo.unit
  def saveRuleset(ruleset: CompatibilityRuleset): Unit < Async  = Kyo.unit

private[catalog] object CatalogRepository:

  /** Keeps the catalog & ruleset documents in memory between calls (see [[mpbuilder.shared.CachedValue]]);
    * every save through this repository invalidates the corresponding copy. Writes that bypass it (another
    * application instance, manual SQL) are not seen until restart.
    */
  def cached(underlying: CatalogRepository)(using Frame): CatalogRepository < Sync =
    for
      catalog <- mpbuilder.shared.CachedValue.init(underlying.loadCatalog)
      ruleset <- mpbuilder.shared.CachedValue.init(underlying.loadRuleset)
    yield new CachedCatalogRepository(underlying, catalog, ruleset)

  private final class CachedCatalogRepository(
      underlying: CatalogRepository,
      catalog: mpbuilder.shared.CachedValue[ProductCatalog],
      ruleset: mpbuilder.shared.CachedValue[CompatibilityRuleset],
  ) extends CatalogRepository:

    override def loadCatalog: ProductCatalog < Async       = catalog.get
    override def loadRuleset: CompatibilityRuleset < Async = ruleset.get

    override def saveCatalog(value: ProductCatalog): Unit < Async =
      Sync.ensure(catalog.invalidate)(underlying.saveCatalog(value))

    override def saveRuleset(value: CompatibilityRuleset): Unit < Async =
      Sync.ensure(ruleset.invalidate)(underlying.saveRuleset(value))
