package mpbuilder.ui.storefront

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.catalog.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.components.{Icons, LoadingIndicators}
import mpbuilder.ui.shared.components.{PriceMatrixStatus, PriceMatrixView}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.configurator.{ConfiguratorController, QuoteStatus}
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** E-shop style Product Detail page.
  *
  * Desktop: product image gallery on the left, buy box on the right. The buy box leads with the platform's primary
  * paths — configure your own product, or design it in the Design Studio — and offers ready-made presets as a
  * secondary "quick start" (preset picker, live price, Add-to-Cart / Quick Order). Below: full description,
  * specifications, a preset comparison, a Design Studio promo and the "how it works" steps. Tablet and mobile stack
  * everything.
  *
  * @param selectedPreset preset picked in the buy box (falls back to the first available preset)
  * @param onDesignInStudio opens the Design Studio on the chosen preset (storefront hosts that embed the editor)
  * @param designStudioHref plain link to the standalone Design Studio page (fallback when not embedded)
  */
object ProductDetailView:

  def render(
      state: StorefrontState,
      categoryId: CategoryId,
      selectedPreset: Ref[Option[PresetId]],
      onDesignInStudio: Option[(ProductCategory, PresetId) => IO[Unit]] = None,
      designStudioHref: Option[String] = None
  ): UI =
    // Quotes and matrices are deliberately NOT part of the page signal: they arrive preset by preset, and each
    // price / matrix region subscribes to its own preset's slice (`Ctx.quoteOf` / `Ctx.matrixOf`), so a quote
    // landing re-renders only that preset's price instead of the whole page.
    val combined =
      state.catalogRef
        .combineLatest(state.currency)
        .combineLatest(state.i18n.language)
        .combineLatest(selectedPreset)
        .combineLatest(state.presetQuantities)
        .combineLatest(state.presetSpeeds)

    combined.render { case (((((catalog, cur), lang), selectedOpt), qtyMap), speedMap) =>
      catalog.categories.get(categoryId) match
        case None =>
          div(
            cls := "mp-card",
            alertBanner(BadgeTone.Rose, span(state.i18n.t("detail-not-found-title")), List(categoryId.value)),
            button(cls := "mp-btn mp-btn-secondary", onClick.run(state.openCatalog), state.i18n.t("detail-back"))
          )
        case Some(cat) if !cat.enabled =>
          div(
            cls := "mp-card",
            alertBanner(
              BadgeTone.Amber,
              span(state.i18n.t("detail-unavailable-title")),
              List(cat.name(lang))
            ),
            button(cls := "mp-btn mp-btn-secondary", onClick.run(state.openCatalog), state.i18n.t("detail-back"))
          )
        case Some(cat) =>
          val listingOpt       = catalog.showcases.get(categoryId)
          val availablePresets = cat.presets.filter(ConfiguratorController.isPresetAvailable(_, catalog))
          val activePreset     =
            selectedOpt.flatMap(id => availablePresets.find(_.id == id)).orElse(availablePresets.headOption)
          val ctx =
            Ctx(state, catalog, cat, listingOpt, qtyMap, speedMap, cur, lang, onDesignInStudio, designStudioHref)

          div(
            flexDirection.column,
            gap   := "28px",
            width := "100%",
            renderBreadcrumb(ctx),
            div(
              cls := "mp-pd-top",
              renderGallery(ctx),
              renderBuyBox(ctx, availablePresets, activePreset, selectedPreset)
            ),
            renderTrustStrip(ctx),
            div(
              cls := "mp-pd-details",
              div(
                cls := "mp-pd-details-main",
                renderDescription(ctx),
                if availablePresets.size > 1 then
                  renderPresetComparison(ctx, availablePresets, activePreset, selectedPreset)
                else UI.empty
              ),
              div(cls := "mp-pd-details-aside", renderSpecs(ctx, activePreset), renderHowItWorks(ctx))
            ),
            activePreset.map(renderPriceMatrixSection(ctx, _)).getOrElse(UI.empty),
            renderStudioPromo(ctx, activePreset)
          )
    }

  private final case class Ctx(
      state: StorefrontState,
      catalog: ProductCatalog,
      cat: ProductCategory,
      listing: Option[ShowcaseListing],
      quantities: Map[PresetId, Quantity],
      speeds: Map[PresetId, ManufacturingSpeed],
      currency: Currency,
      lang: Language,
      onDesignInStudio: Option[(ProductCategory, PresetId) => IO[Unit]],
      designStudioHref: Option[String]
  ):
    def t(key: String): Signal[String] = state.i18n.t(key)
    val isCs: Boolean                  = lang == Language.Cs
    def group: Option[CatalogGroup]    = listing.map(_.group)

    /** Quick-start quantity of a preset (the preset's default until the customer changes it). */
    def qtyOf(preset: CategoryPreset): Int = quantities.getOrElse(preset.id, preset.defaultSpecs.quantity).value

    /** Quick-start production speed of a preset (Standard until changed from the price matrix). */
    def speedOf(preset: CategoryPreset): ManufacturingSpeed = speeds.getOrElse(preset.id, ManufacturingSpeed.Standard)

    /** This preset's live quote; emits only when *its* status changes. */
    def quoteOf(preset: CategoryPreset): Signal[QuoteStatus] =
      state.presetQuotes.mapDistinct(_.getOrElse(preset.id, QuoteStatus.Loading))

    /** This preset's price matrix; emits only when *its* status changes. */
    def matrixOf(preset: CategoryPreset): Signal[PriceMatrixStatus] =
      state.presetMatrices.mapDistinct(_.getOrElse(preset.id, PriceMatrixStatus.Loading))
    def loadingPriceLabel: Signal[String] = t("detail-loading-price")

  // ── Breadcrumb ─────────────────────────────────────────────────────────────

  private def renderBreadcrumb(c: Ctx): UI =
    navTag(
      cls        := "mp-pd-breadcrumb",
      aria.label := "Breadcrumb",
      button(cls := "mp-pd-crumb", onClick.run(c.state.openCatalog), Icons(Icon.ArrowLeft, 14), c.t("nav-catalog")),
      c.group
        .map(g =>
          UI.fragment(
            span(color := inkMuted, flexDirection.row, alignItems := "center", Icons(Icon.ChevronRight, 13)),
            span(color := inkMuted, catalogGroupLabel(g, c.lang))
          )
        )
        .getOrElse(UI.empty),
      span(color := inkMuted, flexDirection.row, alignItems := "center", Icons(Icon.ChevronRight, 13)),
      span(color := ink, fontWeight                         := ("600"), c.cat.name(c.lang))
    )

  // ── Left: Gallery ──────────────────────────────────────────────────────────

  private def renderGallery(c: Ctx): UI =
    val title = c.cat.name(c.lang)
    val media = c.listing.flatMap(_.imageUrl) match
      case Some(url) =>
        div(cls := "mp-pd-media", img(src := url, alt := title, cls := "mp-product-img"))
      case None =>
        val (accent, soft) = c.group.map(groupAccent).getOrElse((brand, brandSoft))
        div(
          cls        := "mp-pd-media mp-pd-media-glyph",
          background := s"linear-gradient(to bottom right, ${soft} 0%, ${surface} 100%)",
          color      := accent,
          div(
            cls          := "mp-product-glyph",
            width        := "96px",
            height       := "96px",
            borderRadius := "28px",
            Icons(c.group.map(groupGlyph).getOrElse(Icon.Package), 44, 1.6)
          )
        )

    div(
      cls := "mp-pd-gallery",
      media,
      div(
        flexDirection.row,
        flexWrap := "wrap",
        gap      := "8px",
        c.group.map(g => badge(catalogGroupLabel(g, c.lang), BadgeTone.Brand)).getOrElse(UI.empty),
        span(cls := "mp-chip", Icons(Icon.Zap, 13), c.t("detail-feat-live-price")),
        span(cls := "mp-chip", Icons(Icon.CheckCircle, 13), c.t("detail-feat-preflight")),
        if c.onDesignInStudio.isDefined || c.designStudioHref.isDefined then
          span(cls := "mp-chip", Icons(Icon.Palette, 13), c.t("detail-feat-design-online"))
        else UI.empty
      )
    )

  // ── Right: Buy Box ─────────────────────────────────────────────────────────
  //
  // Custom configuration is the primary path: the buy box leads with "configure your own" and
  // "design it online"; ready-made presets are a secondary quick start for newcomers (and for
  // reorder-style products such as business cards) with their own add-to-cart / quick-order.

  private def renderBuyBox(
      c: Ctx,
      presets: List[CategoryPreset],
      active: Option[CategoryPreset],
      selectedRef: Ref[Option[PresetId]]
  ): UI =
    val shortDesc = c.listing.map(_.tagline(c.lang)).orElse(c.cat.description.map(_(c.lang)))

    div(
      cls := "mp-pd-buy",
      div(
        cls := "mp-stack-sm",
        h1(cls := "mp-pd-title", c.cat.name(c.lang)),
        shortDesc
          .map(d => p(fontSize := "16px", lineHeight := "1.55", color := inkSecondary, margin := "0px", d))
          .getOrElse(UI.empty),
        div(
          cls := "mp-row-wrap",
          UI.fragment(
            c.cat.components.toList.map(tpl => span(cls := "mp-chip", Icons(Icon.Layers, 13), tpl.label(c.lang)))*
          ),
          if presets.nonEmpty then
            span(
              cls := "mp-chip",
              Icons(Icon.Sparkles, 13),
              c.state.i18n.t(pluralKey("catalog-presets", presets.size, c.lang), Map("count" -> presets.size.toString))
            )
          else UI.empty
        ),
        renderFromPrice(c, presets)
      ),
      renderCreatePaths(c, active),
      if presets.nonEmpty then renderQuickStart(c, presets, active, selectedRef)
      else p(cls := "mp-small", margin := "0px", c.t("detail-no-presets"))
    )

  /** "From X" teaser — the cheapest ready preset quote, so the custom-first box still anchors a price. */
  private def renderFromPrice(c: Ctx, presets: List[CategoryPreset]): UI =
    val ids      = presets.map(_.id)
    val cheapest = c.state.presetQuotes.mapDistinct(quotes =>
      ids
        .flatMap(id => quotes.get(id).collect { case QuoteStatus.Ready(res) => res.pricing.effectiveQuote.grossTotal })
        .minByOption(_.value)
    )
    cheapest.render {
      case Some(price) =>
        div(
          cls := "mp-row-sm",
          span(
            cls        := "mp-num",
            fontSize   := "18px",
            fontWeight := ("800"),
            color      := ink,
            c.state.i18n.t("detail-from-price", Map("price" -> formatMoney(price, c.currency, c.lang)))
          ),
          span(cls := "mp-small", c.t("detail-from-price-note"))
        )
      case None => UI.empty
    }

  private def pathCard(icon: Icon, titleKey: String, descKey: String, c: Ctx): UI =
    UI.fragment(
      span(cls := "mp-pd-path-icon", Icons(icon, 20)),
      div(
        cls := "mp-pd-path-copy",
        span(cls := "mp-pd-path-title", c.t(titleKey)),
        span(cls := "mp-pd-path-desc", c.t(descKey))
      ),
      span(cls := "mp-pd-path-arrow", Icons(Icon.ArrowRight, 18))
    )

  private def renderCreatePaths(c: Ctx, active: Option[CategoryPreset]): UI =
    val configure =
      button(
        cls := "mp-pd-path mp-pd-path-primary",
        onClick.run(c.state.openBuilder(Some(c.cat.id), active.map(_.id))),
        pathCard(Icon.Sliders, "detail-configure-title", "detail-configure-desc", c)
      )

    val studio: UI =
      (c.onDesignInStudio, active) match
        case (Some(open), Some(preset)) =>
          button(
            cls := "mp-pd-path mp-pd-path-studio",
            onClick.run(open(c.cat, preset.id)),
            pathCard(Icon.Palette, "detail-studio-title", "detail-studio-desc", c)
          )
        case _ =>
          c.designStudioHref match
            case Some(href) =>
              a(
                cls := "mp-pd-path mp-pd-path-studio",
                L.href.bind(href),
                pathCard(Icon.Palette, "detail-studio-title", "detail-studio-desc", c)
              )
            case None => UI.empty

    val startHint: UI =
      active match
        case Some(preset) =>
          div(
            flexDirection.row,
            alignItems := "center",
            gap        := "6px",
            flexWrap   := "wrap",
            span(cls   := "mp-small", c.state.i18n.t("detail-configure-hint", Map("preset" -> preset.name(c.lang)))),
            button(cls := "mp-pd-link", onClick.run(c.state.openBuilder(Some(c.cat.id))), c.t("detail-start-blank"))
          )
        case None => UI.empty

    div(cls := "mp-pd-paths", span(cls := "mp-label", c.t("detail-make-own-title")), configure, studio, startHint)

  private def presetSummary(preset: CategoryPreset, lang: Language, quantity: Int): String =
    val dims = formatDimension(preset.defaultSpecs.dimensions.finishedBoundingBox)
    val qty  = s"$quantity ${if lang == Language.Cs then "ks" else "pcs"}"
    val bind = preset.defaultSpecs.binding.map(b =>
      s"${bindingMethodLabel(b.method, lang)}, ${b.totalPages} ${if lang == Language.Cs then "str." else "pp"}"
    )
    (List(dims, qty) ++ bind).mkString(" · ")

  private def renderQuickStart(
      c: Ctx,
      presets: List[CategoryPreset],
      active: Option[CategoryPreset],
      selectedRef: Ref[Option[PresetId]]
  ): UI =
    div(
      cls := "mp-pd-quick",
      div(
        cls := "mp-stack-xs",
        div(
          cls := "mp-row-sm",
          span(color := brand, flexDirection.row, alignItems := "center", Icons(Icon.Zap, 15)),
          span(fontSize := "15px", fontWeight := ("700"), color := ink, c.t("detail-quick-start-title"))
        ),
        p(cls := "mp-small", margin := "0px", c.t("detail-quick-start-desc"))
      ),
      div(
        cls  := "mp-pd-preset-list",
        role := "radiogroup",
        presets.map(preset => renderPresetOption(c, preset, active.exists(_.id == preset.id), selectedRef))
      ),
      active.map(renderPresetOrder(c, _)).getOrElse(UI.empty)
    )

  private def renderPresetOption(
      c: Ctx,
      preset: CategoryPreset,
      isActive: Boolean,
      selectedRef: Ref[Option[PresetId]]
  ): UI =
    val priceStyle = UI.fragment(fontSize := "14px", fontWeight := ("700"), color := ink, whiteSpace := "nowrap")
    val priceText  = c.quoteOf(preset).render {
      case QuoteStatus.Ready(res) =>
        span(cls := "mp-num", priceStyle, formatMoney(res.pricing.effectiveQuote.grossTotal, c.currency, c.lang))
      case QuoteStatus.Failed(_) => span(priceStyle, "—")
      case QuoteStatus.Loading   => LoadingIndicators.inlinePrice(c.loadingPriceLabel, width = 64, height = 14)
    }

    button(
      cls          := (if isActive then "mp-pd-preset mp-pd-preset-active" else "mp-pd-preset"),
      role         := "radio",
      aria.checked := isActive.toString,
      onClick.run(selectedRef.set(Some(preset.id))),
      span(cls := "mp-pd-radio", if isActive then span(cls := "mp-pd-radio-dot") else UI.empty),
      div(
        flexDirection.column,
        gap      := "2px",
        flexGrow := "1",
        minWidth := "0px",
        span(fontSize := "14px", fontWeight := ("700"), color := ink, preset.name(c.lang)),
        span(cls      := "mp-small", presetSummary(preset, c.lang, c.qtyOf(preset)))
      ),
      priceText
    )

  /** Quick quantity choices around the preset's default: a log-scale ladder, the 6 values nearest the default. */
  private def quantityChoices(default: Int): List[Int] =
    val ladder               = List(1, 2, 5, 10, 25, 50, 100, 250, 500, 1000, 2500, 5000, 10000)
    def dist(q: Int): Double = math.abs(math.log(q.toDouble) - math.log(default.toDouble))
    (default :: ladder).distinct.sortBy(dist).take(6).sorted

  private val MaxPresetQuantity = 1000000

  private def renderQuantityPicker(c: Ctx, preset: CategoryPreset): UI =
    val current                  = c.qtyOf(preset)
    def setQty(q: Int): IO[Unit] =
      if q == current then IO.unit else c.state.setPresetQuantity(c.cat.id, preset.id, Quantity.unsafe(q))
    // Commit on change (blur / Enter) only: re-pricing re-renders the box, which would fight the caret while typing.
    def applyRaw(raw: String): IO[Unit] =
      raw.trim.toIntOption match
        case Some(n) if n >= 1 && n <= MaxPresetQuantity => setQty(n)
        case _                                           => IO.unit
    val choices = quantityChoices(preset.defaultSpecs.quantity.value)

    div(
      cls := "mp-pd-qty",
      div(
        cls := "mp-row-between",
        label(cls := "mp-label", c.t("detail-quantity-label")),
        if current != preset.defaultSpecs.quantity.value then
          button(
            cls := "mp-pd-link",
            onClick.run(setQty(preset.defaultSpecs.quantity.value)),
            c.t("detail-quantity-reset")
          )
        else UI.empty
      ),
      div(
        cls := "mp-pd-qty-row",
        UI.fragment(
          choices.map { q =>
            button(
              cls     := (if q == current then "mp-pill-active" else "mp-pill"),
              padding := "6px 12px",
              onClick.run(setQty(q)),
              q.toString
            )
          }*
        ),
        input(
          cls        := "mp-input mp-pd-qty-input",
          aria.label := (if c.isCs then "Vlastní počet kusů" else "Custom quantity"),
          bindValue(current.toString),
          inputFilter(InputFilter.Digits),
          onChange.mapToValue.runWith(applyRaw)
        )
      )
    )

  /** Price + order-as-is actions for the selected preset (secondary to the custom paths above). */
  private def renderPresetOrder(c: Ctx, preset: CategoryPreset): UI =
    val quote = c.quoteOf(preset)

    div(
      cls := "mp-pd-price-box",
      renderQuantityPicker(c, preset),
      quote.render {
        case QuoteStatus.Loading =>
          LoadingIndicators.priceBlock(c.loadingPriceLabel)
        case QuoteStatus.Failed(err) =>
          span(fontSize := "13px", color := roseInk, err.message)
        case QuoteStatus.Ready(res) =>
          val q   = res.pricing.effectiveQuote
          val qty = c.qtyOf(preset)
          div(
            cls := "mp-stack-xs",
            div(
              flexDirection.row,
              alignItems := "flex-end",
              gap        := "10px",
              flexWrap   := "wrap",
              span(cls := "mp-pd-price mp-num", formatMoney(q.grossTotal, c.currency, c.lang)),
              res.pricing.walkInBaseQuote
                .map(w =>
                  span(
                    cls            := "mp-muted",
                    textDecoration := "line-through",
                    padding        := "0px 0px 4px 0px",
                    formatMoney(w.grossTotal, c.currency, c.lang)
                  )
                )
                .getOrElse(UI.empty),
              res.pricing.savingsPercent
                .filter(_ > BigDecimal(0))
                .map(pct =>
                  span(
                    padding := "0px 0px 4px 0px",
                    badge(s"-${pct.setScale(0, BigDecimal.RoundingMode.HALF_UP)}% B2B", BadgeTone.Emerald)
                  )
                )
                .getOrElse(UI.empty)
            ),
            span(
              cls := "mp-small",
              s"${if c.isCs then "Bez DPH" else "Excl. VAT"}: ${formatMoney(q.netTotal, c.currency, c.lang)}" +
                (if qty > 0 then
                   s" · ${formatMoney(q.grossTotal / qty, c.currency, c.lang)} / ${if c.isCs then "ks" else "pc"}"
                 else "")
            )
          )
      },
      div(
        cls       := "mp-row-sm",
        padding   := "10px 0px 0px 0px",
        borderTop := s"1px solid ${Palette.borderDefault}",
        span(color := emerald, flexDirection.row, alignItems := "center", Icons(Icon.Truck, 15)),
        span(cls   := "mp-small", c.t("detail-dispatch-note")),
        if c.speedOf(preset) != ManufacturingSpeed.Standard then
          reactiveBadge(
            c.state.i18n.t("matrix-speed-selected", Map("speed" -> speedLabel(c.speedOf(preset), c.lang))),
            if c.speedOf(preset) == ManufacturingSpeed.Economy then BadgeTone.Emerald else BadgeTone.Amber
          )
        else UI.empty
      ),
      div(
        flexDirection.row,
        gap      := "8px",
        flexWrap := "wrap",
        button(
          cls       := "mp-btn mp-btn-secondary",
          flexGrow  := "1",
          flexBasis := "150px",
          onClick.run(c.state.addPresetToCart(c.cat.id, preset.id)),
          Icons(Icon.Cart, 16),
          span(c.t("detail-add-cart"))
        ),
        quote.render {
          case QuoteStatus.Ready(_) =>
            button(
              cls       := "mp-btn mp-btn-ghost",
              flexGrow  := "1",
              flexBasis := "130px",
              onClick.run(c.state.startPresetQuickOrder(c.cat.id, preset.id)),
              Icons(Icon.Zap, 15),
              span(c.t("detail-quick-order"))
            ): UI
          case _ => UI.empty: UI
        }
      )
    )

  // ── Quantity & Speed Price Matrix ──────────────────────────────────────────

  private def renderPriceMatrixSection(c: Ctx, preset: CategoryPreset): UI =
    val speedOpts = c.quoteOf(preset).mapDistinct {
      case QuoteStatus.Ready(res) => res.speedOptions
      case _                      => Nil
    }
    c.matrixOf(preset).combineLatest(speedOpts).render { case (status, opts) =>
      PriceMatrixView.render(
        status = status,
        selectedQuantity = Quantity.unsafe(c.qtyOf(preset)),
        selectedSpeed = c.speedOf(preset),
        i18n = c.state.i18n,
        lang = c.lang,
        subtitle = c.state.i18n.t("matrix-preset-subtitle", Map("preset" -> preset.name(c.lang))),
        onSelect = (qty, speed) => c.state.setPresetQuantityAndSpeed(c.cat.id, preset.id, qty, speed),
        speedOptions = opts
      )
    }

  // ── Trust strip ────────────────────────────────────────────────────────────

  private def renderTrustStrip(c: Ctx): UI =
    def item(icon: Icon, titleKey: String, descKey: String): UI =
      div(
        cls := "mp-pd-trust-item",
        span(cls := "mp-pd-trust-icon", Icons(icon, 18)),
        div(
          flexDirection.column,
          gap      := "2px",
          minWidth := "0px",
          span(fontSize := "14px", fontWeight := ("700"), color := ink, c.t(titleKey)),
          span(cls      := "mp-small", c.t(descKey))
        )
      )
    div(
      cls := "mp-pd-trust",
      item(Icon.Zap, "detail-trust-price-title", "detail-trust-price-desc"),
      item(Icon.Shield, "detail-trust-proof-title", "detail-trust-proof-desc"),
      item(Icon.Truck, "detail-trust-ship-title", "detail-trust-ship-desc"),
      item(Icon.Percent, "detail-trust-b2b-title", "detail-trust-b2b-desc")
    )

  // ── Below: Description ─────────────────────────────────────────────────────

  private def renderDescription(c: Ctx): UI =
    val long    = c.listing.map(_.detailedDescription(c.lang)).filter(_.nonEmpty)
    val catDesc = c.cat.description.map(_(c.lang)).filter(d => !long.contains(d))
    div(
      cls := "mp-card",
      h2(cls := "mp-section-title", margin := "0px", c.t("detail-about-title")),
      long
        .map(d => p(fontSize := "15px", lineHeight := "1.7", color := inkSecondary, margin := "0px", d))
        .getOrElse(UI.empty),
      catDesc
        .map(d => p(fontSize := "15px", lineHeight := "1.7", color := inkSecondary, margin := "0px", d))
        .getOrElse(UI.empty),
      ul(
        cls := "mp-pd-bullets",
        li(Icons(Icon.Check, 15), span(c.t("detail-bullet-materials"))),
        li(Icons(Icon.Check, 15), span(c.t("detail-bullet-artwork"))),
        li(Icons(Icon.Check, 15), span(c.t("detail-bullet-imposition")))
      )
    )

  // ── Below: Preset comparison ───────────────────────────────────────────────

  private def renderPresetComparison(
      c: Ctx,
      presets: List[CategoryPreset],
      active: Option[CategoryPreset],
      selectedRef: Ref[Option[PresetId]]
  ): UI =
    div(
      cls := "mp-stack-md",
      div(
        cls := "mp-stack-xs",
        h2(cls := "mp-section-title", margin := "0px", c.t("detail-presets-title")),
        p(cls  := "mp-muted", margin         := "0px", c.t("detail-presets-subtitle"))
      ),
      div(
        cls := "mp-pd-compare",
        presets.map { preset =>
          val isActive = active.exists(_.id == preset.id)
          div(
            cls := (if isActive then "mp-pd-compare-card mp-pd-compare-card-active" else "mp-pd-compare-card"),
            div(
              cls := "mp-stack-xs",
              div(
                cls := "mp-row-between",
                h3(margin := "0px", fontSize := "16px", fontWeight := ("700"), color := ink, preset.name(c.lang)),
                if isActive then
                  span(color := brand, flexDirection.row, alignItems := "center", Icons(Icon.CheckCircle, 18))
                else UI.empty
              ),
              preset.description.map(d => p(cls := "mp-small", margin := "0px", d(c.lang))).getOrElse(UI.empty)
            ),
            presetFacts(c, preset),
            div(
              cls       := "mp-row-between",
              padding   := "10px 0px 0px 0px",
              borderTop := s"1px solid ${Palette.borderDefault}",
              c.quoteOf(preset).render {
                case QuoteStatus.Ready(res) =>
                  span(
                    cls        := "mp-num",
                    fontSize   := "18px",
                    fontWeight := ("800"),
                    color      := ink,
                    formatMoney(res.pricing.effectiveQuote.grossTotal, c.currency, c.lang)
                  )
                case QuoteStatus.Failed(_) => span(cls := "mp-muted", "—")
                case QuoteStatus.Loading => LoadingIndicators.inlinePrice(c.loadingPriceLabel, width = 88, height = 20)
              },
              button(
                cls := (if isActive then "mp-btn mp-btn-secondary mp-btn-sm" else "mp-btn mp-btn-ghost mp-btn-sm"),
                disabled.bind(isActive),
                onClick.run(selectedRef.set(Some(preset.id))),
                c.t(if isActive then "detail-selected" else "detail-select")
              )
            )
          )
        }
      )
    )

  private def presetFacts(c: Ctx, preset: CategoryPreset): UI =
    def fact(icon: Icon, text: String): UI =
      li(span(color := inkMuted, flexDirection.row, alignItems := "center", Icons(icon, 14)), span(text))
    val comps = preset.components.toList.flatMap { cp =>
      val mat      = c.catalog.materials.get(cp.materialId).map(_.name(c.lang))
      val pm       = cp.printingMethodId.flatMap(c.catalog.printingMethods.get).map(_.name(c.lang))
      val ink      = cp.inkConfiguration.map(_.notation)
      val fin      = cp.finishes.flatMap(f => c.catalog.finishes.get(f.finishId)).map(_.name(c.lang))
      val printing = (pm.toList ++ ink.map(i => if pm.isDefined then s"($i)" else i).toList).mkString(" ")
      List(
        mat.map(m => fact(Icon.Layers, m)),
        Option.when(printing.nonEmpty)(fact(Icon.Printer, printing)),
        Option.when(fin.nonEmpty)(fact(Icon.Sparkles, fin.mkString(", ")))
      ).flatten
    }
    ul(cls := "mp-pd-facts", UI.fragment((fact(Icon.Ruler, presetSummary(preset, c.lang, c.qtyOf(preset))) :: comps)*))

  // ── Below: Specifications ──────────────────────────────────────────────────

  private def renderSpecs(c: Ctx, active: Option[CategoryPreset]): UI =
    def row(label: UI, value: String): UI =
      div(
        cls := "mp-pd-spec-row",
        span(cls      := "mp-label", label),
        span(fontSize := "13px", color := ink, textAlign := "right", value)
      )

    val compRows = c.cat.components.toList.map { tpl =>
      val mats  = tpl.allowedMaterialIds.count(id => c.catalog.materials.get(id).exists(_.enabled))
      val fins  = tpl.allowedFinishIds.count(id => c.catalog.finishes.get(id).exists(_.enabled))
      val value =
        if c.isCs then s"$mats materiálů · $fins úprav"
        else s"$mats materials · $fins finishes"
      row(span(tpl.label(c.lang)), value)
    }
    val methods = c.cat.allowedPrintingMethodIds.toList
      .flatMap(c.catalog.printingMethods.get)
      .filter(_.enabled)
      .map(_.name(c.lang))
      .sorted

    div(
      cls := "mp-card",
      h2(cls := "mp-section-title", margin := "0px", c.t("detail-specs-title")),
      div(
        flexDirection.column,
        UI.fragment(
          (compRows ++
            Option.when(methods.nonEmpty)(row(span(c.t("detail-spec-printing")), methods.mkString(", "))).toList ++
            active
              .map(p =>
                row(span(c.t("detail-starting-specs")), presetSummary(p, c.lang, p.defaultSpecs.quantity.value))
              )
              .toList ++
            active
              .flatMap(_.defaultSpecs.bleed)
              .map(b => row(span(c.t("detail-spec-bleed")), s"${b.value} mm"))
              .toList)*
        )
      )
    )

  private def renderHowItWorks(c: Ctx): UI =
    def step(n: Int, key: String): UI =
      li(
        span(cls      := "mp-pd-step-num", n.toString),
        span(fontSize := "13px", color := inkSecondary, lineHeight := "1.45", c.t(key))
      )
    div(
      cls := "mp-card",
      h2(cls := "mp-section-title", margin := "0px", c.t("detail-how-title")),
      ol(
        cls := "mp-pd-steps",
        step(1, "detail-how-1"),
        step(2, "detail-how-2"),
        step(3, "detail-how-3"),
        step(4, "detail-how-4")
      )
    )

  // ── Below: Design Studio promo ─────────────────────────────────────────────

  private def renderStudioPromo(c: Ctx, active: Option[CategoryPreset]): UI =
    val cta: UI =
      (c.onDesignInStudio, active) match
        case (Some(open), Some(preset)) =>
          button(
            cls := "mp-btn mp-studio-cta",
            onClick.run(open(c.cat, preset.id)),
            Icons(Icon.Palette, 17),
            span(c.t("detail-design-studio-cta")),
            Icons(Icon.ArrowRight, 16)
          )
        case _ =>
          c.designStudioHref match
            case Some(href) =>
              a(
                cls := "mp-btn mp-studio-cta",
                L.href.bind(href),
                Icons(Icon.Palette, 17),
                span(c.t("studio-open")),
                Icons(Icon.ArrowRight, 16)
              )
            case None => UI.empty
    if c.onDesignInStudio.isEmpty && c.designStudioHref.isEmpty then UI.empty
    else StudioPromo.render(c.state, cta)

/** Design Studio promotional band shared by the catalog and the product detail page. */
object StudioPromo:

  def render(state: StorefrontState, cta: UI): UI =
    def feat(icon: Icon, key: String): UI =
      li(span(cls := "mp-studio-feat-icon", Icons(icon, 15)), span(state.i18n.t(key)))

    sectionTag(
      cls := "mp-studio-promo",
      div(
        cls := "mp-studio-copy",
        span(cls := "mp-studio-eyebrow", Icons(Icon.Sparkles, 13), state.i18n.t("studio-eyebrow")),
        h2(cls   := "mp-studio-title", state.i18n.t("studio-title")),
        p(
          margin     := "0px",
          fontSize   := "15px",
          lineHeight := "1.6",
          color      := "rgba(255, 255, 255, 0.86)",
          state.i18n.t("studio-subtitle")
        ),
        ul(
          cls := "mp-studio-feats",
          feat(Icon.Grid, "studio-feat-templates"),
          feat(Icon.Image, "studio-feat-photos"),
          feat(Icon.Ruler, "studio-feat-bleed"),
          feat(Icon.CheckCircle, "studio-feat-preflight")
        ),
        div(flexDirection.row, flexWrap := "wrap", gap := "10px", margin := "4px 0px 0px 0px", cta)
      ),
      div(
        cls         := "mp-studio-visual",
        aria.hidden := true,
        div(
          cls := "mp-studio-window",
          div(cls := "mp-studio-window-bar", span(), span(), span()),
          div(
            cls := "mp-studio-window-body",
            div(
              cls := "mp-studio-tools",
              span(Icons(Icon.Pencil, 14)),
              span(Icons(Icon.Image, 14)),
              span(Icons(Icon.Layers, 14)),
              span(Icons(Icon.Palette, 14))
            ),
            div(
              cls := "mp-studio-canvas",
              div(
                cls := "mp-studio-card",
                div(cls := "mp-studio-card-photo"),
                div(cls := "mp-studio-card-lines", span(), span(), span())
              )
            )
          )
        )
      )
    )
end StudioPromo
