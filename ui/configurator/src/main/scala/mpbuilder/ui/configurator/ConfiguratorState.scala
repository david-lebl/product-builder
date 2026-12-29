package mpbuilder.ui.configurator

import com.raquo.laminar.api.L.{Signal, StrictSignal}
import zio.*
import mpbuilder.ui.kit.dsl.{combineLatest, mapDistinct}
import mpbuilder.ui.kit.reactive.*

import zio.NonEmptyChunk

import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.identity.{IdentityError, SessionToken}
import mpbuilder.ordering.OrderLineId
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.shared.components.{ArtworkComponents, PriceMatrixStatus}
import mpbuilder.ui.files.{BrowserPickedFile, UploadIssue}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.task.Loaders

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
):
  def component(key: ComponentKey): Option[DraftComponent] = components.find(_.key == key)

  def finish(key: ComponentKey, id: FinishId): Option[FinishSelection] =
    component(key).flatMap(_.finishes.find(_.finishId == id))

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
    proofSvg: Chunk[Byte],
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
  def decodeProof(dataUrl: String): Option[Chunk[Byte]] =
    val marker = ";base64,"
    dataUrl.indexOf(marker) match
      case -1                                => None
      case at if dataUrl.startsWith("data:") =>
        scala.util
          .Try(java.util.Base64.getDecoder.decode(dataUrl.substring(at + marker.length)))
          .toOption
          .map(Chunk.fromArray(_))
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
    val client: StorefrontFacade,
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
    /** The draft as last loaded (category, preset, cart line, assistant proposal); the shopper's changes since make
      * it edited (see [[hasUserEdits]]).
      */
    private val baseline: VarRef[DraftConfig],
    /** Counts the drafts loaded over the current one. The fields start again with each: a text they did not accept
      * belongs to the draft before.
      */
    val draftLoads: VarRef[Int],
    /** Background loads observing the draft (event handlers never await them). */
    val loaders: Loaders
):

  /** Waits until the live quote and price-matrix loads have caught up with the current state (tests). */
  def settled: UIO[Unit] = loaders.settled

  /** Loads a cart line's configuration — artworks and production note included — into the draft. */
  def loadCartLine(cfg: CartLineConfiguration, mode: CartLineMode): UIO[Unit] =
    for
      _ <- load(ConfiguratorController.draftFromCmd(cfg.cmd, cfg.speed).copy(artworks = cfg.artworks))
      _ <- productionNote.set(cfg.productionNote.getOrElse(""))
      _ <- cartFeedback.set(CartFeedback.Idle)
      _ <- lineMode.set(Some(mode))
    yield ()

  /** Loads a configuration the storefront assistant proposed (validated and priced by the engine) as a new product:
    * no preset, no artworks, no production note, no cart line. The live quote re-prices it as usual.
    */
  def applyProposal(cmd: ConfigureProductCmd, speed: ManufacturingSpeed): UIO[Unit] =
    for
      _ <- load(ConfiguratorController.draftFromCmd(cmd, speed))
      _ <- productionNote.set("")
      _ <- cartFeedback.set(CartFeedback.Idle)
      _ <- lineMode.set(None)
    yield ()

  /** Whether the shopper changed anything since the draft was last loaded (options, quantity or speed), attached an
    * artwork or a production note, or is editing a cart line — work that replacing the draft would lose.
    */
  def hasUserEdits: UIO[Boolean] =
    for
      d    <- draft.get
      base <- baseline.get
      note <- productionNote.get
      mode <- lineMode.get
    yield mode.isDefined || d.artworks.nonEmpty || d.designs.nonEmpty || note.trim.nonEmpty ||
      !ConfiguratorController.samePricing(d, base)

  /** The options, quantity or speed differ from the draft as last loaded, so [[reset]] has something to do. */
  val hasOptionEdits: Signal[Boolean] =
    draft.combineLatest(baseline).mapDistinct((d, base) => !ConfiguratorController.samePricing(d, base))

  /** Whether [[reset]] leads back to a preset; otherwise to the category's defaults, a cart line or a proposal. */
  val resetsToPreset: Signal[Boolean] = baseline.mapDistinct(_.activePresetId.isDefined)

  /** Takes back the changes of [[hasOptionEdits]]. Attached artworks, the production note and a cart line being edited
    * stay.
    */
  def reset: UIO[Unit] = baseline.get.flatMap(startOver)

  /** Replaces the draft with a freshly loaded one, which becomes the baseline of [[hasUserEdits]]. */
  private def load(next: DraftConfig): UIO[Unit] =
    draft.set(next) *> baseline.set(next) *> draftLoads.update(_ + 1)

  /** Stops editing / copying a cart line. The draft keeps its configuration but lets go of the line's artworks and
    * note, which stay with the line.
    */
  def leaveLineMode: UIO[Unit] =
    lineMode.get.flatMap {
      case None    => ZIO.unit
      case Some(_) => clearDraftArtworks
    }

  /** The cart line `lineId` is gone: an edit of it continues as a new product (its artworks are plain drafts now). */
  def onCartLineRemoved(lineId: OrderLineId): UIO[Unit] =
    lineMode.get.flatMap {
      case Some(mode) if mode.lineId == lineId => lineMode.set(None)
      case _                                   => ZIO.unit
    }

  def setDisplayCurrency(cur: Currency): UIO[Unit] =
    for
      prev <- displayCurrency.get
      _    <-
        if prev == cur then ZIO.unit
        else displayCurrency.set(cur)
    yield ()

  def toggleDock: UIO[Unit] = dockExpanded.updateAndGet(!_).unit

  def collapseDock: UIO[Unit] = dockExpanded.set(false)

  /** Runs the host's add-to-cart action with button feedback; a success collapses the dock and briefly shows "Added ✓". */
  def runAddToCart(action: => UIO[Boolean]): UIO[Unit] =
    cartFeedback.get.flatMap {
      case CartFeedback.Adding => ZIO.unit
      case _                   =>
        for
          _  <- cartFeedback.set(CartFeedback.Adding)
          ok <- action
          _  <- if ok then onAdded else cartFeedback.set(CartFeedback.Idle)
        yield ()
    }

  private def onAdded: UIO[Unit] =
    for
      _ <- cartFeedback.set(CartFeedback.Added)
      _ <- dockExpanded.set(false)
      _ <- (ZIO.sleep(ConfiguratorController.AddedFeedback) *> resetAddedFeedback).forkDaemon
    yield ()

  private def resetAddedFeedback: UIO[Unit] =
    cartFeedback.get.flatMap(s => if s == CartFeedback.Added then cartFeedback.set(CartFeedback.Idle) else ZIO.unit)

  def currentCategory(d: DraftConfig, catalog: ProductCatalog): Option[ProductCategory] =
    catalog.categories.get(d.categoryId).filter(_.enabled)

  def updateCatalog(next: ProductCatalog): UIO[Unit] =
    for
      _ <- catalogRef.set(next)
      // The baseline follows too, so that `reset` never brings back what the catalog no longer offers.
      _ <- draft.update(ConfiguratorController.adjustedTo(next))
      _ <- baseline.update(ConfiguratorController.adjustedTo(next))
      _ <- catalogRevision.update(_ + 1)
    yield ()

  def selectCategory(catId: CategoryId): UIO[Unit] =
    catalogRef.get.flatMap { catalog =>
      catalog.categories.get(catId).filter(_.enabled) match
        case None      => ZIO.unit
        case Some(cat) =>
          startOver(ConfiguratorController.initialDraftForCategory(cat, catalog))
    }

  def applyPreset(catId: CategoryId, presetId: PresetId): UIO[Unit] =
    catalogRef.get.flatMap { catalog =>
      catalog.categories.get(catId).filter(_.enabled) match
        case None      => ZIO.unit
        case Some(cat) =>
          cat.presets.find(p => p.id == presetId && ConfiguratorController.isPresetAvailable(p, catalog)) match
            case None         => selectCategory(catId)
            case Some(preset) =>
              startOver(ConfiguratorController.draftFromPreset(cat, preset))
    }

  /** Replaces the configuration with `next`, keeping the uploaded artworks of components `next` still has (they
    * are the customer's files, and an edited cart line must not lose its artwork to a preset switch).
    */
  private def startOver(next: DraftConfig): UIO[Unit] =
    draft.update { cur =>
      val keys = next.components.map(_.key).toSet
      next.copy(artworks = cur.artworks.filter((k, _) => keys(k)), designs = cur.designs.filter((k, _) => keys(k)))
    } *> baseline.set(next) *> draftLoads.update(_ + 1)

  /** A change the shopper did not make (pruned finishes) keeps an unedited draft unedited. */
  private def rebase(before: DraftConfig, after: DraftConfig): UIO[Unit] =
    baseline.get.flatMap(base =>
      if ConfiguratorController.samePricing(before, base) then baseline.set(after) else ZIO.unit
    )

  def selectComponentTab(key: ComponentKey): UIO[Unit] =
    draft.updateAndGet(_.copy(activeComponentKey = key)).unit

  def updateComponent(key: ComponentKey)(f: DraftComponent => DraftComponent): UIO[Unit] =
    for _ <- draft.updateAndGet { d =>
        d.copy(
          activePresetId = None,
          components = d.components.map(c => if c.key == key then f(c) else c)
        )
      }
    yield ()

  def updateMaterial(key: ComponentKey, materialId: MaterialId): UIO[Unit] =
    updateComponent(key)(c => c.copy(materialId = materialId))

  def updatePrintingMethod(key: ComponentKey, methodId: PrintingMethodId): UIO[Unit] =
    catalogRef.get.flatMap { catalog =>
      val methodOpt = catalog.printingMethods.get(methodId)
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
    }

  def updateInk(key: ComponentKey, ink: InkConfiguration): UIO[Unit] =
    updateComponent(key)(_.copy(inkConfiguration = Some(ink)))

  def toggleFinish(key: ComponentKey, finish: Finish): UIO[Unit] =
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

  def updateFinishSide(key: ComponentKey, finishId: FinishId, side: FinishSide): UIO[Unit] =
    updateComponent(key) { c =>
      c.copy(finishes = c.finishes.map(f => if f.finishId == finishId then f.copy(requestedSide = Some(side)) else f))
    }

  def updateFinishParams(key: ComponentKey, finishId: FinishId, params: FinishParams): UIO[Unit] =
    updateComponent(key) { c =>
      c.copy(finishes = c.finishes.map(f => if f.finishId == finishId then f.copy(params = Some(params)) else f))
    }

  def updateSpecs(f: ProductSpecs => ProductSpecs): UIO[Unit] =
    for _ <- draft.updateAndGet(d => d.copy(activePresetId = None, specs = f(d.specs)))
    yield ()

  /** Turns a flat product's finished size on its side. */
  def swapSides: UIO[Unit] =
    draft.get.flatMap { d =>
      val isOblong = ConfiguratorController.sizeOf(d.specs.dimensions).exists(!ConfiguratorController.isSquare(_))
      ZIO
        .when(isOblong)(updateSpecs { specs =>
          specs.copy(dimensions =
            ConfiguratorController.resize(specs.dimensions)(size => Dimension2D(size.height, size.width))
          )
        })
        .unit
    }

  def updateSpeed(speed: ManufacturingSpeed): UIO[Unit] =
    for _ <- draft.updateAndGet(_.copy(speed = speed))
    yield ()

  def openPriceMatrix: UIO[Unit] =
    priceMatrixOpen.set(true)

  def closePriceMatrix: UIO[Unit] =
    priceMatrixOpen.set(false)

  def selectQuantityAndSpeed(qty: Quantity, speed: ManufacturingSpeed): UIO[Unit] =
    for
      _ <- priceMatrixOpen.set(false)
      _ <- draft.updateAndGet(d => d.copy(activePresetId = None, specs = d.specs.copy(quantity = qty), speed = speed))
    yield ()

  /** Claims finished upload `upload` (of `file`) as the slot's draft artwork, replacing the component's previous
    * draft. Needs a session: the embeddable calculator has none and never offers uploads.
    */
  def claimDraftArtwork(
      slot: DraftArtworkSlot,
      file: BrowserPickedFile,
      upload: UploadId
  ): IO[UploadIssue, Unit] =
    for
      d   <- draft.get
      tok <- sessionToken.current
      t   <- tok.orFail(UploadIssue.SignInRequired)
      trim    = d.specs.dimensions.finishedBoundingBox
      pages   = d.specs.binding.map(_.totalPages)
      payload = slot.design match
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
      _ <- ZIO.foreachDiscard(d.artworks.get(slot.key).toList)(prev =>
        (client.deleteDraftArtwork(t, prev.id)).either.unit
      )
      view <- client
        .uploadDraftArtwork(t, slot.key, trim, pages, payload)
        .mapError(UploadIssue.fromStorefront)
      _ <- draft.updateAndGet { cur =>
        val designs = slot.design.fold(cur.designs - slot.key)(dz => cur.designs.updated(slot.key, dz.designId))
        cur.copy(artworks = cur.artworks.updated(slot.key, view), designs = designs)
      }.unit
    yield ()

  def removeDraftArtwork(key: ComponentKey): UIO[Unit] =
    for
      d   <- draft.get
      tok <- sessionToken.current
      _   <- ZIO.foreachDiscard(d.artworks.get(key).zip(tok).toList) { case (existing, t) =>
        (client.deleteDraftArtwork(t, existing.id)).either.unit
      }
      _ <- draft.updateAndGet(cur => cur.copy(artworks = cur.artworks - key, designs = cur.designs - key)).unit
    yield ()

  /** Hands the draft's artworks and note off (to a cart line or a quick order) and ends any cart-line mode. */
  def clearDraftArtworks: UIO[Unit] =
    (draft
      .updateAndGet(_.copy(artworks = Map.empty, designs = Map.empty))
      .unit *> productionNote.set("")) *> lineMode.set(None)

  /** The production note to attach to the line (`None` when blank). */
  def currentProductionNote: UIO[Option[String]] =
    productionNote.get.map(n => Option(n.trim).filter(_.nonEmpty))

  def buildConfigureCmd(d: DraftConfig): UIO[ConfigureProductCmd] =
    for
      catalog <- catalogRef.get
      seq     <- seqRef.updateAndGet(_ + 1)
    yield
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

  /** Starts the loads that follow the draft for as long as the enclosing `Scope` lives:
    *   - the live quote (with compatible finishes & parameter limits) re-prices on every change of the draft's pricing
    *     inputs, currency, session, language or catalog — a change interrupts the quote still in flight;
    *   - the price matrix loads while its popup is open, keyed by everything but the quantity & speed it picks.
    */
  private def startLoaders: URIO[Scope, Unit] =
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
    for
      _ <- loaders.latest(quoteKey)(loadQuote)
      _ <- loaders.observe(matrixKey) {
        case None      => ZIO.unit
        case Some(key) => showPriceMatrix(key)
      }
    yield ()

  /** Refreshes compatible finishes and parameter limits, prunes finishes that became incompatible, then prices it. */
  private def loadQuote(key: ConfiguratorController.QuoteKey): UIO[Unit] =
    for
      d0 <- draft.get
      d = d0.copy(categoryId = key.categoryId, components = key.components, specs = key.specs, speed = key.speed)
      caps <- loadComponentCapabilities(d)
      _    <- compatibleFinishesMap.set(caps.finishes) *> finishLimitsMap.set(caps.limits)
      pruned = d.components.map { c =>
        val allowed = caps.finishes.getOrElse(c.key, Nil).map(_.id).toSet
        c.copy(finishes = c.finishes.filter(f => allowed.contains(f.finishId)))
      }
      // Pruning changes the draft, which supersedes this load: the pruned draft is priced by the next one.
      _ <-
        if pruned != d.components then
          draft
            .updateAndGet(now => if now.components == d.components then now.copy(components = pruned) else now)
            .flatMap(now => if now.components == pruned then rebase(d, now) else ZIO.unit)
        else
          for
            cmd <- buildConfigureCmd(d)
            res <- (
              client
                .configureAndQuote(
                  cmd = cmd,
                  currency = key.currency,
                  speed = d.speed,
                  sessionToken = key.sessionToken,
                  promoCode = None,
                  lang = key.language
                )
              )
              .either
            _ <- quoteStatus.set(ConfiguratorController.quoteStatusOf(res, "ui-runtime"))
          yield ()
    yield ()

  /** Shows the matrix for `key`: kept when it is already loaded, otherwise (re)loaded in the observer's scope. */
  private def showPriceMatrix(key: ConfiguratorController.MatrixCacheKey): URIO[Scope, Unit] =
    for
      shown <- matrixKeyRef.get
      cur   <- priceMatrix.get
      ready = cur match
        case PriceMatrixStatus.Ready(_) => shown.contains(key)
        case _                          => false
      _ <-
        if ready then ZIO.unit
        else
          (matrixKeyRef
            .set(Some(key)) *> priceMatrix.set(PriceMatrixStatus.Loading)) *> loaders.fork(loadPriceMatrix(key))
    yield ()

  private def loadPriceMatrix(key: ConfiguratorController.MatrixCacheKey): UIO[Unit] =
    for
      catalog <- catalogRef.get
      anchorQty = catalog.categories
        .get(key.categoryId)
        .flatMap(_.presets.find(ConfiguratorController.isPresetAvailable(_, catalog)))
        .map(_.defaultSpecs.quantity.value)
        .getOrElse(100)
      d   <- draft.get
      cmd <- buildConfigureCmd(
        d.copy(categoryId = key.categoryId, components = key.components, specs = key.specsWithoutQty)
      )
      matRes <- (
        client
          .quotePriceMatrix(
            cmd,
            PriceMatrixTiers.forAnchor(anchorQty),
            key.currency,
            key.sessionToken,
            promoCode = None
          )
        )
        .either
      _ <- priceMatrix.set(ConfiguratorController.matrixStatusOf(matRes, "price-matrix"))
    yield ()

  private def loadComponentCapabilities(d: DraftConfig): UIO[ConfiguratorController.Capabilities] =
    for entries <- ZIO.foreach(d.components) { comp =>
        val selectedIds = comp.finishes.map(_.finishId).toSet
        for
          finRes <- (
            client
              .compatibleFinishes(
                categoryId = d.categoryId,
                componentKey = comp.key,
                materialId = comp.materialId,
                printingMethodId = comp.printingMethodId,
                alreadySelectedFinishIds = selectedIds
              )
            )
            .either
          limRes <- (
            client
              .finishParameterLimits(
                categoryId = d.categoryId,
                componentKey = comp.key,
                materialId = comp.materialId,
                printingMethodId = comp.printingMethodId
              )
            )
            .either
        yield (
          comp.key -> finRes.getOrElse(Nil),
          comp.key -> limRes.getOrElse(Map.empty)
        )
      }
    yield ConfiguratorController.Capabilities(entries.map(_._1).toMap, entries.map(_._2).toMap)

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
  val AddedFeedback: Duration = 1800.millis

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
      client: StorefrontFacade,
      catalog: ProductCatalog,
      i18n: AppI18n[Language],
      currency: StrictSignal[Currency],
      sessionToken: StrictSignal[Option[SessionToken]],
      initialCategoryId: Option[CategoryId] = None,
      initialPresetId: Option[PresetId] = None,
      /** Shared with the host's own loads so one `settled` covers both; a fresh registry when absent. */
      loaders: Option[Loaders] = None
  ): URIO[Scope, ConfiguratorController] =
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

    for
      catalogRef  <- VarRef.make(catalog)
      initCur     <- currency.current
      dispCurRef  <- VarRef.make[Currency](if initCur == Currency.EUR then Currency.EUR else Currency.CZK)
      draftRef    <- VarRef.make(initDraft)
      quoteRef    <- VarRef.make[QuoteStatus](QuoteStatus.Loading)
      matrixRef   <- VarRef.make[PriceMatrixStatus](PriceMatrixStatus.Loading)
      matOpenRef  <- VarRef.make(false)
      matKeyRef   <- VarRef.make[Option[MatrixCacheKey]](None)
      finMapRef   <- VarRef.make(Map.empty[ComponentKey, List[Finish]])
      limMapRef   <- VarRef.make(Map.empty[ComponentKey, Map[FinishType, BigDecimal]])
      seqRef      <- VarRef.make(0L)
      dockRef     <- VarRef.make(false)
      feedbackRef <- VarRef.make[CartFeedback](CartFeedback.Idle)
      noteRef     <- VarRef.make("")
      lineModeRef <- VarRef.make[Option[CartLineMode]](None)
      catRevRef   <- VarRef.make(0)
      baseRef     <- VarRef.make(initDraft)
      loadsRef    <- VarRef.make(0)
      lds         <- loaders.fold(Loaders.make)(l => ZIO.succeed(l))
      ctrl = new ConfiguratorController(
        client,
        catalogRef,
        i18n,
        currency,
        dispCurRef,
        sessionToken,
        draftRef,
        quoteRef,
        matrixRef,
        matOpenRef,
        matKeyRef,
        finMapRef,
        limMapRef,
        seqRef,
        dockRef,
        feedbackRef,
        noteRef,
        lineModeRef,
        catRevRef,
        baseRef,
        loadsRef,
        lds
      )
      _ <- ctrl.startLoaders
    yield ctrl

  /** The finished size of everything flat. */
  def sizeOf(dims: ProductDimensions): Option[Dimension2D] = dims match
    case ProductDimensions.Flat2D(size)       => Some(size)
    case ProductDimensions.Folded2D(size, _)  => Some(size)
    case ProductDimensions.PrintArea(size, _) => Some(size)
    case _                                    => None

  def resize(dims: ProductDimensions)(f: Dimension2D => Dimension2D): ProductDimensions = dims match
    case ProductDimensions.Flat2D(size)          => ProductDimensions.Flat2D(f(size))
    case ProductDimensions.Folded2D(size, fold)  => ProductDimensions.Folded2D(f(size), fold)
    case ProductDimensions.PrintArea(size, name) => ProductDimensions.PrintArea(f(size), name)
    case other                                   => other

  def isSquare(size: Dimension2D): Boolean = size.width.value == size.height.value

  /** `d` with only what `catalog` still offers; another product when its category is gone. */
  private def adjustedTo(catalog: ProductCatalog)(d: DraftConfig): DraftConfig =
    catalog.categories.get(d.categoryId).filter(_.enabled) match
      case None      => firstEnabledCategory(catalog).fold(d)(initialDraftForCategory(_, catalog))
      case Some(cat) =>
        val components = d.components.map { comp =>
          val template   = cat.templateFor(comp.key)
          val materialId =
            if catalog.materials.get(comp.materialId).exists(_.enabled) then comp.materialId
            else
              template
                .map(_.allowedMaterialIds)
                .getOrElse(catalog.materials.keySet)
                .find(id => catalog.materials.get(id).exists(_.enabled))
                .getOrElse(comp.materialId)
          val methodId =
            if template.forall(_.printable) then
              comp.printingMethodId.filter(id => catalog.printingMethods.get(id).exists(_.enabled)).orElse {
                val allowed = template.flatMap(_.allowedPrintingMethodIds).getOrElse(cat.allowedPrintingMethodIds)
                val pool    = if allowed.nonEmpty then allowed else catalog.printingMethods.keySet
                pool.find(id => catalog.printingMethods.get(id).exists(_.enabled))
              }
            else None
          val finishes = comp.finishes.filter(f => catalog.finishes.get(f.finishId).exists(_.enabled))
          comp.copy(materialId = materialId, printingMethodId = methodId, finishes = finishes)
        }
        val preset = d.activePresetId.filter(id => cat.presets.exists(p => p.id == id && isPresetAvailable(p, catalog)))
        d.copy(activePresetId = preset, components = components)

  /** Whether two drafts configure the same priced product (category, components, specs, speed). */
  def samePricing(a: DraftConfig, b: DraftConfig): Boolean =
    a.categoryId == b.categoryId && a.components == b.components && a.specs == b.specs && a.speed == b.speed

  /** A draft of a validated configuration (cart line, assistant proposal): no preset, no artworks. */
  def draftFromCmd(cmd: ConfigureProductCmd, speed: ManufacturingSpeed): DraftConfig =
    val comps = cmd.components.toList.map(c =>
      DraftComponent(c.key, c.materialId, c.printingMethodId, c.inkConfiguration, c.finishes)
    )
    DraftConfig(
      categoryId = cmd.categoryId,
      activePresetId = None,
      activeComponentKey = comps.headOption.map(_.key).getOrElse(ComponentKey.Main),
      components = comps,
      specs = cmd.specs,
      speed = speed
    )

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
