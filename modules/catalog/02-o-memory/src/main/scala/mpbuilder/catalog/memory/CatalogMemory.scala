package mpbuilder.catalog.memory

import mpbuilder.catalog.*
import mpbuilder.catalog.core.{CatalogRepository, CatalogServiceLive}
import mpbuilder.shared.*
import kyo.*

/** Mutable in-memory `CatalogRepository` backed by Kyo `AtomicRef` (supports live admin edits). */
final class InMemoryCatalogRepository(
    catalogRef: AtomicRef[ProductCatalog],
    rulesetRef: AtomicRef[CompatibilityRuleset]
) extends CatalogRepository:

  override def loadCatalog: AppIO[ProductCatalog]                      = catalogRef.get
  override def loadRuleset: AppIO[CompatibilityRuleset]                = rulesetRef.get
  override def saveCatalog(catalog: ProductCatalog): AppIO[Unit]       = catalogRef.set(catalog)
  override def saveRuleset(ruleset: CompatibilityRuleset): AppIO[Unit] = rulesetRef.set(ruleset)

/** In-memory catalog adapter: the repository and the `CatalogService` over it, starting from the given documents. */
object CatalogMemory:

  def repository(catalog: ProductCatalog, ruleset: CompatibilityRuleset): InMemoryCatalogRepository < Sync =
    for
      catRef  <- AtomicRef.init(catalog)
      ruleRef <- AtomicRef.init(ruleset)
    yield new InMemoryCatalogRepository(catRef, ruleRef)

  def service(catalog: ProductCatalog, ruleset: CompatibilityRuleset): CatalogService < Sync =
    repository(catalog, ruleset).map(CatalogServiceLive.make)
