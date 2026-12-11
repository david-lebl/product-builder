package mpbuilder.catalog
package core

import cats.effect.IO

/** Outbound port for loading and persisting the active catalog and compatibility ruleset. */
private[catalog] trait CatalogRepository:
  def loadCatalog: IO[ProductCatalog]
  def loadRuleset: IO[CompatibilityRuleset]
  def saveCatalog(catalog: ProductCatalog): IO[Unit]       = IO.unit
  def saveRuleset(ruleset: CompatibilityRuleset): IO[Unit] = IO.unit

private[catalog] object CatalogRepository:

  /** Keeps the catalog & ruleset documents in memory between calls (see [[mpbuilder.shared.CachedValue]]);
    * every save through this repository invalidates the corresponding copy. Writes that bypass it (another
    * application instance, manual SQL) are not seen until restart.
    */
  def cached(underlying: CatalogRepository): IO[CatalogRepository] =
    for
      catalog <- mpbuilder.shared.CachedValue.init(underlying.loadCatalog)
      ruleset <- mpbuilder.shared.CachedValue.init(underlying.loadRuleset)
    yield new CachedCatalogRepository(underlying, catalog, ruleset)

  private final class CachedCatalogRepository(
      underlying: CatalogRepository,
      catalog: mpbuilder.shared.CachedValue[ProductCatalog],
      ruleset: mpbuilder.shared.CachedValue[CompatibilityRuleset]
  ) extends CatalogRepository:

    override def loadCatalog: IO[ProductCatalog]       = catalog.get
    override def loadRuleset: IO[CompatibilityRuleset] = ruleset.get

    override def saveCatalog(value: ProductCatalog): IO[Unit] =
      underlying.saveCatalog(value).guarantee(catalog.invalidate)

    override def saveRuleset(value: CompatibilityRuleset): IO[Unit] =
      underlying.saveRuleset(value).guarantee(ruleset.invalidate)
