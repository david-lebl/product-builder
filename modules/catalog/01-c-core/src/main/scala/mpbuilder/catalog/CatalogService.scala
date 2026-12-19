package mpbuilder.catalog

import mpbuilder.shared.*
import java.time.Instant

// ── Domain Events ────────────────────────────────────────────────────────────

final case class CatalogPublished(
    catalogVersion: Version,
    rulesetVersion: Version,
    occurredAt: Instant
) extends DomainEvent

// ── Public Inbound Ports (Module API) ────────────────────────────────────────

trait CatalogService:
  def getCatalog: ProductCatalog
  def getCategory(id: CategoryId): Either[CatalogError.CategoryNotFound, ProductCategory]
  def getMaterial(id: MaterialId): Either[CatalogError.MaterialNotFound, Material]
  def getFinish(id: FinishId): Either[CatalogError.FinishNotFound, Finish]
  def getPrintingMethod(id: PrintingMethodId): Either[CatalogError.PrintingMethodNotFound, PrintingMethod]

  /** Returns finishes compatible with the given partial component selection,
    * evaluated through the SAME canonical RuleEngine as full validation (zero drift).
    */
  def compatibleFinishes(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId],
      alreadySelectedFinishIds: Set[FinishId] = Set.empty
  ): Either[CatalogError, List[Finish]]

  /** Returns effective numeric parameter upper bounds for parameterized finishes (e.g. scoring max creases),
    * derived from the canonical RuleEngine so the UI never duplicates constraint rules.
    */
  def finishParameterLimits(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId]
  ): Either[CatalogError, Map[FinishType, BigDecimal]]

  def configure(cmd: ConfigureProductCmd): Either[CatalogError, ConfigurationResult]

  // ── Catalog & Ruleset Administration ───────────────────────────────────────
  def getRuleset: CompatibilityRuleset
  def upsertCategory(category: ProductCategory): Either[CatalogError, ProductCatalog]
  def deleteCategory(id: CategoryId): Either[CatalogError, ProductCatalog]
  def upsertMaterial(material: Material): Either[CatalogError, ProductCatalog]
  def deleteMaterial(id: MaterialId): Either[CatalogError, ProductCatalog]
  def upsertFinish(finish: Finish): Either[CatalogError, ProductCatalog]
  def deleteFinish(id: FinishId): Either[CatalogError, ProductCatalog]
  def upsertPrintingMethod(method: PrintingMethod): Either[CatalogError, ProductCatalog]
  def deletePrintingMethod(id: PrintingMethodId): Either[CatalogError, ProductCatalog]
  def upsertShowcaseListing(listing: ShowcaseListing): Either[CatalogError, ProductCatalog]
  def deleteShowcaseListing(categoryId: CategoryId): Either[CatalogError, ProductCatalog]
  def upsertRule(rule: CompatibilityRule): Either[CatalogError, CompatibilityRuleset]
  def deleteRule(id: RuleId): Either[CatalogError, CompatibilityRuleset]
