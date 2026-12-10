package mpbuilder.catalog.memory

import mpbuilder.catalog.*
import mpbuilder.catalog.core.{CatalogRepository, CatalogServiceLive}
import zio.*

/** Mutable in-memory `CatalogRepository` backed by a ZIO `Ref` (supports live admin edits). */
final class InMemoryCatalogRepository(
    catalogRef: Ref[ProductCatalog],
    rulesetRef: Ref[CompatibilityRuleset]
) extends CatalogRepository:

  override def loadCatalog: UIO[ProductCatalog]                      = catalogRef.get
  override def loadRuleset: UIO[CompatibilityRuleset]                = rulesetRef.get
  override def saveCatalog(catalog: ProductCatalog): UIO[Unit]       = catalogRef.set(catalog)
  override def saveRuleset(ruleset: CompatibilityRuleset): UIO[Unit] = rulesetRef.set(ruleset)

/** In-memory catalog adapter: the repository and the `CatalogService` over it, starting from the given documents. */
object CatalogMemory:

  def repository(catalog: ProductCatalog, ruleset: CompatibilityRuleset): UIO[InMemoryCatalogRepository] =
    for
      catRef  <- Ref.make(catalog)
      ruleRef <- Ref.make(ruleset)
    yield new InMemoryCatalogRepository(catRef, ruleRef)

  def service(catalog: ProductCatalog, ruleset: CompatibilityRuleset): UIO[CatalogService] =
    repository(catalog, ruleset).map(CatalogServiceLive.make)
