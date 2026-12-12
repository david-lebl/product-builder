package mpbuilder.catalog

import mpbuilder.shared.*
import kyo.*
import java.time.Instant

// ── Domain Events ────────────────────────────────────────────────────────────

final case class CatalogPublished(
    catalogVersion: Version,
    rulesetVersion: Version,
    occurredAt: Instant
) extends DomainEvent

// ── Public Inbound Ports (Module API) ────────────────────────────────────────

trait CatalogService:
  def getCatalog: AppIO[ProductCatalog]
  def getCategory(id: CategoryId): ProductCategory < (App & Abort[CatalogError.CategoryNotFound])
  def getMaterial(id: MaterialId): Material < (App & Abort[CatalogError.MaterialNotFound])
  def getFinish(id: FinishId): Finish < (App & Abort[CatalogError.FinishNotFound])
  def getPrintingMethod(id: PrintingMethodId): PrintingMethod < (App & Abort[CatalogError.PrintingMethodNotFound])

  /** Returns finishes compatible with the given partial component selection,
    * evaluated through the SAME canonical RuleEngine as full validation (zero drift).
    */
  def compatibleFinishes(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId],
      alreadySelectedFinishIds: Set[FinishId] = Set.empty
  ): List[Finish] < (App & Abort[CatalogError])

  /** Returns effective numeric parameter upper bounds for parameterized finishes (e.g. scoring max creases),
    * derived from the canonical RuleEngine so the UI never duplicates constraint rules.
    */
  def finishParameterLimits(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId]
  ): Map[FinishType, BigDecimal] < (App & Abort[CatalogError])

  def configure(cmd: ConfigureProductCmd): ConfigurationResult < (App & Abort[CatalogError])

  // ── Catalog & Ruleset Administration ───────────────────────────────────────
  def getRuleset: AppIO[CompatibilityRuleset]
  def upsertCategory(category: ProductCategory): ProductCatalog < (App & Abort[CatalogError])
  def deleteCategory(id: CategoryId): ProductCatalog < (App & Abort[CatalogError])
  def upsertMaterial(material: Material): ProductCatalog < (App & Abort[CatalogError])
  def deleteMaterial(id: MaterialId): ProductCatalog < (App & Abort[CatalogError])
  def upsertFinish(finish: Finish): ProductCatalog < (App & Abort[CatalogError])
  def deleteFinish(id: FinishId): ProductCatalog < (App & Abort[CatalogError])
  def upsertPrintingMethod(method: PrintingMethod): ProductCatalog < (App & Abort[CatalogError])
  def deletePrintingMethod(id: PrintingMethodId): ProductCatalog < (App & Abort[CatalogError])
  def upsertShowcaseListing(listing: ShowcaseListing): ProductCatalog < (App & Abort[CatalogError])
  def deleteShowcaseListing(categoryId: CategoryId): ProductCatalog < (App & Abort[CatalogError])
  def upsertRule(rule: CompatibilityRule): CompatibilityRuleset < (App & Abort[CatalogError])
  def deleteRule(id: RuleId): CompatibilityRuleset < (App & Abort[CatalogError])
