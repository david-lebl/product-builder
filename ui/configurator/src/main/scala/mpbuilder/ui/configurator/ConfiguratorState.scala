package mpbuilder.ui.configurator

import com.raquo.laminar.api.L.StrictSignal
import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.identity.SessionToken
import mpbuilder.ordering.OrderLineId
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.files.{BrowserPickedFile, StorefrontClient, UploadIssue}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.task.Loaders
import mpbuilder.ui.shared.components.{ArtworkComponents, PriceMatrixStatus}
import org.scalajs.dom

import scala.collection.immutable.ArraySeq
import scala.concurrent.{ExecutionContext, Future}
import scala.concurrent.duration.*
import scala.util.control.NonFatal

/** Mutable-friendly draft state for a single component inside the product configurator. */
final case class DraftComponent(
    key: ComponentKey,
    materialId: MaterialId,
    printingMethodId: Option[PrintingMethodId],
    inkConfiguration: Option[InkConfiguration],
    finishes: List[FinishSelection]
)

/** Complete draft state of the product configurator. */
final case class DraftConfig(
    categoryId: CategoryId,
    activePresetId: Option[PresetId],
    activeComponentKey: ComponentKey,
    components: List[DraftComponent],
    specs: ProductSpecs,
    speed: ManufacturingSpeed,
    artworks: Map[ComponentKey, ArtworkSubmissionView] = Map.empty,
    /** Artworks that were designed in the Visual Editor (re-openable with "Edit design"). */
    designs: Map[ComponentKey, DesignId] = Map.empty
)

/** Request from the configurator to open the (lazily loaded) Visual Editor for one printable component. */
final case class DesignOnlineRequest(
    categoryId: CategoryId,
    categoryName: String,
    componentKey: ComponentKey,
    componentLabel: String,
    trimSize: Dimension2D,
    pageCount: Option[Int],
    designId: Option[DesignId],
    finishIds: List[FinishId] = Nil
)

/** A design confirmed in the Visual Editor, attached to the line as its artwork (an SVG proof until the PDF pipeline
  * exists). `proofSvg` holds the proof's bytes, decoded once from the editor's message ([[DesignArtwork.decodeProof]]).
  */
final case class DesignArtwork(
    designId: DesignId,
    name: String,
    proofSvg: ArraySeq[Byte],
    minimumDpi: Option[Int],
    bleedMm: Double,
    pageCount: Int,
    trimSize: Dimension2D,
    syncedToServer: Boolean = true
) derives CanEqual:
  /** The proof as a file to upload (low-res PNG preview from the browser editor, or SVG fallback in tests). */
  def proofFile: BrowserPickedFile =
    val safeName = name.trim.filter(c => c.isLetterOrDigit || c == ' ' || c == '_' || c == '.' || c == '-').take(60)
    val base     = if safeName.isEmpty then "design" else safeName
    val bytes    = proofSvg.toArray
    val isPng    = bytes.length >= 4 && bytes(0) == 0x89.toByte && bytes(1) == 0x50.toByte &&
      bytes(2) == 0x4e.toByte && bytes(3) == 0x47.toByte
    if isPng then BrowserPickedFile.inMemory(s"$base.preview.png", bytes, Some(FileFormat.Png.mimeType))
    else BrowserPickedFile.inMemory(s"$base.design.svg", bytes, Some(FileFormat.Svg.mimeType))

object DesignArtwork:
  /** The bytes of a base64 `data:` URL (the editor sends its proof as one); `None` when it is not one. */
  def decodeProof(dataUrl: String): Option[ArraySeq[Byte]] =
    val marker = ";base64,"
    dataUrl.indexOf(marker) match
      case -1                                => None
      case at if dataUrl.startsWith("data:") =>
        scala.util
          .Try(java.util.Base64.getDecoder.decode(dataUrl.substring(at + marker.length)))
          .toOption
          .map(ArraySeq.unsafeWrapArray(_))
      case _ => None

/** The configurator drop zone an upload belongs to: a component's artwork, picked as a file or designed online. */
final case class DraftArtworkSlot(key: ComponentKey, design: Option[DesignArtwork]) derives CanEqual

enum QuoteStatus:
  case Loading
  case Ready(result: ProductBuilderQuoteResult)
  case Failed(error: StorefrontError)

/** Where the shopper goes once an edited cart line is saved. */
enum CartLineReturn derives CanEqual:
  case CartDrawer, Checkout

/** A cart line re-opened in the configurator. `Edit` saves back into the line; `Copy` adds the result as a new line
  * (a slight alternative), leaving the source line untouched.
  */
enum CartLineMode derives CanEqual:
  case Edit(editedLineId: OrderLineId, returnTo: CartLineReturn)
  case Copy(sourceLineId: OrderLineId)

  /** The cart line this mode was opened from. */
  def lineId: OrderLineId = this match
    case Edit(id, _) => id
    case Copy(id)    => id

/** Feedback phase of the "Add to cart" CTA (idle → adding → added ✓ → idle). */
enum CartFeedback derives CanEqual:
  case Idle, Adding, Added

/** Reactive controller driving the shared Product Configurator (for both Storefront SPA and Calculator Widget). */
final class ConfiguratorController(
    val client: StorefrontClient,
    val catalogRef: VarRef[ProductCatalog],
    val i18n: AppI18n[Language],
    val currency: StrictSignal[Currency],
    val displayCurrency: VarRef[Currency],
    val sessionToken: StrictSignal[Option[SessionToken]],
    val draft: VarRef[DraftConfig],
    val quoteStatus: VarRef[QuoteStatus],
    val priceMatrix: VarRef[PriceMatrixStatus],
    /** Whether the Quantity & Speed Price Matrix popup modal is open. */
    val priceMatrixOpen: VarRef[Boolean],
    private val matrixKeyRef: VarRef[Option[ConfiguratorController.MatrixCacheKey]],
    val compatibleFinishesMap: VarRef[Map[ComponentKey, List[Finish]]],
    val finishLimitsMap: VarRef[Map[ComponentKey, Map[FinishType, BigDecimal]]],
    private val seqRef: VarRef[Long],
    val materialPicker: mpbuilder.ui.kit.components.ComboBox.Handle,
    /** Mobile/tablet price dock: expanded into the full price-detail sheet. */
    val dockExpanded: VarRef[Boolean],
    /** Add-to-cart button feedback shared by the desktop sidebar and the mobile dock. */
    val cartFeedback: VarRef[CartFeedback],
    /** Customer's optional production instructions for the line being configured (sent with add-to-cart). */
    val productionNote: VarRef[String],
    /** The cart line being edited or copied (`None` while configuring a new product). */
    val lineMode: VarRef[Option[CartLineMode]],
    /** Bumped on every catalog update, so the live quote re-prices against the new catalog. */
    private val catalogRevision: VarRef[Int],
    /** Background loads observing the draft (event handlers never await them). */
    val loaders: Loaders
)(using ec: ExecutionContext):

  private var addedTimer: Option[Int] = None

  /** Waits until the live quote and price-matrix loads have caught up with the current state (tests). */
  def settled: Future[Unit] = loaders.settled

  /** Loads a cart line's configuration — artworks and production note included — into the draft. */
  def loadCartLine(cfg: CartLineConfiguration, mode: CartLineMode): Unit =
    val comps = cfg.cmd.components.toList.map(c =>
      DraftComponent(c.key, c.materialId, c.printingMethodId, c.inkConfiguration, c.finishes)
    )
    draft.set(
      DraftConfig(
        categoryId = cfg.cmd.categoryId,
        activePresetId = None,
        activeComponentKey = comps.headOption.map(_.key).getOrElse(ComponentKey.Main),
        components = comps,
        specs = cfg.cmd.specs,
        speed = cfg.speed,
        artworks = cfg.artworks
      )
    )
    productionNote.set(cfg.productionNote.getOrElse(""))
    cartFeedback.set(CartFeedback.Idle)
    lineMode.set(Some(mode))

  /** Stops editing / copying a cart line. The draft keeps its configuration but lets go of the line's artworks and
    * note, which stay with the line.
    */
  def leaveLineMode: Unit =
    if lineMode.get.isDefined then clearDraftArtworks

  /** The cart line `lineId` is gone: an edit of it continues as a new product (its artworks are plain drafts now). */
  def onCartLineRemoved(lineId: OrderLineId): Unit =
    lineMode.get match
      case Some(mode) if mode.lineId == lineId => lineMode.set(None)
      case _                                   => ()

  def setDisplayCurrency(cur: Currency): Unit =
    if displayCurrency.get != cur then displayCurrency.set(cur)

  def toggleDock: Unit = dockExpanded.update(!_)

  def collapseDock: Unit = dockExpanded.set(false)

  /** Runs the host's add-to-cart action with button feedback; a success collapses the dock and briefly shows "Added ✓". */
  def runAddToCart(action: => Future[Boolean]): Future[Unit] =
    cartFeedback.get match
      case CartFeedback.Adding => Future.unit
      case _                   =>
        cartFeedback.set(CartFeedback.Adding)
        action
          .map { ok =>
            if ok then onAdded()
            else cartFeedback.set(CartFeedback.Idle)
          }
          .recover { case NonFatal(_) => cartFeedback.set(CartFeedback.Idle) }

  private def onAdded(): Unit =
    addedTimer.foreach(dom.window.clearTimeout)
    cartFeedback.set(CartFeedback.Added)
    dockExpanded.set(false)
    val handle = dom.window.setTimeout(
      () => resetAddedFeedback(),
      ConfiguratorController.AddedFeedback.toMillis.toDouble
    )
    addedTimer = Some(handle)

  private def resetAddedFeedback(): Unit =
    addedTimer = None
    if cartFeedback.get == CartFeedback.Added then cartFeedback.set(CartFeedback.Idle)

  def currentCategory(d: DraftConfig, catalog: ProductCatalog): Option[ProductCategory] =
    catalog.categories.get(d.categoryId).filter(_.enabled)

  def updateCatalog(next: ProductCatalog): Unit =
    catalogRef.set(next)
    val d        = draft.get
    val adjusted =
      next.categories.get(d.categoryId).filter(_.enabled) match
        case None =>
          ConfiguratorController
            .firstEnabledCategory(next)
            .map(cat => ConfiguratorController.initialDraftForCategory(cat, next))
            .getOrElse(d)
        case Some(cat) =>
          val updatedComps = d.components.map { comp =>
            val tplOpt    = cat.templateFor(comp.key)
            val nextMatId =
              if next.materials.get(comp.materialId).exists(_.enabled) then comp.materialId
              else
                tplOpt
                  .map(_.allowedMaterialIds)
                  .getOrElse(next.materials.keySet)
                  .find(id => next.materials.get(id).exists(_.enabled))
                  .getOrElse(comp.materialId)
            val nextPmId =
              if tplOpt.forall(_.printable) then
                comp.printingMethodId.filter(id => next.printingMethods.get(id).exists(_.enabled)).orElse {
                  val allowed = tplOpt.flatMap(_.allowedPrintingMethodIds).getOrElse(cat.allowedPrintingMethodIds)
                  val pool    = if allowed.nonEmpty then allowed else next.printingMethods.keySet
                  pool.find(id => next.printingMethods.get(id).exists(_.enabled))
                }
              else None
            val nextFinishes = comp.finishes.filter(f => next.finishes.get(f.finishId).exists(_.enabled))
            comp.copy(materialId = nextMatId, printingMethodId = nextPmId, finishes = nextFinishes)
          }
          val nextPreset = d.activePresetId
            .filter(pid => cat.presets.find(_.id == pid).exists(ConfiguratorController.isPresetAvailable(_, next)))
          d.copy(activePresetId = nextPreset, components = updatedComps)
    if adjusted != d then draft.set(adjusted)
    catalogRevision.update(_ + 1)

  def selectCategory(catId: CategoryId): Unit =
    val catalog = catalogRef.get
    catalog.categories.get(catId).filter(_.enabled).foreach { cat =>
      startOver(ConfiguratorController.initialDraftForCategory(cat, catalog))
    }

  def applyPreset(catId: CategoryId, presetId: PresetId): Unit =
    val catalog = catalogRef.get
    catalog.categories.get(catId).filter(_.enabled).foreach { cat =>
      cat.presets.find(p => p.id == presetId && ConfiguratorController.isPresetAvailable(p, catalog)) match
        case None         => selectCategory(catId)
        case Some(preset) => startOver(ConfiguratorController.draftFromPreset(cat, preset))
    }

  /** Replaces the configuration with `next`, keeping the uploaded artworks of components `next` still has (they
    * are the customer's files, and an edited cart line must not lose its artwork to a preset switch).
    */
  private def startOver(next: DraftConfig): Unit =
    draft.update { cur =>
      val keys = next.components.map(_.key).toSet
      next.copy(artworks = cur.artworks.filter((k, _) => keys(k)), designs = cur.designs.filter((k, _) => keys(k)))
    }

  def selectComponentTab(key: ComponentKey): Unit =
    draft.update(_.copy(activeComponentKey = key))

  def updateComponent(key: ComponentKey)(f: DraftComponent => DraftComponent): Unit =
    draft.update { d =>
      d.copy(
        activePresetId = None,
        components = d.components.map(c => if c.key == key then f(c) else c)
      )
    }

  def updateMaterial(key: ComponentKey, materialId: MaterialId): Unit =
    updateComponent(key)(c => c.copy(materialId = materialId))

  def updatePrintingMethod(key: ComponentKey, methodId: PrintingMethodId): Unit =
    val methodOpt = catalogRef.get.printingMethods.get(methodId)
    updateComponent(key) { c =>
      val adjustedInk = (c.inkConfiguration, methodOpt) match
        case (Some(ink), Some(m)) if !m.supportsDoubleSided && ink.isDoubleSided =>
          Some(ink.copy(back = SideInk.blank))
        case (None, Some(_)) =>
          Some(InkConfiguration.cmyk4_0)
        case (existing, _) =>
          existing
      c.copy(printingMethodId = Some(methodId), inkConfiguration = adjustedInk)
    }

  def updateInk(key: ComponentKey, ink: InkConfiguration): Unit =
    updateComponent(key)(_.copy(inkConfiguration = Some(ink)))

  def toggleFinish(key: ComponentKey, finish: Finish): Unit =
    updateComponent(key) { c =>
      if c.finishes.exists(_.finishId == finish.id) then
        c.copy(finishes = c.finishes.filterNot(_.finishId == finish.id))
      else
        val defaultSide = finish.sidePolicy match
          case FinishSidePolicy.NotApplicable       => None
          case FinishSidePolicy.Fixed(s)            => Some(s)
          case FinishSidePolicy.Selectable(_, defS) => Some(defS)
        val defaultParams = ConfiguratorController.defaultParamsFor(finish.paramSchema)
        c.copy(finishes = c.finishes :+ FinishSelection(finish.id, defaultSide, defaultParams))
    }

  def updateFinishSide(key: ComponentKey, finishId: FinishId, side: FinishSide): Unit =
    updateComponent(key) { c =>
      c.copy(finishes = c.finishes.map(f => if f.finishId == finishId then f.copy(requestedSide = Some(side)) else f))
    }

  def updateFinishParams(key: ComponentKey, finishId: FinishId, params: FinishParams): Unit =
    updateComponent(key) { c =>
      c.copy(finishes = c.finishes.map(f => if f.finishId == finishId then f.copy(params = Some(params)) else f))
    }

  def updateSpecs(f: ProductSpecs => ProductSpecs): Unit =
    draft.update(d => d.copy(activePresetId = None, specs = f(d.specs)))

  def updateSpeed(speed: ManufacturingSpeed): Unit =
    draft.update(_.copy(speed = speed))

  def openPriceMatrix: Unit =
    priceMatrixOpen.set(true)

  def closePriceMatrix: Unit =
    priceMatrixOpen.set(false)

  def selectQuantityAndSpeed(qty: Quantity, speed: ManufacturingSpeed): Unit =
    priceMatrixOpen.set(false)
    draft.update(d => d.copy(activePresetId = None, specs = d.specs.copy(quantity = qty), speed = speed))

  /** Claims finished upload `upload` (of `file`) as the slot's draft artwork, replacing the component's previous
    * draft. Needs a session: the embeddable calculator has none and never offers uploads.
    */
  def claimDraftArtwork(
      slot: DraftArtworkSlot,
      file: BrowserPickedFile,
      upload: UploadId
  ): Future[Either[UploadIssue, Unit]] =
    val d = draft.get
    sessionToken.current match
      case None    => Future.successful(Left(UploadIssue.SignInRequired))
      case Some(t) =>
        val trim    = d.specs.dimensions.finishedBoundingBox
        val pages   = d.specs.binding.map(_.totalPages)
        val payload = slot.design match
          case None         => ArtworkComponents.toUploadPayload(file, upload, trim, pages)
          case Some(design) =>
            ArtworkUploadPayload(
              file = FileUpload(upload, None),
              resolutionDpi = design.minimumDpi.getOrElse(300).max(72).min(1200),
              bleedMm = math.round(design.bleedMm).toInt,
              // Browser designs are sRGB; the server PDF pipeline converts to the press CMYK profile.
              colorSpace = ColorSpace.RGB,
              pageCount = pages.map(_ => design.pageCount),
              fontsEmbedded = true,
              trimSizeOverride = Some(design.trimSize),
              designId = Option.when(design.syncedToServer)(design.designId)
            )
        val deletePrev: Future[Unit] = d.artworks.get(slot.key) match
          case None       => Future.unit
          case Some(prev) => client.deleteDraftArtwork(t, prev.id).map(_ => ()).recover { case NonFatal(_) => () }
        deletePrev.flatMap { _ =>
          client
            .uploadDraftArtwork(t, slot.key, trim, pages, payload)
            .map {
              case Left(err)   => Left(UploadIssue.fromStorefront(err))
              case Right(view) =>
                draft.update { cur =>
                  val designs = slot.design.fold(cur.designs - slot.key)(dz => cur.designs.updated(slot.key, dz.designId))
                  cur.copy(artworks = cur.artworks.updated(slot.key, view), designs = designs)
                }
                Right(())
            }
            .recover { case NonFatal(_) => Left(UploadIssue.Failed) }
        }

  def removeDraftArtwork(key: ComponentKey): Future[Unit] =
    val d   = draft.get
    val tok = sessionToken.current
    val deletePrev: Future[Unit] = d.artworks.get(key).zip(tok) match
      case None                => Future.unit
      case Some((existing, t)) =>
        client.deleteDraftArtwork(t, existing.id).map(_ => ()).recover { case NonFatal(_) => () }
    deletePrev.map { _ =>
      draft.update(cur => cur.copy(artworks = cur.artworks - key, designs = cur.designs - key))
    }

  /** Hands the draft's artworks and note off (to a cart line or a quick order) and ends any cart-line mode. */
  def clearDraftArtworks: Unit =
    draft.update(_.copy(artworks = Map.empty, designs = Map.empty))
    productionNote.set("")
    lineMode.set(None)

  /** The production note to attach to the line (`None` when blank). */
  def currentProductionNote: Option[String] =
    Option(productionNote.get.trim).filter(_.nonEmpty)

  def buildConfigureCmd(d: DraftConfig): ConfigureProductCmd =
    val catalog       = catalogRef.get
    val seq           = seqRef.updateAndGet(_ + 1)
    val nonEmptyComps = NonEmptyChunk
      .fromIterableOption(
        d.components.map { c =>
          ComponentSelection(
            key = c.key,
            materialId = c.materialId,
            printingMethodId = c.printingMethodId,
            inkConfiguration = c.inkConfiguration,
            finishes = c.finishes
          )
        }
      )
      .getOrElse(
        NonEmptyChunk.single(
          ComponentSelection(
            ComponentKey.Main,
            catalog.materials.values.find(_.enabled).map(_.id).getOrElse(catalog.materials.keys.head)
          )
        )
      )
    ConfigureProductCmd(
      configurationId = ConfigurationId.unsafe(s"cfg-ui-$seq"),
      categoryId = d.categoryId,
      components = nonEmptyComps,
      specs = d.specs
    )

  /** Starts the loads that follow the draft for as long as the enclosing [[UiScope]] lives:
    *   - the live quote (with compatible finishes & parameter limits) re-prices on every change of the draft's pricing
    *     inputs, currency, session, language or catalog — a change supersedes the quote still in flight;
    *   - the price matrix loads while its popup is open, keyed by everything but the quantity & speed it picks.
    */
  private def startLoaders(using scope: UiScope): Unit =
    scope.onClose {
      addedTimer.foreach(dom.window.clearTimeout)
      addedTimer = None
    }
    val pricing  = draft.map(d => (d.categoryId, d.components, d.specs, d.speed))
    val quoteKey =
      pricing
        .combineLatest(displayCurrency)
        .combineLatest(sessionToken)
        .combineLatest(i18n.language)
        .combineLatest(catalogRevision)
        .map { case (((((catId, comps, specs, speed), cur), tok), lang), rev) =>
          ConfiguratorController.QuoteKey(catId, comps, specs, speed, cur, tok, lang, rev)
        }
    val matrixKey =
      priceMatrixOpen
        .combineLatest(pricing)
        .combineLatest(displayCurrency)
        .combineLatest(sessionToken)
        .combineLatest(catalogRevision)
        .mapDistinct { case ((((open, (catId, comps, specs, _)), cur), tok), rev) =>
          Option.when(open)(
            ConfiguratorController.MatrixCacheKey(catId, comps, specs.copy(quantity = Quantity.one), cur, tok, rev)
          )
        }
    loaders.latest(quoteKey)(key => loadQuote(key))
    loaders.observe(matrixKey) {
      case None      => ()
      case Some(key) => showPriceMatrix(key)
    }

  /** Refreshes compatible finishes and parameter limits, prunes finishes that became incompatible, then prices it. */
  private def loadQuote(key: ConfiguratorController.QuoteKey)(using scope: UiScope): Future[Unit] =
    val d = draft.get.copy(categoryId = key.categoryId, components = key.components, specs = key.specs, speed = key.speed)
    loadComponentCapabilities(d).flatMap { caps =>
      if scope.isClosed then Future.unit
      else
        compatibleFinishesMap.set(caps.finishes)
        finishLimitsMap.set(caps.limits)
        val pruned = d.components.map { c =>
          val allowed = caps.finishes.getOrElse(c.key, Nil).map(_.id).toSet
          c.copy(finishes = c.finishes.filter(f => allowed.contains(f.finishId)))
        }
        // Pruning changes the draft, which supersedes this load: the pruned draft is priced by the next one.
        if pruned != d.components then
          draft.update(now => if now.components == d.components then now.copy(components = pruned) else now)
          Future.unit
        else
          val cmd = buildConfigureCmd(d)
          client
            .configureAndQuote(
              cmd = cmd,
              currency = key.currency,
              speed = d.speed,
              sessionToken = key.sessionToken,
              promoCode = None,
              lang = key.language
            )
            .recover { case NonFatal(ex) => Left(ConfiguratorController.runtimeFailure("ui-runtime", ex)) }
            .map { res =>
              if !scope.isClosed then quoteStatus.set(ConfiguratorController.quoteStatusOf(res, "ui-runtime"))
            }
    }

  /** Shows the matrix for `key`: kept when it is already loaded, otherwise (re)loaded in the observer's scope. */
  private def showPriceMatrix(key: ConfiguratorController.MatrixCacheKey)(using UiScope): Unit =
    val shown = matrixKeyRef.get
    val ready = priceMatrix.get match
      case PriceMatrixStatus.Ready(_) => shown.contains(key)
      case _                          => false
    if !ready then
      matrixKeyRef.set(Some(key))
      priceMatrix.set(PriceMatrixStatus.Loading)
      loaders.fork(loadPriceMatrix(key))

  private def loadPriceMatrix(key: ConfiguratorController.MatrixCacheKey)(using scope: UiScope): Future[Unit] =
    val catalog   = catalogRef.get
    val anchorQty = catalog.categories
      .get(key.categoryId)
      .flatMap(_.presets.find(ConfiguratorController.isPresetAvailable(_, catalog)))
      .map(_.defaultSpecs.quantity.value)
      .getOrElse(100)
    val cmd = buildConfigureCmd(
      draft.get.copy(categoryId = key.categoryId, components = key.components, specs = key.specsWithoutQty)
    )
    client
      .quotePriceMatrix(
        cmd,
        PriceMatrixTiers.forAnchor(anchorQty),
        key.currency,
        key.sessionToken,
        promoCode = None
      )
      .recover { case NonFatal(ex) => Left(ConfiguratorController.runtimeFailure("price-matrix", ex)) }
      .map { matRes =>
        if !scope.isClosed then priceMatrix.set(ConfiguratorController.matrixStatusOf(matRes, "price-matrix"))
      }

  private def loadComponentCapabilities(d: DraftConfig): Future[ConfiguratorController.Capabilities] =
    Future
      .traverse(d.components) { comp =>
        val selectedIds = comp.finishes.map(_.finishId).toSet
        val finF        = client
          .compatibleFinishes(
            categoryId = d.categoryId,
            componentKey = comp.key,
            materialId = comp.materialId,
            printingMethodId = comp.printingMethodId,
            alreadySelectedFinishIds = selectedIds
          )
          .map(_.getOrElse(Nil))
          .recover { case NonFatal(_) => Nil }
        val limF = client
          .finishParameterLimits(
            categoryId = d.categoryId,
            componentKey = comp.key,
            materialId = comp.materialId,
            printingMethodId = comp.printingMethodId
          )
          .map(_.getOrElse(Map.empty))
          .recover { case NonFatal(_) => Map.empty }
        for
          fins <- finF
          lims <- limF
        yield (comp.key -> fins, comp.key -> lims)
      }
      .map(entries => ConfiguratorController.Capabilities(entries.map(_._1).toMap, entries.map(_._2).toMap))

object ConfiguratorController:

  /** Everything the live quote depends on (the draft's pricing inputs and the pricing context). */
  final case class QuoteKey(
      categoryId: CategoryId,
      components: List[DraftComponent],
      specs: ProductSpecs,
      speed: ManufacturingSpeed,
      currency: Currency,
      sessionToken: Option[SessionToken],
      language: Language,
      catalogRevision: Int
  )

  private final case class Capabilities(
      finishes: Map[ComponentKey, List[Finish]],
      limits: Map[ComponentKey, Map[FinishType, BigDecimal]]
  )

  private def runtimeFailure(ruleId: String, ex: Throwable): StorefrontError =
    StorefrontError.CatalogFailure(
      CatalogError.RuleViolation(
        RuleId.unsafe(ruleId),
        LocalizedString(Option(ex.getMessage).getOrElse("Unexpected error"))
      )
    )

  /** A quote call's outcome as a status (a panic becomes a failure tagged `ruleId`, never a lost error). */
  def quoteStatusOf(res: Either[StorefrontError, ProductBuilderQuoteResult], ruleId: String): QuoteStatus =
    res match
      case Right(q)  => QuoteStatus.Ready(q)
      case Left(err) => QuoteStatus.Failed(err)

  /** A price-matrix call's outcome as a status (a panic becomes a failure tagged `ruleId`). */
  def matrixStatusOf(res: Either[StorefrontError, PriceMatrix], ruleId: String): PriceMatrixStatus =
    res match
      case Right(m)  => PriceMatrixStatus.Ready(m)
      case Left(err) => PriceMatrixStatus.Failed(err)

  /** Cache key for the price matrix (everything except selected quantity & speed). */
  final case class MatrixCacheKey(
      categoryId: CategoryId,
      components: List[DraftComponent],
      specsWithoutQty: ProductSpecs,
      currency: Currency,
      sessionToken: Option[SessionToken],
      catalogRevision: Int
  )

  /** How long the add-to-cart button shows its "Added ✓" state. */
  val AddedFeedback: FiniteDuration = 1800.millis

  def firstEnabledCategory(catalog: ProductCatalog): Option[ProductCategory] =
    catalog.showcases.values.toList
      .filter(_.enabled)
      .sortBy(_.sortOrder)
      .flatMap(s => catalog.categories.get(s.categoryId).filter(_.enabled))
      .headOption
      .orElse(catalog.categories.values.find(_.enabled))

  def isPresetAvailable(preset: CategoryPreset, catalog: ProductCatalog): Boolean =
    preset.components.forall { cp =>
      catalog.materials.get(cp.materialId).exists(_.enabled) &&
      cp.printingMethodId.forall(id => catalog.printingMethods.get(id).exists(_.enabled)) &&
      cp.finishes.forall(f => catalog.finishes.get(f.finishId).exists(_.enabled))
    }

  def init(
      client: StorefrontClient,
      catalog: ProductCatalog,
      i18n: AppI18n[Language],
      currency: StrictSignal[Currency],
      sessionToken: StrictSignal[Option[SessionToken]],
      initialCategoryId: Option[CategoryId] = None,
      initialPresetId: Option[PresetId] = None,
      /** Shared with the host's own loads so one `settled` covers both; a fresh registry when absent. */
      loaders: Option[Loaders] = None
  )(using UiScope, ExecutionContext): ConfiguratorController =
    val defaultCat =
      initialCategoryId
        .flatMap(catalog.categories.get)
        .filter(_.enabled)
        .orElse(firstEnabledCategory(catalog))
        .orElse(catalog.categories.values.headOption)
        .get

    val initDraft = initialPresetId
      .flatMap(pid => defaultCat.presets.find(p => p.id == pid && isPresetAvailable(p, catalog)))
      .map(p => draftFromPreset(defaultCat, p))
      .getOrElse(initialDraftForCategory(defaultCat, catalog))

    val initCur = currency.current
    val ctrl    = new ConfiguratorController(
      client = client,
      catalogRef = VarRef(catalog),
      i18n = i18n,
      currency = currency,
      displayCurrency = VarRef[Currency](if initCur == Currency.EUR then Currency.EUR else Currency.CZK),
      sessionToken = sessionToken,
      draft = VarRef(initDraft),
      quoteStatus = VarRef[QuoteStatus](QuoteStatus.Loading),
      priceMatrix = VarRef[PriceMatrixStatus](PriceMatrixStatus.Loading),
      priceMatrixOpen = VarRef(false),
      matrixKeyRef = VarRef[Option[MatrixCacheKey]](None),
      compatibleFinishesMap = VarRef(Map.empty[ComponentKey, List[Finish]]),
      finishLimitsMap = VarRef(Map.empty[ComponentKey, Map[FinishType, BigDecimal]]),
      seqRef = VarRef(0L),
      materialPicker = mpbuilder.ui.kit.components.ComboBox.Handle.make,
      dockExpanded = VarRef(false),
      cartFeedback = VarRef[CartFeedback](CartFeedback.Idle),
      productionNote = VarRef(""),
      lineMode = VarRef[Option[CartLineMode]](None),
      catalogRevision = VarRef(0),
      loaders = loaders.getOrElse(Loaders.make())
    )
    ctrl.startLoaders
    ctrl

  def draftFromPreset(cat: ProductCategory, preset: CategoryPreset): DraftConfig =
    val comps = preset.components.toList.map { cp =>
      DraftComponent(
        key = cp.key,
        materialId = cp.materialId,
        printingMethodId = cp.printingMethodId,
        inkConfiguration = cp.inkConfiguration,
        finishes = cp.finishes
      )
    }
    DraftConfig(
      categoryId = cat.id,
      activePresetId = Some(preset.id),
      activeComponentKey = comps.headOption.map(_.key).getOrElse(ComponentKey.Main),
      components = comps,
      specs = preset.defaultSpecs,
      speed = ManufacturingSpeed.Standard
    )

  def initialDraftForCategory(cat: ProductCategory, catalog: ProductCatalog): DraftConfig =
    cat.presets.find(isPresetAvailable(_, catalog)) match
      case Some(preset) => draftFromPreset(cat, preset)
      case None         =>
        val comps = cat.components.toList.map { tpl =>
          val matId = tpl.allowedMaterialIds
            .find(id => catalog.materials.get(id).exists(_.enabled))
            .orElse(tpl.allowedMaterialIds.headOption)
            .getOrElse(catalog.materials.keys.head)
          val pmOpt =
            if tpl.printable then
              val allowed = tpl.allowedPrintingMethodIds.getOrElse(cat.allowedPrintingMethodIds)
              val pool    = if allowed.nonEmpty then allowed else catalog.printingMethods.keySet
              pool
                .find(id => catalog.printingMethods.get(id).exists(_.enabled))
                .orElse(pool.headOption)
            else None
          val inkOpt = if tpl.printable then Some(InkConfiguration.cmyk4_0) else None
          DraftComponent(tpl.key, matId, pmOpt, inkOpt, Nil)
        }
        val dims: ProductDimensions =
          if cat.specRequirements.requiresFoldedDimensions then
            ProductDimensions.Folded2D(Dimension2D.A5, FoldType.Half)
          else ProductDimensions.Flat2D(Dimension2D.A5)
        val bindingOpt =
          if cat.specRequirements.requiresBinding then Some(BindingSpec(BindingMethod.SaddleStitch, 16))
          else None
        DraftConfig(
          categoryId = cat.id,
          activePresetId = None,
          activeComponentKey = comps.headOption.map(_.key).getOrElse(ComponentKey.Main),
          components = comps,
          specs = ProductSpecs(
            dimensions = dims,
            quantity = Quantity.unsafe(100),
            orientation = if cat.specRequirements.requiresOrientation then Some(Orientation.Portrait) else None,
            binding = bindingOpt
          ),
          speed = ManufacturingSpeed.Standard
        )

  def defaultParamsFor(schema: FinishParamSchema): Option[FinishParams] = schema match
    case FinishParamSchema.NoParams                            => None
    case FinishParamSchema.RoundCornersSchema(counts, minR, _) =>
      Some(FinishParams.RoundCorners(counts.toList.sorted.lastOption.getOrElse(4), math.max(minR, 3)))
    case FinishParamSchema.FoilColorSchema(colors) =>
      Some(FinishParams.FoilStamping(colors.headOption.getOrElse(FoilColor.Gold)))
    case FinishParamSchema.GrommetSpacingSchema(spacings) =>
      Some(FinishParams.Grommets(spacings.toList.sorted.headOption.getOrElse(500)))
    case FinishParamSchema.PerforationSchema(minP, _) =>
      Some(FinishParams.Perforation(math.max(minP, 50)))
    case FinishParamSchema.LinearLengthSchema(minM, _) =>
      Some(FinishParams.LinearLength(minM.max(BigDecimal(1))))
    case FinishParamSchema.CreaseCountSchema(minC, _) =>
      Some(FinishParams.Scoring(math.max(minC, 1)))
