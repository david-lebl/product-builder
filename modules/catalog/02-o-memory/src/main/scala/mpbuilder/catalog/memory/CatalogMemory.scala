package mpbuilder.catalog.memory

import mpbuilder.catalog.*
import mpbuilder.catalog.core.{CatalogRepository, CatalogServiceLive}
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*

/** Mutable in-memory `CatalogRepository` backed by a cats-effect `Ref` (supports live admin edits). */
final class InMemoryCatalogRepository(
    catalogRef: Ref[IO, ProductCatalog],
    rulesetRef: Ref[IO, CompatibilityRuleset]
) extends CatalogRepository:

  override def loadCatalog: IO[ProductCatalog]                      = catalogRef.get
  override def loadRuleset: IO[CompatibilityRuleset]                = rulesetRef.get
  override def saveCatalog(catalog: ProductCatalog): IO[Unit]       = catalogRef.set(catalog)
  override def saveRuleset(ruleset: CompatibilityRuleset): IO[Unit] = rulesetRef.set(ruleset)

/** In-memory catalog adapter: the repository and the `CatalogService` over it, starting from the given documents. */
object CatalogMemory:

  def repository(catalog: ProductCatalog, ruleset: CompatibilityRuleset): IO[InMemoryCatalogRepository] =
    for
      catRef  <- IO.ref(catalog)
      ruleRef <- IO.ref(ruleset)
    yield new InMemoryCatalogRepository(catRef, ruleRef)

  def service(catalog: ProductCatalog, ruleset: CompatibilityRuleset): IO[CatalogService] =
    repository(catalog, ruleset).map(CatalogServiceLive.make)
