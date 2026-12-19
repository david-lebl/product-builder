package mpbuilder.catalog
package core

import mpbuilder.shared.*

/** Live implementation of `CatalogService` (compile-time isolated inside `catalog`). */
private[catalog] final class CatalogServiceLive(
    repo: CatalogRepository
) extends CatalogService:

  override def getCatalog: ProductCatalog =
    repo.loadCatalog

  override def getCategory(id: CategoryId): Either[CatalogError.CategoryNotFound, ProductCategory] =
    repo.loadCatalog.categories.get(id).toRight(CatalogError.CategoryNotFound(id))

  override def getMaterial(id: MaterialId): Either[CatalogError.MaterialNotFound, Material] =
    repo.loadCatalog.materials.get(id).toRight(CatalogError.MaterialNotFound(id))

  override def getFinish(id: FinishId): Either[CatalogError.FinishNotFound, Finish] =
    repo.loadCatalog.finishes.get(id).toRight(CatalogError.FinishNotFound(id))

  override def getPrintingMethod(
      id: PrintingMethodId
  ): Either[CatalogError.PrintingMethodNotFound, PrintingMethod] =
    repo.loadCatalog.printingMethods.get(id).toRight(CatalogError.PrintingMethodNotFound(id))

  override def compatibleFinishes(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId],
      alreadySelectedFinishIds: Set[FinishId]
  ): Either[CatalogError, List[Finish]] =
    either {
      val catalog  = repo.loadCatalog
      val ruleset  = repo.loadRuleset
      val category = catalog.categories.get(categoryId).orFail(CatalogError.CategoryNotFound(categoryId))
      val template = category.templateFor(componentKey).orFail(CatalogError.UnexpectedComponent(categoryId, componentKey))
      val material = catalog.materials.get(materialId).orFail(CatalogError.MaterialNotFound(materialId))
      val pmOpt    = Effects
        .traverseOption(printingMethodId)(id =>
          catalog.printingMethods.get(id).toRight(CatalogError.PrintingMethodNotFound(id))
        )
        .ok
      val existing = alreadySelectedFinishIds.toList.flatMap(catalog.finishes.get).map { f =>
        val side = f.sidePolicy match
          case FinishSidePolicy.Fixed(s)         => Some(s)
          case FinishSidePolicy.Selectable(_, d) => Some(d)
          case FinishSidePolicy.NotApplicable    => None
        SelectedFinish(f, side, None)
      }
      val candidates = template.allowedFinishIds.toList.flatMap(catalog.finishes.get).filter(_.enabled)
      candidates.filter { fin =>
        alreadySelectedFinishIds.contains(fin.id) ||
        RuleEngine.isCandidateFinishCompatible(ruleset, categoryId, componentKey, material, pmOpt, existing, fin)
      }
    }

  override def finishParameterLimits(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId]
  ): Either[CatalogError, Map[FinishType, BigDecimal]] =
    either {
      val catalog  = repo.loadCatalog
      val ruleset  = repo.loadRuleset
      val category = catalog.categories.get(categoryId).orFail(CatalogError.CategoryNotFound(categoryId))
      val _        = category.templateFor(componentKey).orFail(CatalogError.UnexpectedComponent(categoryId, componentKey))
      val material = catalog.materials.get(materialId).orFail(CatalogError.MaterialNotFound(materialId))
      val pmOpt    = Effects
        .traverseOption(printingMethodId)(id =>
          catalog.printingMethods.get(id).toRight(CatalogError.PrintingMethodNotFound(id))
        )
        .ok
      RuleEngine.finishParameterLimits(ruleset, categoryId, componentKey, material, pmOpt)
    }

  override def configure(cmd: ConfigureProductCmd): Either[CatalogError, ConfigurationResult] =
    val catalog = repo.loadCatalog
    val ruleset = repo.loadRuleset
    ConfigurationEngine
      .configure(cmd, catalog, ruleset)
      .fold(
        errors =>
          Left(
            if errors.size == 1 then errors.head
            else CatalogError.ConfigurationValidationFailed(errors)
          ),
        Right(_)
      )

  // ── Catalog & Ruleset Administration ───────────────────────────────────────

  override def getRuleset: CompatibilityRuleset =
    repo.loadRuleset

  override def upsertCategory(category: ProductCategory): Either[CatalogError, ProductCatalog] =
    val cat  = repo.loadCatalog
    val next = cat.copy(
      version = bumpVersion(cat.version),
      categories = cat.categories + (category.id -> category)
    )
    repo.saveCatalog(next)
    Right(next)

  override def deleteCategory(id: CategoryId): Either[CatalogError, ProductCatalog] =
    either {
      val cat = repo.loadCatalog
      Effects.failUnless(cat.categories.contains(id))(CatalogError.CategoryNotFound(id))
      val next = cat.copy(
        version = bumpVersion(cat.version),
        categories = cat.categories - id,
        showcases = cat.showcases - id
      )
      repo.saveCatalog(next)
      next
    }

  override def upsertMaterial(material: Material): Either[CatalogError, ProductCatalog] =
    val cat  = repo.loadCatalog
    val next = cat.copy(
      version = bumpVersion(cat.version),
      materials = cat.materials + (material.id -> material)
    )
    repo.saveCatalog(next)
    Right(next)

  override def deleteMaterial(id: MaterialId): Either[CatalogError, ProductCatalog] =
    either {
      val cat = repo.loadCatalog
      Effects.failUnless(cat.materials.contains(id))(CatalogError.MaterialNotFound(id))
      val refs = cat.categories.values.toList
        .filter(_.components.exists(_.allowedMaterialIds.contains(id)))
        .map(_.id.value)
      Effects.failWhen(refs.nonEmpty)(CatalogError.EntityInUse("Material", id.value, refs))
      val next = cat.copy(
        version = bumpVersion(cat.version),
        materials = cat.materials - id
      )
      repo.saveCatalog(next)
      next
    }

  override def upsertFinish(finish: Finish): Either[CatalogError, ProductCatalog] =
    val cat  = repo.loadCatalog
    val next = cat.copy(
      version = bumpVersion(cat.version),
      finishes = cat.finishes + (finish.id -> finish)
    )
    repo.saveCatalog(next)
    Right(next)

  override def deleteFinish(id: FinishId): Either[CatalogError, ProductCatalog] =
    either {
      val cat = repo.loadCatalog
      Effects.failUnless(cat.finishes.contains(id))(CatalogError.FinishNotFound(id))
      val refs = cat.categories.values.toList
        .filter(_.components.exists(_.allowedFinishIds.contains(id)))
        .map(_.id.value)
      Effects.failWhen(refs.nonEmpty)(CatalogError.EntityInUse("Finish", id.value, refs))
      val next = cat.copy(
        version = bumpVersion(cat.version),
        finishes = cat.finishes - id
      )
      repo.saveCatalog(next)
      next
    }

  override def upsertPrintingMethod(method: PrintingMethod): Either[CatalogError, ProductCatalog] =
    val cat  = repo.loadCatalog
    val next = cat.copy(
      version = bumpVersion(cat.version),
      printingMethods = cat.printingMethods + (method.id -> method)
    )
    repo.saveCatalog(next)
    Right(next)

  override def deletePrintingMethod(id: PrintingMethodId): Either[CatalogError, ProductCatalog] =
    either {
      val cat = repo.loadCatalog
      Effects.failUnless(cat.printingMethods.contains(id))(CatalogError.PrintingMethodNotFound(id))
      val refs = cat.categories.values.toList
        .filter(_.components.exists(_.allowedPrintingMethodIds.contains(id)))
        .map(_.id.value)
      Effects.failWhen(refs.nonEmpty)(CatalogError.EntityInUse("PrintingMethod", id.value, refs))
      val next = cat.copy(
        version = bumpVersion(cat.version),
        printingMethods = cat.printingMethods - id
      )
      repo.saveCatalog(next)
      next
    }

  override def upsertShowcaseListing(listing: ShowcaseListing): Either[CatalogError, ProductCatalog] =
    either {
      val cat = repo.loadCatalog
      Effects.failUnless(cat.categories.contains(listing.categoryId))(
        CatalogError.CategoryNotFound(listing.categoryId)
      )
      val next = cat.copy(
        version = bumpVersion(cat.version),
        showcases = cat.showcases + (listing.categoryId -> listing)
      )
      repo.saveCatalog(next)
      next
    }

  override def deleteShowcaseListing(categoryId: CategoryId): Either[CatalogError, ProductCatalog] =
    val cat  = repo.loadCatalog
    val next = cat.copy(
      version = bumpVersion(cat.version),
      showcases = cat.showcases - categoryId
    )
    repo.saveCatalog(next)
    Right(next)

  override def upsertRule(rule: CompatibilityRule): Either[CatalogError, CompatibilityRuleset] =
    val rs      = repo.loadRuleset
    val updated =
      if rs.rules.exists(_.id == rule.id) then rs.rules.map(r => if r.id == rule.id then rule else r)
      else rs.rules :+ rule
    val next = rs.copy(version = bumpVersion(rs.version), rules = updated)
    repo.saveRuleset(next)
    Right(next)

  override def deleteRule(id: RuleId): Either[CatalogError, CompatibilityRuleset] =
    either {
      val rs = repo.loadRuleset
      Effects.failUnless(rs.rules.exists(_.id == id))(CatalogError.RuleNotFound(id))
      val next = rs.copy(version = bumpVersion(rs.version), rules = rs.rules.filterNot(_.id == id))
      repo.saveRuleset(next)
      next
    }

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
