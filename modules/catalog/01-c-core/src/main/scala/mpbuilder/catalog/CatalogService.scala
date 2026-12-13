package mpbuilder.catalog

import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import java.time.Instant

// ── Domain Events ────────────────────────────────────────────────────────────

final case class CatalogPublished(
    catalogVersion: Version,
    rulesetVersion: Version,
    occurredAt: Instant
) extends DomainEvent

// ── Public Inbound Ports (Module API) ────────────────────────────────────────

trait CatalogService:
  def getCatalog: IO[ProductCatalog]
  def getCategory(id: CategoryId): EitherT[IO, CatalogError.CategoryNotFound, ProductCategory]
  def getMaterial(id: MaterialId): EitherT[IO, CatalogError.MaterialNotFound, Material]
  def getFinish(id: FinishId): EitherT[IO, CatalogError.FinishNotFound, Finish]
  def getPrintingMethod(id: PrintingMethodId): EitherT[IO, CatalogError.PrintingMethodNotFound, PrintingMethod]

  /** Returns finishes compatible with the given partial component selection,
    * evaluated through the SAME canonical RuleEngine as full validation (zero drift).
    */
  def compatibleFinishes(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId],
      alreadySelectedFinishIds: Set[FinishId] = Set.empty
  ): EitherT[IO, CatalogError, List[Finish]]

  /** Returns effective numeric parameter upper bounds for parameterized finishes (e.g. scoring max creases),
    * derived from the canonical RuleEngine so the UI never duplicates constraint rules.
    */
  def finishParameterLimits(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId]
  ): EitherT[IO, CatalogError, Map[FinishType, BigDecimal]]

  def configure(cmd: ConfigureProductCmd): EitherT[IO, CatalogError, ConfigurationResult]

  // ── Catalog & Ruleset Administration ───────────────────────────────────────
  def getRuleset: IO[CompatibilityRuleset]
  def upsertCategory(category: ProductCategory): EitherT[IO, CatalogError, ProductCatalog]
  def deleteCategory(id: CategoryId): EitherT[IO, CatalogError, ProductCatalog]
  def upsertMaterial(material: Material): EitherT[IO, CatalogError, ProductCatalog]
  def deleteMaterial(id: MaterialId): EitherT[IO, CatalogError, ProductCatalog]
  def upsertFinish(finish: Finish): EitherT[IO, CatalogError, ProductCatalog]
  def deleteFinish(id: FinishId): EitherT[IO, CatalogError, ProductCatalog]
  def upsertPrintingMethod(method: PrintingMethod): EitherT[IO, CatalogError, ProductCatalog]
  def deletePrintingMethod(id: PrintingMethodId): EitherT[IO, CatalogError, ProductCatalog]
  def upsertShowcaseListing(listing: ShowcaseListing): EitherT[IO, CatalogError, ProductCatalog]
  def deleteShowcaseListing(categoryId: CategoryId): EitherT[IO, CatalogError, ProductCatalog]
  def upsertRule(rule: CompatibilityRule): EitherT[IO, CatalogError, CompatibilityRuleset]
  def deleteRule(id: RuleId): EitherT[IO, CatalogError, CompatibilityRuleset]
