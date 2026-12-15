package mpbuilder.ui.storefront.assistant

import kyo.*
import mpbuilder.catalog.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.configurator.ConfiguratorController

/** The Phase 1 demo assistant: a keyword and slot-filling state machine over the transcript, running in the browser
  * against the (in-memory) storefront facade. It understands a handful of guided flows (business cards, flyers and
  * stickers that are shiny, matte or eco) in English and Czech, and small edits of the configuration on screen ("make
  * it 500", "add rounded corners").
  *
  * It never makes up a price: every proposal is built from the closest catalog preset, with materials and finishes
  * picked by catalog attributes, then validated and priced by `StorefrontFacade.configureAndQuote` in the shopper's
  * session. A combination the engine rejects falls back to the preset.
  *
  * @param typingDelay
  *   an artificial pause before each reply, so the demo reads like a chat (zero in tests)
  */
final class ScriptedAssistant(facade: StorefrontFacade, typingDelay: Duration = ScriptedAssistant.TypingDelay)
    extends AssistantPort:
  import ScriptedAssistant.*

  def send(request: AssistantRequest): AssistantReply < Async =
    for
      _       <- if typingDelay > Duration.Zero then Async.sleep(typingDelay) else Kyo.unit
      catalog <- facade.getCatalog
      message <- respond(request, catalog)
    yield AssistantReply(message)

  private def respond(req: AssistantRequest, catalog: ProductCatalog): AssistantMessage < Async =
    val now = Parsed.of(req.text)
    if now.reset then Kyo.lift(fallback(catalog, "assistant-start-over"))
    else
      val merged = (openRequest(req.transcript).map(Parsed.of) :+ now).reduceLeft(_.andThen(_))
      merged.product.flatMap(findCategory(catalog, _)) match
        case Some(cat) => fillSlots(req, catalog, cat, merged)
        case None      =>
          val base = req.currentDraft.orElse(lastProposal(req.transcript).map(p => AssistantDraft(p.cmd, p.speed)))
          base match
            case Some(draft) if merged.product.isEmpty && now.isEdit => edit(req, catalog, draft, now)
            case _ => Kyo.lift(fallback(catalog, "assistant-fallback"))

  // ── Slot filling: product → quantity & sides → finish → proposal ─────────────────────────────────────────────────

  private def fillSlots(
      req: AssistantRequest,
      catalog: ProductCatalog,
      cat: ProductCategory,
      slots: Parsed
  ): AssistantMessage < Async =
    val presets = cat.presets.filter(ConfiguratorController.isPresetAvailable(_, catalog))
    if presets.isEmpty then Kyo.lift(fallback(catalog, "assistant-fallback"))
    else
      val preset  = closestPreset(catalog, presets, slots)
      val product = Map("product" -> cat.name)
      val sides   = if singleSidedOnly(catalog, preset) then Some(Sides.One) else slots.sides
      val options =
        finishOptions(slots.style).filter(c => c == FinishChoice.NoFinish || resolveFinish(catalog, cat, c).isDefined)
      val finish =
        slots.finish.orElse(Option.when(slots.style.contains(Look.Eco) || options.size <= 1)(FinishChoice.NoFinish))
      val qtyChips =
        quantityChoices(preset).map(q => QuickReply(localized("assistant-chip-quantity", "count" -> q.toString)))
      val sideChips =
        List(QuickReply(localized("assistant-chip-front-only")), QuickReply(localized("assistant-chip-both-sides")))
      (slots.quantity, sides, finish) match
        case (None, None, _) =>
          Kyo.lift(assistant(AssistantText.Localized("assistant-ask-quantity-sides", product), qtyChips ++ sideChips))
        case (None, Some(_), _) =>
          Kyo.lift(assistant(AssistantText.Localized("assistant-ask-quantity", product), qtyChips))
        case (Some(_), None, _) =>
          Kyo.lift(assistant(localized("assistant-ask-sides"), sideChips))
        case (Some(_), Some(_), None) =>
          val question = slots.style match
            case Some(Look.Shiny) => "assistant-ask-finish-shiny"
            case Some(Look.Matte) => "assistant-ask-finish-matte"
            case _                => "assistant-ask-finish"
          Kyo.lift(assistant(localized(question), options.map(c => QuickReply(localized(chipKey(c))))))
        case (Some(qty), Some(side), Some(choice)) =>
          propose(req, catalog, cat, preset, slots.style, qty, side, choice)

  /** Builds the configuration, validates and prices it; falls back to the preset (at the asked quantity) when the
    * engine rejects it.
    */
  private def propose(
      req: AssistantRequest,
      catalog: ProductCatalog,
      cat: ProductCategory,
      preset: CategoryPreset,
      style: Option[Look],
      qty: Int,
      sides: Sides,
      choice: FinishChoice
  ): AssistantMessage < Async =
    val product  = Map("product" -> cat.name)
    val finish   = resolveFinish(catalog, cat, choice)
    val wanted   = buildFromPreset(catalog, cat, preset, style, qty, sides, Some(finish.map(choice -> _)))
    val fallback = buildFromPreset(catalog, cat, preset, None, qty, presetSides(preset), None)
    quote(req, wanted).map {
      case Result.Success(q) =>
        val key =
          if choice != FinishChoice.NoFinish && finish.isEmpty then "assistant-proposal-finish-unavailable"
          else "assistant-proposal"
        Kyo.lift(proposalMessage(catalog, cat, AssistantText.Localized(key, product), wanted, q))
      case Result.Failure(err) =>
        quote(req, fallback).map {
          case Result.Success(q) =>
            val text = AssistantText.Localized("assistant-proposal-fallback", product + ("reason" -> firstReason(err)))
            proposalMessage(catalog, cat, text, fallback, q)
          case Result.Failure(err2) =>
            assistant(AssistantText.Localized("assistant-cannot-price", Map("reason" -> firstReason(err2))), Nil)
          case Result.Panic(_) => assistant(localized("assistant-fallback"), Nil)
        }
      case Result.Panic(_) => Kyo.lift(assistant(localized("assistant-fallback"), Nil))
    }

  // ── Edits of the configuration on screen (or of the last proposal) ───────────────────────────────────────────────

  private def edit(
      req: AssistantRequest,
      catalog: ProductCatalog,
      base: AssistantDraft,
      change: Parsed
  ): AssistantMessage < Async =
    catalog.categories.get(base.cmd.categoryId).filter(_.enabled) match
      case None      => Kyo.lift(fallback(catalog, "assistant-fallback"))
      case Some(cat) =>
        val main      = base.cmd.components.head
        val template  = cat.templateFor(main.key)
        val twoSided  = main.inkConfiguration.exists(_.isDoubleSided)
        val finishOpt = change.finish.orElse(change.style.flatMap {
          case Look.Shiny => Some(FinishChoice.GlossLamination)
          case Look.Matte => Some(FinishChoice.MatteLamination)
          case Look.Eco   => None
        })
        val withFinish = finishOpt match
          case None         => Right(main.finishes)
          case Some(choice) =>
            val kept = main.finishes.filterNot(f => catalog.finishes.get(f.finishId).exists(isLook))
            if choice == FinishChoice.NoFinish then Right(kept)
            else
              resolveFinish(catalog, cat, choice) match
                case Some(f) => Right(kept :+ selectionFor(f, choice, twoSided))
                case None    => Left(chipKey(choice))
        val withCorners = withFinish.map { finishes =>
          val corners = allowedFinishes(catalog, cat, template).find(_.finishType == FinishType.RoundCorners)
          (change.corners, corners) match
            case (Some(true), Some(f)) if !finishes.exists(_.finishId == f.id) =>
              finishes :+ selectionFor(f, FinishChoice.NoFinish, twoSided)
            case (Some(false), _) =>
              finishes.filterNot(s => catalog.finishes.get(s.finishId).exists(_.finishType == FinishType.RoundCorners))
            case _ => finishes
        }
        withCorners match
          case Left(_) =>
            Kyo.lift(
              assistant(
                AssistantText.Localized("assistant-edit-unavailable", Map("product" -> cat.name)),
                Nil
              )
            )
          case Right(finishes) =>
            val specs = change.quantity.fold(base.cmd.specs)(q => base.cmd.specs.copy(quantity = Quantity.unsafe(q)))
            val cmd   = base.cmd.copy(
              configurationId = AssistantConfigurationId,
              components = NonEmptyChunk(main.copy(finishes = finishes), base.cmd.components.tail*),
              specs = specs
            )
            quote(req, AssistantDraft(cmd, base.speed)).map {
              case Result.Success(q) =>
                proposalMessage(catalog, cat, localized("assistant-edit-done"), AssistantDraft(cmd, base.speed), q)
              case Result.Failure(err) =>
                assistant(AssistantText.Localized("assistant-edit-invalid", Map("reason" -> firstReason(err))), Nil)
              case Result.Panic(_) => assistant(localized("assistant-fallback"), Nil)
            }
        end match

  // ── Replies ──────────────────────────────────────────────────────────────────────────────────────────────────────

  private def proposalMessage(
      catalog: ProductCatalog,
      cat: ProductCategory,
      text: AssistantText,
      draft: AssistantDraft,
      q: ProductBuilderQuoteResult
  ): AssistantMessage =
    val qty     = draft.cmd.specs.quantity.value
    val main    = draft.cmd.components.head
    val corners = allowedFinishes(catalog, cat, cat.templateFor(main.key)).find(_.finishType == FinishType.RoundCorners)
    val hasRound = corners.exists(f => main.finishes.exists(_.finishId == f.id))
    val chips    =
      List(QuickReply(localized("assistant-chip-make-quantity", "count" -> (qty * 2).toString))) ++
        corners.map(_ =>
          QuickReply(localized(if hasRound then "assistant-chip-corners-off" else "assistant-chip-corners-on"))
        ) :+ QuickReply(localized("assistant-chip-something-else"))
    AssistantMessage(AssistantRole.Assistant, text, chips, Some(AssistantProposal(draft.cmd, draft.speed, q)))

  private def fallback(catalog: ProductCatalog, key: String): AssistantMessage =
    val products = DemoProduct.values.toList.flatMap(findCategory(catalog, _))
    assistant(localized(key), products.map(c => QuickReply(AssistantText.Catalog(c.name))))

  private def quote(
      req: AssistantRequest,
      draft: AssistantDraft
  ): Result[StorefrontError, ProductBuilderQuoteResult] < Async =
    Abort
      .run[StorefrontError](
        facade.configureAndQuote(draft.cmd, req.currency, draft.speed, Some(req.session), promoCode = None, req.lang)
      )
      .map {
        case Result.Panic(ex) =>
          val reason = LocalizedString(Option(ex.getMessage).getOrElse("Error"))
          Result.Failure(StorefrontError.CatalogFailure(CatalogError.RuleViolation(RuleId.unsafe("assistant"), reason)))
        case other => other
      }

end ScriptedAssistant

object ScriptedAssistant:

  val TypingDelay: Duration = 700.millis

  private val AssistantConfigurationId: ConfigurationId = ConfigurationId.unsafe("cfg-assistant")

  // ── What the shopper said ────────────────────────────────────────────────────────────────────────────────────────

  /** The products the demo knows. A product is found in the catalog by its category name (EN or CS), so an admin
    * catalog edit is followed without code changes.
    */
  enum DemoProduct(val keywords: List[String], val categoryNames: List[String]) derives CanEqual:
    case BusinessCards
        extends DemoProduct(
          List("business card", "visiting card", "name card", "vizit"),
          List("business card", "vizit")
        )
    case Flyers extends DemoProduct(List("flyer", "leaflet", "letak", "letac"), List("flyer", "letak"))
    case Stickers
        extends DemoProduct(List("sticker", "label", "samolep", "etiket", "nalepk"), List("sticker", "samolep"))

  enum Look derives CanEqual:
    case Shiny, Matte, Eco

  enum Sides derives CanEqual:
    case One, Both

  enum FinishChoice derives CanEqual:
    case GlossLamination, MatteLamination, SpotUv, GoldFoil, SoftTouch, NoFinish

  /** The slots one message fills; [[andThen]] merges a later message over an earlier one. */
  final case class Parsed(
      product: Option[DemoProduct] = None,
      quantity: Option[Int] = None,
      sides: Option[Sides] = None,
      style: Option[Look] = None,
      finish: Option[FinishChoice] = None,
      corners: Option[Boolean] = None,
      reset: Boolean = false
  ):
    def andThen(later: Parsed): Parsed =
      Parsed(
        later.product.orElse(product),
        later.quantity.orElse(quantity),
        later.sides.orElse(sides),
        later.style.orElse(style),
        later.finish.orElse(finish),
        later.corners.orElse(corners),
        later.reset
      )

    /** Whether it changes an existing configuration. */
    def isEdit: Boolean = quantity.isDefined || finish.isDefined || corners.isDefined || style.isDefined

  object Parsed:
    def of(text: String): Parsed =
      val t = fold(text)
      Parsed(
        product = DemoProduct.values.find(_.keywords.exists(t.contains)).orElse {
          // A bare "cards" means business cards (but not postcards).
          Option.when(t.contains("card") && !t.contains("postcard"))(DemoProduct.BusinessCards)
        },
        quantity = quantityIn(t),
        sides = sidesIn(t),
        style = styleIn(t),
        finish = finishIn(t),
        corners = cornersIn(t),
        reset = containsAny(
          t,
          "start over",
          "something else",
          "another product",
          "new product",
          "zacit znovu",
          "neco jineho",
          "jiny produkt",
          "reset"
        )
      )

  private def containsAny(t: String, words: String*): Boolean = words.exists(t.contains)

  private def sidesIn(t: String): Option[Sides] =
    if containsAny(
        t,
        "both",
        "double",
        "two-sided",
        "two sides",
        "2 sides",
        "4/4",
        "oboustran",
        "obe strany",
        "obou stran"
      )
    then Some(Sides.Both)
    else if containsAny(
        t,
        "one side",
        "one-sided",
        "single",
        "front only",
        "only front",
        "4/0",
        "jednostran",
        "jen predni",
        "pouze predni",
        "jen z predni"
      )
    then Some(Sides.One)
    else None

  /** Whether a word of folded `t` starts with one of `prefixes` ("lesk" matches "leskle", "eco" does not match "second"). */
  private def wordStarting(t: String, prefixes: String*): Boolean =
    t.split("[^a-z0-9-]+").exists(w => prefixes.exists(w.startsWith))

  private def isMatte(t: String): Boolean =
    t.split("[^a-z0-9-]+").exists(w => w == "matt" || w == "matte" || w.startsWith("matn"))

  private def styleIn(t: String): Option[Look] =
    if wordStarting(t, "eco", "eko", "recycl", "recykl", "sustainab", "green", "kraft", "prirodn", "udrzitel")
    then Some(Look.Eco)
    else if isMatte(t) then Some(Look.Matte)
    else if wordStarting(t, "shin", "gloss", "lesk", "glanc") then Some(Look.Shiny)
    else None

  private def finishIn(t: String): Option[FinishChoice] =
    val negated = containsAny(t, "no lamin", "without lamin", "bez lamin", "remove lamin", "odstran lamin")
    if negated || containsAny(t, "simple", "no finish", "plain", "jednoduch", "bez uprav", "bez povrch") then
      Some(FinishChoice.NoFinish)
    else if wordStarting(t, "foil", "gold", "foli", "zlat") then Some(FinishChoice.GoldFoil)
    else if wordStarting(t, "uv", "highlight") then Some(FinishChoice.SpotUv)
    else if containsAny(t, "soft-touch", "soft touch", "softtouch") then Some(FinishChoice.SoftTouch)
    else if t.contains("lamin") then
      Some(if isMatte(t) then FinishChoice.MatteLamination else FinishChoice.GlossLamination)
    else None

  private def cornersIn(t: String): Option[Boolean] =
    if containsAny(
        t,
        "no round",
        "without round",
        "remove round",
        "square corner",
        "bez zaobl",
        "odstran zaobl",
        "hranat"
      )
    then Some(false)
    else if containsAny(t, "round", "zaobl") then Some(true)
    else None

  /** The first number that reads as a piece count: "250", "250 pcs", "1 000 ks", "make it 500" — not a size ("85×55
    * mm", "A5"), a grammage ("350 g"), an ink notation ("4/4") or a side count ("2 sides").
    */
  private[assistant] def quantityIn(t: String): Option[Int] =
    val notAfter = List("mm", "cm", "/", "×", "x", "%", "side", "stran", "gsm", "g ", "g,", "g.")
    val numbers  = "\\d+(?:[ .,]\\d{3})*".r
    numbers
      .findAllMatchIn(t)
      .toList
      .collectFirst {
        case m if (m.start == 0 || !(t(m.start - 1).isLetterOrDigit || "/×.,".contains(t(m.start - 1)))) && {
              val rest = t.substring(m.end).dropWhile(_ == ' ')
              rest != "g" && !notAfter.exists(rest.startsWith)
            } =>
          m.matched.filter(_.isDigit)
      }
      .flatMap(_.toIntOption)
      .filter(n => n > 0 && n <= 1000000)

  /** Lower case without Czech diacritics, so "Lesklé" and "lesklé" and "leskle" all match "lesk". */
  private[assistant] def fold(text: String): String =
    val from = "áčďéěíňóřšťúůýž"
    val to   = "acdeeinorstuuyz"
    text.trim.toLowerCase.map(c =>
      from.indexOf(c) match
        case -1 => c
        case i  => to(i)
    )

  // ── The transcript ───────────────────────────────────────────────────────────────────────────────────────────────

  /** The shopper's messages of the request still being filled in: those after the last proposal or "start over". */
  private def openRequest(transcript: List[AssistantMessage]): List[String] =
    transcript.reverse
      .takeWhile(m => m.proposal.isEmpty)
      .collect { case AssistantMessage(AssistantRole.Shopper, AssistantText.Literal(text), _, _) => text }
      .takeWhile(text => !Parsed.of(text).reset)
      .reverse

  private def lastProposal(transcript: List[AssistantMessage]): Option[AssistantProposal] =
    transcript.reverseIterator.flatMap(_.proposal).nextOption()

  // ── Catalog lookups (by attributes, not hard-coded ids) ──────────────────────────────────────────────────────────

  private def findCategory(catalog: ProductCatalog, product: DemoProduct): Option[ProductCategory] =
    catalog.categories.values.toList
      .filter(_.enabled)
      .sortBy(_.id.value)
      .find(c =>
        product.categoryNames
          .exists(n => fold(c.name(Language.En)).contains(n) || fold(c.name(Language.Cs)).contains(n))
      )

  private def allowedFinishes(
      catalog: ProductCatalog,
      cat: ProductCategory,
      template: Option[ComponentTemplate]
  ): List[Finish] =
    template.toList
      .flatMap(_.allowedFinishIds)
      .flatMap(catalog.finishes.get)
      .filter(_.enabled)
      .sortBy(_.id.value)

  /** The finish for a choice among the finishes the category's main component allows. Gloss and matte lamination
    * share a finish type, so they are told apart by the catalog's English name.
    */
  private def resolveFinish(catalog: ProductCatalog, cat: ProductCategory, choice: FinishChoice): Option[Finish] =
    val finishes                       = allowedFinishes(catalog, cat, cat.components.headOption)
    def named(f: Finish, word: String) = fold(f.name(Language.En)).contains(word)
    choice match
      case FinishChoice.GlossLamination =>
        finishes.find(f => f.finishType == FinishType.Lamination && named(f, "gloss"))
      case FinishChoice.MatteLamination => finishes.find(f => f.finishType == FinishType.Lamination && named(f, "matt"))
      case FinishChoice.SpotUv          => finishes.find(_.finishType == FinishType.UVCoating)
      case FinishChoice.SoftTouch       => finishes.find(_.finishType == FinishType.SoftTouchCoating)
      case FinishChoice.GoldFoil        =>
        finishes.find(f =>
          f.finishType == FinishType.FoilStamping && (f.paramSchema match
            case FinishParamSchema.FoilColorSchema(colors) => colors.contains(FoilColor.Gold)
            case _                                         => true)
        )
      case FinishChoice.NoFinish => None

  /** Surface and decorative finishes: the "look" a finish choice replaces (structural ones such as rounded corners or
    * kiss-cut stay).
    */
  private def isLook(f: Finish): Boolean =
    f.finishType.category == FinishCategory.Surface || f.finishType.category == FinishCategory.Decorative

  private def selectionFor(f: Finish, choice: FinishChoice, twoSided: Boolean): FinishSelection =
    // A lamination covers every printed side; a highlight (UV, foil) goes on the front.
    val coversAll = f.finishType == FinishType.Lamination || f.finishType == FinishType.SoftTouchCoating
    val side      = f.sidePolicy match
      case FinishSidePolicy.NotApplicable                => None
      case FinishSidePolicy.Fixed(s)                     => Some(s)
      case FinishSidePolicy.Selectable(allowed, default) =>
        if coversAll && twoSided && allowed.contains(FinishSide.Both) then Some(FinishSide.Both)
        else if allowed.contains(FinishSide.Front) then Some(FinishSide.Front)
        else Some(default)
    val params = choice match
      case FinishChoice.GoldFoil => Some(FinishParams.FoilStamping(FoilColor.Gold))
      case _                     => ConfiguratorController.defaultParamsFor(f.paramSchema)
    FinishSelection(f.id, side, params)

  private def matchesStyle(style: Look, m: Material): Boolean = style match
    case Look.Shiny => m.surfaceCoating == SurfaceCoating.CoatedGloss
    case Look.Matte => m.surfaceCoating == SurfaceCoating.CoatedMatte || m.surfaceCoating == SurfaceCoating.CoatedSilk
    case Look.Eco   =>
      m.properties.contains(MaterialProperty.Recyclable) &&
      (m.surfaceCoating == SurfaceCoating.NaturalTextured || m.surfaceCoating == SurfaceCoating.Uncoated)

  private def grammage(m: Material): Option[Int] = m.weight match
    case MaterialWeight.Grammage(w) => Some(w.gsm)
    case _                          => None

  /** The preset closest to what was asked: its stock matches the style, its sides match, it already has the finish. */
  private def closestPreset(catalog: ProductCatalog, presets: List[CategoryPreset], slots: Parsed): CategoryPreset =
    def score(p: CategoryPreset): Int =
      val main  = p.components.head
      val style = slots.style.exists(s => catalog.materials.get(main.materialId).exists(matchesStyle(s, _)))
      val sides = slots.sides.exists(s => main.inkConfiguration.exists(_.isDoubleSided) == (s == Sides.Both))
      (if style then 2 else 0) + (if sides then 1 else 0)
    presets.zipWithIndex.maxBy((p, i) => (score(p), -i))._1

  /** Self-adhesive stock and single-sided printing methods print on one side only: no need to ask. */
  private def singleSidedOnly(catalog: ProductCatalog, preset: CategoryPreset): Boolean =
    val main = preset.components.head
    catalog.materials.get(main.materialId).exists(_.properties.contains(MaterialProperty.SelfAdhesive)) ||
    main.printingMethodId.flatMap(catalog.printingMethods.get).exists(!_.supportsDoubleSided)

  private def presetSides(preset: CategoryPreset): Sides =
    if preset.components.head.inkConfiguration.exists(_.isDoubleSided) then Sides.Both else Sides.One

  /** The preset with the asked quantity, sides, a stock of the asked style and the chosen look: `look` replaces the
    * preset's surface and decorative finishes (`Some(None)`: none, "keep it simple"); `None` keeps the preset's.
    */
  private def buildFromPreset(
      catalog: ProductCatalog,
      cat: ProductCategory,
      preset: CategoryPreset,
      style: Option[Look],
      qty: Int,
      sides: Sides,
      look: Option[Option[(FinishChoice, Finish)]]
  ): AssistantDraft =
    val main     = preset.components.head
    val template = cat.templateFor(main.key)
    val material = style match
      case None                                                                         => main.materialId
      case Some(s) if catalog.materials.get(main.materialId).exists(matchesStyle(s, _)) => main.materialId
      case Some(s)                                                                      =>
        val target     = catalog.materials.get(main.materialId).flatMap(grammage).getOrElse(300)
        val candidates = template.toList
          .flatMap(_.allowedMaterialIds)
          .flatMap(catalog.materials.get)
          .filter(m => m.enabled && matchesStyle(s, m))
          .sortBy(m =>
            (
              s == Look.Eco && m.surfaceCoating != SurfaceCoating.NaturalTextured,
              grammage(m).fold(Int.MaxValue)(g => math.abs(g - target)),
              m.id.value
            )
          )
        candidates.headOption.fold(main.materialId)(_.id)
    val ink = main.inkConfiguration.map { ink =>
      sides match
        case Sides.Both => if ink.isDoubleSided then ink else InkConfiguration(ink.front, ink.front)
        case Sides.One  => InkConfiguration(ink.front, SideInk.blank)
    }
    val twoSided   = ink.exists(_.isDoubleSided)
    val structural = main.finishes.filterNot(s => catalog.finishes.get(s.finishId).exists(isLook))
    val finishes   = look match
      case None               => main.finishes
      case Some(None)         => structural
      case Some(Some((c, f))) => structural :+ selectionFor(f, c, twoSided)
    val selection = ComponentSelection(main.key, material, main.printingMethodId, ink, finishes)
    val others    = preset.components.tail.map(c =>
      ComponentSelection(c.key, c.materialId, c.printingMethodId, c.inkConfiguration, c.finishes)
    )
    AssistantDraft(
      ConfigureProductCmd(
        configurationId = AssistantConfigurationId,
        categoryId = cat.id,
        components = NonEmptyChunk(selection, others*),
        specs = preset.defaultSpecs.copy(quantity = Quantity.unsafe(qty))
      ),
      ManufacturingSpeed.Standard
    )

  private def finishOptions(style: Option[Look]): List[FinishChoice] = style match
    case Some(Look.Shiny) =>
      List(FinishChoice.GlossLamination, FinishChoice.SpotUv, FinishChoice.GoldFoil, FinishChoice.NoFinish)
    case Some(Look.Matte) => List(FinishChoice.MatteLamination, FinishChoice.SoftTouch, FinishChoice.NoFinish)
    case _                =>
      List(FinishChoice.GlossLamination, FinishChoice.MatteLamination, FinishChoice.GoldFoil, FinishChoice.NoFinish)

  /** Quantities offered as quick replies, around the preset's default. */
  private def quantityChoices(preset: CategoryPreset): List[Int] =
    if preset.defaultSpecs.quantity.value <= 250 then List(100, 250, 500, 1000) else List(250, 500, 1000, 2500)

  private def chipKey(choice: FinishChoice): String = choice match
    case FinishChoice.GlossLamination => "assistant-chip-gloss-lamination"
    case FinishChoice.MatteLamination => "assistant-chip-matte-lamination"
    case FinishChoice.SpotUv          => "assistant-chip-spot-uv"
    case FinishChoice.GoldFoil        => "assistant-chip-gold-foil"
    case FinishChoice.SoftTouch       => "assistant-chip-soft-touch"
    case FinishChoice.NoFinish        => "assistant-chip-no-finish"

  private def firstReason(err: StorefrontError): LocalizedString = err match
    case StorefrontError.CatalogFailure(CatalogError.ConfigurationValidationFailed(errs)) => reasonOf(errs.head)
    case StorefrontError.CatalogFailure(e)                                                => reasonOf(e)
    case other => LocalizedString(other.message)

  private def reasonOf(e: CatalogError): LocalizedString = e match
    case CatalogError.RuleViolation(_, reason) => reason
    case other                                 => LocalizedString(other.message)

  private def localized(key: String, args: (String, String)*): AssistantText =
    AssistantText.Localized(key, args.map((k, v) => k -> LocalizedString(v)).toMap)

  private def assistant(text: AssistantText, chips: List[QuickReply]): AssistantMessage =
    AssistantMessage(AssistantRole.Assistant, text, chips)
end ScriptedAssistant
