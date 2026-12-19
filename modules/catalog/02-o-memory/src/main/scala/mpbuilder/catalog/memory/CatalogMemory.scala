package mpbuilder.catalog.memory

import mpbuilder.catalog.*
import mpbuilder.catalog.core.{CatalogRepository, CatalogServiceLive}

import java.util.concurrent.atomic.AtomicReference

/** Mutable in-memory `CatalogRepository` backed by `AtomicReference` (supports live admin edits). */
final class InMemoryCatalogRepository(
    catalogRef: AtomicReference[ProductCatalog],
    rulesetRef: AtomicReference[CompatibilityRuleset]
) extends CatalogRepository:

  override def loadCatalog: ProductCatalog                      = catalogRef.get()
  override def loadRuleset: CompatibilityRuleset                = rulesetRef.get()
  override def saveCatalog(catalog: ProductCatalog): Unit       = catalogRef.set(catalog)
  override def saveRuleset(ruleset: CompatibilityRuleset): Unit = rulesetRef.set(ruleset)

/** In-memory catalog adapter: the repository and the `CatalogService` over it, starting from the given documents. */
object CatalogMemory:

  def repository(catalog: ProductCatalog, ruleset: CompatibilityRuleset): InMemoryCatalogRepository =
    new InMemoryCatalogRepository(new AtomicReference(catalog), new AtomicReference(ruleset))

  def service(catalog: ProductCatalog, ruleset: CompatibilityRuleset): CatalogService =
    CatalogServiceLive.make(repository(catalog, ruleset))
