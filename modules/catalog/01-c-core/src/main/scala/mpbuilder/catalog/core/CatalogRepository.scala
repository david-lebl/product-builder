package mpbuilder.catalog
package core

import zio.*

/** Outbound port for loading and persisting the active catalog and compatibility ruleset. */
private[catalog] trait CatalogRepository:
  def loadCatalog: UIO[ProductCatalog]
  def loadRuleset: UIO[CompatibilityRuleset]
  def saveCatalog(catalog: ProductCatalog): UIO[Unit]       = ZIO.unit
  def saveRuleset(ruleset: CompatibilityRuleset): UIO[Unit] = ZIO.unit

private[catalog] object CatalogRepository:

  /** Keeps the catalog & ruleset documents in memory between calls (see [[mpbuilder.shared.CachedValue]]);
    * every save through this repository invalidates the corresponding copy. Writes that bypass it (another
    * application instance, manual SQL) are not seen until restart.
    */
  def cached(underlying: CatalogRepository): UIO[CatalogRepository] =
    for
      catalog <- mpbuilder.shared.CachedValue.init(underlying.loadCatalog)
      ruleset <- mpbuilder.shared.CachedValue.init(underlying.loadRuleset)
    yield new CachedCatalogRepository(underlying, catalog, ruleset)

  private final class CachedCatalogRepository(
      underlying: CatalogRepository,
      catalog: mpbuilder.shared.CachedValue[ProductCatalog],
      ruleset: mpbuilder.shared.CachedValue[CompatibilityRuleset]
  ) extends CatalogRepository:

    override def loadCatalog: UIO[ProductCatalog]       = catalog.get
    override def loadRuleset: UIO[CompatibilityRuleset] = ruleset.get

    override def saveCatalog(value: ProductCatalog): UIO[Unit] =
      underlying.saveCatalog(value).ensuring(catalog.invalidate)

    override def saveRuleset(value: CompatibilityRuleset): UIO[Unit] =
      underlying.saveRuleset(value).ensuring(ruleset.invalidate)
