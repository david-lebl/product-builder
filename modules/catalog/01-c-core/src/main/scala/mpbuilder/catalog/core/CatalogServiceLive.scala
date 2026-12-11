package mpbuilder.catalog
package core

import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*

/** Live implementation of `CatalogService` (compile-time isolated inside `catalog`). */
private[catalog] final class CatalogServiceLive(
    repo: CatalogRepository
) extends CatalogService:

  override def getCatalog: IO[ProductCatalog] =
    repo.loadCatalog

  override def getCategory(id: CategoryId): EitherT[IO, CatalogError.CategoryNotFound, ProductCategory] =
    repo.loadCatalog.liftE.flatMap(c => c.categories.get(id).orFail(CatalogError.CategoryNotFound(id)))

  override def getMaterial(id: MaterialId): EitherT[IO, CatalogError.MaterialNotFound, Material] =
    repo.loadCatalog.liftE.flatMap(c => c.materials.get(id).orFail(CatalogError.MaterialNotFound(id)))

  override def getFinish(id: FinishId): EitherT[IO, CatalogError.FinishNotFound, Finish] =
    repo.loadCatalog.liftE.flatMap(c => c.finishes.get(id).orFail(CatalogError.FinishNotFound(id)))

  override def getPrintingMethod(
      id: PrintingMethodId
  ): EitherT[IO, CatalogError.PrintingMethodNotFound, PrintingMethod] =
    repo.loadCatalog.liftE.flatMap(c => c.printingMethods.get(id).orFail(CatalogError.PrintingMethodNotFound(id)))

  override def compatibleFinishes(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId],
      alreadySelectedFinishIds: Set[FinishId]
  ): EitherT[IO, CatalogError, List[Finish]] =
    for
      catalog  <- repo.loadCatalog.liftE
      ruleset  <- repo.loadRuleset.liftE
      category <- catalog.categories.get(categoryId).orFail(CatalogError.CategoryNotFound(categoryId))
      template <- category.templateFor(componentKey).orFail(CatalogError.UnexpectedComponent(categoryId, componentKey))
      material <- catalog.materials.get(materialId).orFail(CatalogError.MaterialNotFound(materialId))
      pmOpt    <- printingMethodId.traverse(id =>
        catalog.printingMethods.get(id).orFail(CatalogError.PrintingMethodNotFound(id))
      )
      existing = alreadySelectedFinishIds.toList.flatMap(catalog.finishes.get).map { f =>
        val side = f.sidePolicy match
          case FinishSidePolicy.Fixed(s)         => Some(s)
          case FinishSidePolicy.Selectable(_, d) => Some(d)
          case FinishSidePolicy.NotApplicable    => None
        SelectedFinish(f, side, None)
      }
      candidates = template.allowedFinishIds.toList.flatMap(catalog.finishes.get).filter(_.enabled)
    yield candidates.filter { fin =>
      alreadySelectedFinishIds.contains(fin.id) ||
      RuleEngine.isCandidateFinishCompatible(ruleset, categoryId, componentKey, material, pmOpt, existing, fin)
    }

  override def finishParameterLimits(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId]
  ): EitherT[IO, CatalogError, Map[FinishType, BigDecimal]] =
    for
      catalog  <- repo.loadCatalog.liftE
      ruleset  <- repo.loadRuleset.liftE
      category <- catalog.categories.get(categoryId).orFail(CatalogError.CategoryNotFound(categoryId))
      _        <- category.templateFor(componentKey).orFail(CatalogError.UnexpectedComponent(categoryId, componentKey))
      material <- catalog.materials.get(materialId).orFail(CatalogError.MaterialNotFound(materialId))
      pmOpt    <- printingMethodId.traverse(id =>
        catalog.printingMethods.get(id).orFail(CatalogError.PrintingMethodNotFound(id))
      )
    yield RuleEngine.finishParameterLimits(ruleset, categoryId, componentKey, material, pmOpt)

  override def configure(cmd: ConfigureProductCmd): EitherT[IO, CatalogError, ConfigurationResult] =
    for
      catalog <- repo.loadCatalog.liftE
      ruleset <- repo.loadRuleset.liftE
      result  <- ConfigurationEngine
        .configure(cmd, catalog, ruleset)
        .fold(
          errors =>
            Effects.fail(
              if errors.size == 1 then errors.head
              else CatalogError.ConfigurationValidationFailed(errors)
            ),
          Effects.pure(_)
        )
    yield result

  // ── Catalog & Ruleset Administration ───────────────────────────────────────

  override def getRuleset: IO[CompatibilityRuleset] =
    repo.loadRuleset

  override def upsertCategory(category: ProductCategory): EitherT[IO, CatalogError, ProductCatalog] =
    for
      cat <- repo.loadCatalog.liftE
      next = cat.copy(
        version = bumpVersion(cat.version),
        categories = cat.categories + (category.id -> category)
      )
      _ <- repo.saveCatalog(next).liftE
    yield next

  override def deleteCategory(id: CategoryId): EitherT[IO, CatalogError, ProductCatalog] =
    for
      cat <- repo.loadCatalog.liftE
      _   <- Effects.failUnless(cat.categories.contains(id))(CatalogError.CategoryNotFound(id))
      next = cat.copy(
        version = bumpVersion(cat.version),
        categories = cat.categories - id,
        showcases = cat.showcases - id
      )
      _ <- repo.saveCatalog(next).liftE
    yield next

  override def upsertMaterial(material: Material): EitherT[IO, CatalogError, ProductCatalog] =
    for
      cat <- repo.loadCatalog.liftE
      next = cat.copy(
        version = bumpVersion(cat.version),
        materials = cat.materials + (material.id -> material)
      )
      _ <- repo.saveCatalog(next).liftE
    yield next

  override def deleteMaterial(id: MaterialId): EitherT[IO, CatalogError, ProductCatalog] =
    for
      cat <- repo.loadCatalog.liftE
      _   <- Effects.failUnless(cat.materials.contains(id))(CatalogError.MaterialNotFound(id))
      refs = cat.categories.values.toList
        .filter(_.components.exists(_.allowedMaterialIds.contains(id)))
        .map(_.id.value)
      _ <- Effects.failWhen(refs.nonEmpty)(CatalogError.EntityInUse("Material", id.value, refs))
      next = cat.copy(
        version = bumpVersion(cat.version),
        materials = cat.materials - id
      )
      _ <- repo.saveCatalog(next).liftE
    yield next

  override def upsertFinish(finish: Finish): EitherT[IO, CatalogError, ProductCatalog] =
    for
      cat <- repo.loadCatalog.liftE
      next = cat.copy(
        version = bumpVersion(cat.version),
        finishes = cat.finishes + (finish.id -> finish)
      )
      _ <- repo.saveCatalog(next).liftE
    yield next

  override def deleteFinish(id: FinishId): EitherT[IO, CatalogError, ProductCatalog] =
    for
      cat <- repo.loadCatalog.liftE
      _   <- Effects.failUnless(cat.finishes.contains(id))(CatalogError.FinishNotFound(id))
      refs = cat.categories.values.toList
        .filter(_.components.exists(_.allowedFinishIds.contains(id)))
        .map(_.id.value)
      _ <- Effects.failWhen(refs.nonEmpty)(CatalogError.EntityInUse("Finish", id.value, refs))
      next = cat.copy(
        version = bumpVersion(cat.version),
        finishes = cat.finishes - id
      )
      _ <- repo.saveCatalog(next).liftE
    yield next

  override def upsertPrintingMethod(method: PrintingMethod): EitherT[IO, CatalogError, ProductCatalog] =
    for
      cat <- repo.loadCatalog.liftE
      next = cat.copy(
        version = bumpVersion(cat.version),
        printingMethods = cat.printingMethods + (method.id -> method)
      )
      _ <- repo.saveCatalog(next).liftE
    yield next

  override def deletePrintingMethod(id: PrintingMethodId): EitherT[IO, CatalogError, ProductCatalog] =
    for
      cat <- repo.loadCatalog.liftE
      _   <- Effects.failUnless(cat.printingMethods.contains(id))(CatalogError.PrintingMethodNotFound(id))
      refs = cat.categories.values.toList
        .filter(_.components.exists(_.allowedPrintingMethodIds.contains(id)))
        .map(_.id.value)
      _ <- Effects.failWhen(refs.nonEmpty)(CatalogError.EntityInUse("PrintingMethod", id.value, refs))
      next = cat.copy(
        version = bumpVersion(cat.version),
        printingMethods = cat.printingMethods - id
      )
      _ <- repo.saveCatalog(next).liftE
    yield next

  override def upsertShowcaseListing(listing: ShowcaseListing): EitherT[IO, CatalogError, ProductCatalog] =
    for
      cat <- repo.loadCatalog.liftE
      _   <- Effects.failUnless(cat.categories.contains(listing.categoryId))(
        CatalogError.CategoryNotFound(listing.categoryId)
      )
      next = cat.copy(
        version = bumpVersion(cat.version),
        showcases = cat.showcases + (listing.categoryId -> listing)
      )
      _ <- repo.saveCatalog(next).liftE
    yield next

  override def deleteShowcaseListing(categoryId: CategoryId): EitherT[IO, CatalogError, ProductCatalog] =
    for
      cat <- repo.loadCatalog.liftE
      next = cat.copy(
        version = bumpVersion(cat.version),
        showcases = cat.showcases - categoryId
      )
      _ <- repo.saveCatalog(next).liftE
    yield next

  override def upsertRule(rule: CompatibilityRule): EitherT[IO, CatalogError, CompatibilityRuleset] =
    for
      rs <- repo.loadRuleset.liftE
      updated =
        if rs.rules.exists(_.id == rule.id) then rs.rules.map(r => if r.id == rule.id then rule else r)
        else rs.rules :+ rule
      next = rs.copy(version = bumpVersion(rs.version), rules = updated)
      _ <- repo.saveRuleset(next).liftE
    yield next

  override def deleteRule(id: RuleId): EitherT[IO, CatalogError, CompatibilityRuleset] =
    for
      rs <- repo.loadRuleset.liftE
      _  <- Effects.failUnless(rs.rules.exists(_.id == id))(CatalogError.RuleNotFound(id))
      next = rs.copy(version = bumpVersion(rs.version), rules = rs.rules.filterNot(_.id == id))
      _ <- repo.saveRuleset(next).liftE
    yield next

  private def bumpVersion(v: Version): Version =
    val raw = v.value
    val idx = raw.lastIndexOf('.')
    if idx >= 0 then
      raw.substring(idx + 1).toIntOption match
        case Some(n) => Version.unsafe(s"${raw.substring(0, idx + 1)}${n + 1}")
        case None    => Version.unsafe(s"$raw.1")
    else
      raw.toIntOption match
        case Some(n) => Version.unsafe(s"${n + 1}")
        case None    => Version.unsafe(s"$raw.1")

private[catalog] object CatalogServiceLive:
  def make(repo: CatalogRepository): CatalogService = new CatalogServiceLive(repo)
