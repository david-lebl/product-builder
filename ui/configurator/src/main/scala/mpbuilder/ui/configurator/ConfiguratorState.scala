package mpbuilder.ui.configurator

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.identity.{IdentityError, SessionToken}
import mpbuilder.ordering.OrderLineId
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.shared.components.{ArtworkComponents, PriceMatrixStatus}
import mpbuilder.ui.ports.{BrowserPickedFile, UploadIssue}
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
    proofSvg: IArray[Byte],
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
  def decodeProof(dataUrl: String): Option[IArray[Byte]] =
    val marker = ";base64,"
    dataUrl.indexOf(marker) match
      case -1                                => None
      case at if dataUrl.startsWith("data:") =>
        scala.util
          .Try(java.util.Base64.getDecoder.decode(dataUrl.substring(at + marker.length)))
          .toOption
          .map(IArray.unsafeFromArray(_))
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
    val catalogRef: Ref[ProductCatalog],
    val i18n: AppI18n[Language],
    val currency: Signal[Currency],
    val displayCurrency: Ref[Currency],
    val sessionToken: Signal[Option[SessionToken]],
    val draft: Ref[DraftConfig],
    val quoteStatus: Ref[QuoteStatus],
    val priceMatrix: Ref[PriceMatrixStatus],
    /** Whether the Quantity & Speed Price Matrix popup modal is open. */
    val priceMatrixOpen: Ref[Boolean],
    private val matrixKeyRef: Ref[Option[ConfiguratorController.MatrixCacheKey]],
    val compatibleFinishesMap: Ref[Map[ComponentKey, List[Finish]]],
    val finishLimitsMap: Ref[Map[ComponentKey, Map[FinishType, BigDecimal]]],
    private val seqRef: Ref[Long],
    val materialPicker: mpbuilder.ui.kit.components.ComboBox.Handle,
    /** Mobile/tablet price dock: expanded into the full price-detail sheet. */
    val dockExpanded: Ref[Boolean],
    /** Add-to-cart button feedback shared by the desktop sidebar and the mobile dock. */
    val cartFeedback: Ref[CartFeedback],
    /** Customer's optional production instructions for the line being configured (sent with add-to-cart). */
    val productionNote: Ref[String],
    /** The cart line being edited or copied (`None` while configuring a new product). */
    val lineMode: Ref[Option[CartLineMode]],
    /** Bumped on every catalog update, so the live quote re-prices against the new catalog. */
    private val catalogRevision: Ref[Int],
    /** The draft as last loaded (category, preset, cart line, assistant proposal); the shopper's changes since make
      * it edited (see [[hasUserEdits]]).
      */
    private val baseline: Ref[DraftConfig],
    /** Counts the drafts loaded over the current one. The fields start again with each: a text they did not accept
      * belongs to the draft before.
      */
    val draftLoads: Ref[Int],
    /** Background loads observing the draft (event handlers never await them). */
    val loaders: Loaders
):

  /** Waits until the live quote and price-matrix loads have caught up with the current state (tests). */
  def settled: IO[Unit] = loaders.settled

  /** Loads a cart line's configuration — artworks and production note included — into the draft. */
  def loadCartLine(cfg: CartLineConfiguration, mode: CartLineMode): IO[Unit] =
    for
      _ <- load(ConfiguratorController.draftFromCmd(cfg.cmd, cfg.speed).copy(artworks = cfg.artworks))
      _ <- productionNote.set(cfg.productionNote.getOrElse(""))
      _ <- cartFeedback.set(CartFeedback.Idle)
      _ <- lineMode.set(Some(mode))
    yield ()

  /** Loads a configuration the storefront assistant proposed (validated and priced by the engine) as a new product:
    * no preset, no artworks, no production note, no cart line. The live quote re-prices it as usual.
    */
  def applyProposal(cmd: ConfigureProductCmd, speed: ManufacturingSpeed): IO[Unit] =
    for
      _ <- load(ConfiguratorController.draftFromCmd(cmd, speed))
      _ <- productionNote.set("")
      _ <- cartFeedback.set(CartFeedback.Idle)
      _ <- lineMode.set(None)
    yield ()

  /** Whether the shopper changed anything since the draft was last loaded (options, quantity or speed), attached an
    * artwork or a production note, or is editing a cart line — work that replacing the draft would lose.
    */
  def hasUserEdits: IO[Boolean] =
    for
      d    <- draft.get
      base <- baseline.get
      note <- productionNote.get
      mode <- lineMode.get
    yield mode.isDefined || d.artworks.nonEmpty || d.designs.nonEmpty || note.trim.nonEmpty ||
      !ConfiguratorController.samePricing(d, base)

  /** Replaces the draft with a freshly loaded one, which becomes the baseline of [[hasUserEdits]]. */
  private def load(next: DraftConfig): IO[Unit] =
    draft.set(next) *> baseline.set(next) *> draftLoads.update(_ + 1)

  /** Stops editing / copying a cart line. The draft keeps its configuration but lets go of the line's artworks and
    * note, which stay with the line.
    */
  def leaveLineMode: IO[Unit] =
    lineMode.get.flatMap {
      case None    => IO.unit
      case Some(_) => clearDraftArtworks
    }

  /** The cart line `lineId` is gone: an edit of it continues as a new product (its artworks are plain drafts now). */
  def onCartLineRemoved(lineId: OrderLineId): IO[Unit] =
    lineMode.get.flatMap {
      case Some(mode) if mode.lineId == lineId => lineMode.set(None)
      case _                                   => IO.unit
    }

  def setDisplayCurrency(cur: Currency): IO[Unit] =
    for
      prev <- displayCurrency.get
      _    <-
        if prev == cur then IO.unit
        else displayCurrency.set(cur)
    yield ()

  def toggleDock: IO[Unit] = dockExpanded.update(!_)

  def collapseDock: IO[Unit] = dockExpanded.set(false)

  /** Runs the host's add-to-cart action with button feedback; a success collapses the dock and briefly shows "Added ✓". */
  def runAddToCart(action: => IO[Boolean]): IO[Unit] =
    cartFeedback.get.flatMap {
      case CartFeedback.Adding => IO.unit
      case _                   =>
        for
          _  <- cartFeedback.set(CartFeedback.Adding)
          ok <- action
          _  <- if ok then onAdded else cartFeedback.set(CartFeedback.Idle)
        yield ()
    }

  private def onAdded: IO[Unit] =
    for
      _ <- cartFeedback.set(CartFeedback.Added)
      _ <- dockExpanded.set(false)
      _ <- (IO.sleep(ConfiguratorController.AddedFeedback) *> resetAddedFeedback).start
    yield ()

  private def resetAddedFeedback: IO[Unit] =
    cartFeedback.get.flatMap(s => if s == CartFeedback.Added then cartFeedback.set(CartFeedback.Idle) else IO.unit)

  def currentCategory(d: DraftConfig, catalog: ProductCatalog): Option[ProductCategory] =
    catalog.categories.get(d.categoryId).filter(_.enabled)

  def updateCatalog(next: ProductCatalog): IO[Unit] =
    for
      _ <- catalogRef.set(next)
      d <- draft.get
      adjusted =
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
      _ <- if adjusted != d then draft.set(adjusted) *> rebase(d, adjusted) else IO.unit
      _ <- catalogRevision.update(_ + 1)
    yield ()

  def selectCategory(catId: CategoryId): IO[Unit] =
    catalogRef.get.flatMap { catalog =>
      catalog.categories.get(catId).filter(_.enabled) match
        case None      => IO.unit
        case Some(cat) =>
          startOver(ConfiguratorController.initialDraftForCategory(cat, catalog))
    }

  def applyPreset(catId: CategoryId, presetId: PresetId): IO[Unit] =
    catalogRef.get.flatMap { catalog =>
      catalog.categories.get(catId).filter(_.enabled) match
        case None      => IO.unit
        case Some(cat) =>
          cat.presets.find(p => p.id == presetId && ConfiguratorController.isPresetAvailable(p, catalog)) match
            case None         => selectCategory(catId)
            case Some(preset) =>
              startOver(ConfiguratorController.draftFromPreset(cat, preset))
    }

  /** Replaces the configuration with `next`, keeping the uploaded artworks of components `next` still has (they
    * are the customer's files, and an edited cart line must not lose its artwork to a preset switch).
    */
  private def startOver(next: DraftConfig): IO[Unit] =
    draft.update { cur =>
      val keys = next.components.map(_.key).toSet
      next.copy(artworks = cur.artworks.filter((k, _) => keys(k)), designs = cur.designs.filter((k, _) => keys(k)))
    } *> baseline.set(next) *> draftLoads.update(_ + 1)

  /** A change the shopper did not make (catalog update, pruned finishes) keeps an unedited draft unedited. */
  private def rebase(before: DraftConfig, after: DraftConfig): IO[Unit] =
    baseline.get.flatMap(base =>
      if ConfiguratorController.samePricing(before, base) then baseline.set(after) else IO.unit
    )

  def selectComponentTab(key: ComponentKey): IO[Unit] =
    draft.updateAndGet(_.copy(activeComponentKey = key)).void

  def updateComponent(key: ComponentKey)(f: DraftComponent => DraftComponent): IO[Unit] =
    for _ <- draft.updateAndGet { d =>
        d.copy(
          activePresetId = None,
          components = d.components.map(c => if c.key == key then f(c) else c)
        )
      }
    yield ()

  def updateMaterial(key: ComponentKey, materialId: MaterialId): IO[Unit] =
    updateComponent(key)(c => c.copy(materialId = materialId))

  def updatePrintingMethod(key: ComponentKey, methodId: PrintingMethodId): IO[Unit] =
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

  def updateInk(key: ComponentKey, ink: InkConfiguration): IO[Unit] =
    updateComponent(key)(_.copy(inkConfiguration = Some(ink)))

  def toggleFinish(key: ComponentKey, finish: Finish): IO[Unit] =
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

  def updateFinishSide(key: ComponentKey, finishId: FinishId, side: FinishSide): IO[Unit] =
    updateComponent(key) { c =>
      c.copy(finishes = c.finishes.map(f => if f.finishId == finishId then f.copy(requestedSide = Some(side)) else f))
    }

  def updateFinishParams(key: ComponentKey, finishId: FinishId, params: FinishParams): IO[Unit] =
    updateComponent(key) { c =>
      c.copy(finishes = c.finishes.map(f => if f.finishId == finishId then f.copy(params = Some(params)) else f))
    }

  def updateSpecs(f: ProductSpecs => ProductSpecs): IO[Unit] =
    for _ <- draft.updateAndGet(d => d.copy(activePresetId = None, specs = f(d.specs)))
    yield ()

  def updateSpeed(speed: ManufacturingSpeed): IO[Unit] =
    for _ <- draft.updateAndGet(_.copy(speed = speed))
    yield ()

  def openPriceMatrix: IO[Unit] =
    priceMatrixOpen.set(true)

  def closePriceMatrix: IO[Unit] =
    priceMatrixOpen.set(false)

  def selectQuantityAndSpeed(qty: Quantity, speed: ManufacturingSpeed): IO[Unit] =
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
  ): EitherT[IO, UploadIssue, Unit] =
    for
      d   <- EitherT.liftF(draft.get)
      tok <- EitherT.liftF(sessionToken.current)
      t   <- EitherT.fromOption[IO](tok, UploadIssue.SignInRequired)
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
      _ <- EitherT.liftF(d.artworks.get(slot.key).toList.traverse_(prev => client.deleteDraftArtwork(t, prev.id).value))
      view <- client.uploadDraftArtwork(t, slot.key, trim, pages, payload).leftMap(UploadIssue.fromStorefront)
      _    <- EitherT.liftF(draft.update { cur =>
        val designs = slot.design.fold(cur.designs - slot.key)(dz => cur.designs.updated(slot.key, dz.designId))
        cur.copy(artworks = cur.artworks.updated(slot.key, view), designs = designs)
      })
    yield ()

  def removeDraftArtwork(key: ComponentKey): IO[Unit] =
    for
      d   <- draft.get
      tok <- sessionToken.current
      _   <- d.artworks.get(key).zip(tok).toList.traverse_ { case (existing, t) =>
        client.deleteDraftArtwork(t, existing.id).value
      }
      _ <- draft.update(cur => cur.copy(artworks = cur.artworks - key, designs = cur.designs - key))
    yield ()

  /** Hands the draft's artworks and note off (to a cart line or a quick order) and ends any cart-line mode. */
  def clearDraftArtworks: IO[Unit] =
    draft
      .update(_.copy(artworks = Map.empty, designs = Map.empty))
      .flatMap(_ => productionNote.set(""))
      .flatMap(_ => lineMode.set(None))

  /** The production note to attach to the line (`None` when blank). */
  def currentProductionNote: IO[Option[String]] =
    productionNote.get.map(n => Option(n.trim).filter(_.nonEmpty))

  def buildConfigureCmd(d: DraftConfig): IO[ConfigureProductCmd] =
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

  /** Starts the loads that follow the draft for as long as the enclosing `Resource` lives:
    *   - the live quote (with compatible finishes & parameter limits) re-prices on every change of the draft's pricing
    *     inputs, currency, session, language or catalog — a change interrupts the quote still in flight;
    *   - the price matrix loads while its popup is open, keyed by everything but the quantity & speed it picks.
    */
  private def startLoaders: Resource[IO, Unit] =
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
        case None      => Resource.unit[IO]
        case Some(key) => showPriceMatrix(key)
      }
    yield ()

  /** Refreshes compatible finishes and parameter limits, prunes finishes that became incompatible, then prices it. */
  private def loadQuote(key: ConfiguratorController.QuoteKey): IO[Unit] =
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
            .flatMap(now => if now.components == pruned then rebase(d, now) else IO.unit)
        else
          for
            cmd <- buildConfigureCmd(d)
            res <- client
              .configureAndQuote(
                cmd = cmd,
                currency = key.currency,
                speed = d.speed,
                sessionToken = key.sessionToken,
                promoCode = None,
                lang = key.language
              )
              .value
              .attempt
            _ <- quoteStatus.set(ConfiguratorController.quoteStatusOf(res, "ui-runtime"))
          yield ()
    yield ()

  /** Shows the matrix for `key`: kept when it is already loaded, otherwise (re)loaded in the observer's scope. */
  private def showPriceMatrix(key: ConfiguratorController.MatrixCacheKey): Resource[IO, Unit] =
    for
      shown <- Resource.eval(matrixKeyRef.get)
      cur   <- Resource.eval(priceMatrix.get)
      ready = cur match
        case PriceMatrixStatus.Ready(_) => shown.contains(key)
        case _                          => false
      _ <-
        if ready then Resource.unit[IO]
        else
          Resource.eval(matrixKeyRef.set(Some(key)) *> priceMatrix.set(PriceMatrixStatus.Loading)) *>
            loaders.fork(loadPriceMatrix(key))
    yield ()

  private def loadPriceMatrix(key: ConfiguratorController.MatrixCacheKey): IO[Unit] =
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
      matRes <- (client
        .quotePriceMatrix(
          cmd,
          PriceMatrixTiers.forAnchor(anchorQty),
          key.currency,
          key.sessionToken,
          promoCode = None
        ))
        .value
        .attempt
      _ <- priceMatrix.set(ConfiguratorController.matrixStatusOf(matRes, "price-matrix"))
    yield ()

  private def loadComponentCapabilities(d: DraftConfig): IO[ConfiguratorController.Capabilities] =
    for entries <- d.components.traverse { comp =>
        val selectedIds = comp.finishes.map(_.finishId).toSet
        for
          finRes <- client
            .compatibleFinishes(
              categoryId = d.categoryId,
              componentKey = comp.key,
              materialId = comp.materialId,
              printingMethodId = comp.printingMethodId,
              alreadySelectedFinishIds = selectedIds
            )
            .value
          limRes <- client
            .finishParameterLimits(
              categoryId = d.categoryId,
              componentKey = comp.key,
              materialId = comp.materialId,
              printingMethodId = comp.printingMethodId
            )
            .value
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

  /** A quote call's outcome (`.value.attempt`) as a status (a defect becomes a failure tagged `ruleId`, never a lost
    * error).
    */
  def quoteStatusOf(
      res: Either[Throwable, Either[StorefrontError, ProductBuilderQuoteResult]],
      ruleId: String
  ): QuoteStatus =
    res match
      case Right(Right(q))  => QuoteStatus.Ready(q)
      case Right(Left(err)) => QuoteStatus.Failed(err)
      case Left(ex)         => QuoteStatus.Failed(runtimeFailure(ruleId, ex))

  /** A price-matrix call's outcome (`.value.attempt`) as a status (a defect becomes a failure tagged `ruleId`). */
  def matrixStatusOf(res: Either[Throwable, Either[StorefrontError, PriceMatrix]], ruleId: String): PriceMatrixStatus =
    res match
      case Right(Right(m))  => PriceMatrixStatus.Ready(m)
      case Right(Left(err)) => PriceMatrixStatus.Failed(err)
      case Left(ex)         => PriceMatrixStatus.Failed(runtimeFailure(ruleId, ex))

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
      client: StorefrontFacade,
      catalog: ProductCatalog,
      i18n: AppI18n[Language],
      currency: Signal[Currency],
      sessionToken: Signal[Option[SessionToken]],
      initialCategoryId: Option[CategoryId] = None,
      initialPresetId: Option[PresetId] = None,
      /** Shared with the host's own loads so one `settled` covers both; a fresh registry when absent. */
      loaders: Option[Loaders] = None
  ): Resource[IO, ConfiguratorController] =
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
      lds  <- loaders.fold(Loaders.init)(l => Resource.pure[IO, Loaders](l))
      ctrl <- Resource.eval(
        for
          initCur   <- currency.current
          matPicker <- mpbuilder.ui.kit.components.ComboBox.Handle.make
        yield new ConfiguratorController(
          client,
          Ref.make(catalog),
          i18n,
          currency,
          Ref.make[Currency](if initCur == Currency.EUR then Currency.EUR else Currency.CZK),
          sessionToken,
          Ref.make(initDraft),
          Ref.make[QuoteStatus](QuoteStatus.Loading),
          Ref.make[PriceMatrixStatus](PriceMatrixStatus.Loading),
          Ref.make(false),
          Ref.make[Option[MatrixCacheKey]](None),
          Ref.make(Map.empty[ComponentKey, List[Finish]]),
          Ref.make(Map.empty[ComponentKey, Map[FinishType, BigDecimal]]),
          Ref.make(0L),
          matPicker,
          Ref.make(false),
          Ref.make[CartFeedback](CartFeedback.Idle),
          Ref.make(""),
          Ref.make[Option[CartLineMode]](None),
          Ref.make(0),
          Ref.make(initDraft),
          Ref.make(0),
          lds
        )
      )
      _ <- ctrl.startLoaders
    yield ctrl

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
