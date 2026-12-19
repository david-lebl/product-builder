package mpbuilder.catalog
package core

import mpbuilder.shared.CachedValue

/** Outbound port for loading and persisting the active catalog and compatibility ruleset. */
private[catalog] trait CatalogRepository:
  def loadCatalog: ProductCatalog
  def loadRuleset: CompatibilityRuleset
  def saveCatalog(catalog: ProductCatalog): Unit       = ()
  def saveRuleset(ruleset: CompatibilityRuleset): Unit = ()

private[catalog] object CatalogRepository:

  /** Keeps the catalog & ruleset documents in memory between calls (see [[mpbuilder.shared.CachedValue]]);
    * every save through this repository invalidates the corresponding copy. Writes that bypass it (another
    * application instance, manual SQL) are not seen until restart.
    */
  def cached(underlying: CatalogRepository): CatalogRepository =
    new CachedCatalogRepository(
      underlying,
      CachedValue.init(underlying.loadCatalog),
      CachedValue.init(underlying.loadRuleset)
    )

  private final class CachedCatalogRepository(
      underlying: CatalogRepository,
      catalog: CachedValue[ProductCatalog],
      ruleset: CachedValue[CompatibilityRuleset]
  ) extends CatalogRepository:

    override def loadCatalog: ProductCatalog       = catalog.get
    override def loadRuleset: CompatibilityRuleset = ruleset.get

    override def saveCatalog(value: ProductCatalog): Unit =
      try underlying.saveCatalog(value)
      finally catalog.invalidate()

    override def saveRuleset(value: CompatibilityRuleset): Unit =
      try underlying.saveRuleset(value)
      finally ruleset.invalidate()
