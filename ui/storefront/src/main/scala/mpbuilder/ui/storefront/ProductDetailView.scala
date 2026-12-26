package mpbuilder.ui.storefront

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.dsl.{combineLatest, mapDistinct}
import mpbuilder.ui.kit.reactive.*

import mpbuilder.catalog.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.components.{Icons, InputFilter, LoadingIndicators}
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
      selectedPreset: VarRef[Option[PresetId]],
      onDesignInStudio: Option[(ProductCategory, PresetId) => UIO[Unit]] = None,
      designStudioHref: Option[String] = None
  ): Node =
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

    div(
      display.contents,
      child <-- combined.map({ case (((((catalog, cur), lang), selectedOpt), qtyMap), speedMap) =>
        catalog.categories.get(categoryId) match
          case None =>
            div(
              cls := "mp-card",
              alertBanner(
                BadgeTone.Rose,
                span(child.text <-- state.i18n.t("detail-not-found-title")),
                List(categoryId.value)
              ),
              button(
                cls := "mp-btn mp-btn-secondary",
                onClick.run(state.openCatalog),
                child.text <-- state.i18n.t("detail-back")
              )
            )
          case Some(cat) if !cat.enabled =>
            div(
              cls := "mp-card",
              alertBanner(
                BadgeTone.Amber,
                span(child.text <-- state.i18n.t("detail-unavailable-title")),
                List(cat.name(lang))
              ),
              button(
                cls := "mp-btn mp-btn-secondary",
                onClick.run(state.openCatalog),
                child.text <-- state.i18n.t("detail-back")
              )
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
                  else emptyNode
                ),
                div(cls := "mp-pd-details-aside", renderSpecs(ctx, activePreset), renderHowItWorks(ctx))
              ),
              activePreset.map(renderPriceMatrixSection(ctx, _)).getOrElse(emptyNode),
              renderStudioPromo(ctx, activePreset)
            )
      })
    )

  private final case class Ctx(
      state: StorefrontState,
      catalog: ProductCatalog,
      cat: ProductCategory,
      listing: Option[ShowcaseListing],
      quantities: Map[PresetId, Quantity],
      speeds: Map[PresetId, ManufacturingSpeed],
      currency: Currency,
      lang: Language,
      onDesignInStudio: Option[(ProductCategory, PresetId) => UIO[Unit]],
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

  private def renderBreadcrumb(c: Ctx): Node =
    navTag(
      cls        := "mp-pd-breadcrumb",
      aria.label := "Breadcrumb",
      button(
        cls := "mp-pd-crumb",
        onClick.run(c.state.openCatalog),
        Icons(Icon.ArrowLeft, 14),
        child.text <-- c.t("nav-catalog")
      ),
      c.group
        .map(g =>
          div(
            display.contents,
            span(color := inkMuted, flexDirection.row, alignItems := "center", Icons(Icon.ChevronRight, 13)),
            span(color := inkMuted, catalogGroupLabel(g, c.lang))
          )
        )
        .getOrElse(emptyNode),
      span(color := inkMuted, flexDirection.row, alignItems := "center", Icons(Icon.ChevronRight, 13)),
      span(color := ink, fontWeight                         := "600", c.cat.name(c.lang))
    )

  // ── Left: Gallery ──────────────────────────────────────────────────────────

  private def renderGallery(c: Ctx): Node =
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
        c.group.map(g => badge(catalogGroupLabel(g, c.lang), BadgeTone.Brand)).getOrElse(emptyNode),
        span(cls := "mp-chip", Icons(Icon.Zap, 13), child.text <-- c.t("detail-feat-live-price")),
        span(cls := "mp-chip", Icons(Icon.CheckCircle, 13), child.text <-- c.t("detail-feat-preflight")),
        if c.onDesignInStudio.isDefined || c.designStudioHref.isDefined then
          span(cls := "mp-chip", Icons(Icon.Palette, 13), child.text <-- c.t("detail-feat-design-online"))
        else emptyNode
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
      selectedRef: VarRef[Option[PresetId]]
  ): Node =
    val shortDesc = c.listing.map(_.tagline(c.lang)).orElse(c.cat.description.map(_(c.lang)))

    div(
      cls := "mp-pd-buy",
      div(
        stackSm,
        h1(cls := "mp-pd-title", c.cat.name(c.lang)),
        shortDesc
          .map(d => p(fontSize := "16px", lineHeight := "1.55", color := inkSecondary, margin := "0", d))
          .getOrElse(emptyNode),
        div(
          rowWrap,
          c.cat.components.toList.map(tpl => span(cls := "mp-chip", Icons(Icon.Layers, 13), tpl.label(c.lang))),
          if presets.nonEmpty then
            span(
              cls := "mp-chip",
              Icons(Icon.Sparkles, 13),
              child.text <-- c.state.i18n
                .t(pluralKey("catalog-presets", presets.size, c.lang), Map("count" -> presets.size.toString))
            )
          else emptyNode
        ),
        renderFromPrice(c, presets)
      ),
      renderCreatePaths(c, active),
      if presets.nonEmpty then renderQuickStart(c, presets, active, selectedRef)
      else p(smallText, margin := "0", child.text <-- c.t("detail-no-presets"))
    )

  /** "From X" teaser — the cheapest ready preset quote, so the custom-first box still anchors a price. */
  private def renderFromPrice(c: Ctx, presets: List[CategoryPreset]): Node =
    val ids      = presets.map(_.id)
    val cheapest = c.state.presetQuotes.mapDistinct(quotes =>
      ids
        .flatMap(id => quotes.get(id).collect { case QuoteStatus.Ready(res) => res.pricing.effectiveQuote.grossTotal })
        .minByOption(_.value)
    )
    div(
      display.contents,
      child <-- cheapest.map({
        case Some(price) =>
          div(
            rowSm,
            span(
              cls        := "mp-num",
              fontSize   := "18px",
              fontWeight := "800",
              color      := ink,
              child.text <-- c.state.i18n.t("detail-from-price", Map("price" -> formatMoney(price, c.currency, c.lang)))
            ),
            span(smallText, child.text <-- c.t("detail-from-price-note"))
          )
        case None => emptyNode
      })
    )

  private def pathCard(icon: Icon, titleKey: String, descKey: String, c: Ctx): Node =
    div(
      display.contents,
      span(cls := "mp-pd-path-icon", Icons(icon, 20)),
      div(
        cls := "mp-pd-path-copy",
        span(cls := "mp-pd-path-title", child.text <-- c.t(titleKey)),
        span(cls := "mp-pd-path-desc", child.text <-- c.t(descKey))
      ),
      span(cls := "mp-pd-path-arrow", Icons(Icon.ArrowRight, 18))
    )

  private def renderCreatePaths(c: Ctx, active: Option[CategoryPreset]): Node =
    val configure =
      button(
        cls := "mp-pd-path mp-pd-path-primary",
        onClick.run(c.state.openBuilder(Some(c.cat.id), active.map(_.id))),
        pathCard(Icon.Sliders, "detail-configure-title", "detail-configure-desc", c)
      )

    val studio: Node =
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
                cls    := "mp-pd-path mp-pd-path-studio",
                L.href := href,
                pathCard(Icon.Palette, "detail-studio-title", "detail-studio-desc", c)
              )
            case None => emptyNode

    val startHint: Node =
      active match
        case Some(preset) =>
          div(
            flexDirection.row,
            alignItems := "center",
            gap        := "6px",
            flexWrap   := "wrap",
            span(
              smallText,
              child.text <-- c.state.i18n.t("detail-configure-hint", Map("preset" -> preset.name(c.lang)))
            ),
            button(
              cls := "mp-pd-link",
              onClick.run(c.state.openBuilder(Some(c.cat.id))),
              child.text <-- c.t("detail-start-blank")
            )
          )
        case None => emptyNode

    div(
      cls := "mp-pd-paths",
      span(labelStyle, child.text <-- c.t("detail-make-own-title")),
      configure,
      studio,
      startHint
    )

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
      selectedRef: VarRef[Option[PresetId]]
  ): Node =
    div(
      cls := "mp-pd-quick",
      div(
        stackXs,
        div(
          rowSm,
          span(color := brand, flexDirection.row, alignItems := "center", Icons(Icon.Zap, 15)),
          span(fontSize := "15px", fontWeight := "700", color := ink, child.text <-- c.t("detail-quick-start-title"))
        ),
        p(smallText, margin := "0", child.text <-- c.t("detail-quick-start-desc"))
      ),
      div(
        cls  := "mp-pd-preset-list",
        role := "radiogroup",
        presets.map(preset => renderPresetOption(c, preset, active.exists(_.id == preset.id), selectedRef))
      ),
      active.map(renderPresetOrder(c, _)).getOrElse(emptyNode)
    )

  private def renderPresetOption(
      c: Ctx,
      preset: CategoryPreset,
      isActive: Boolean,
      selectedRef: VarRef[Option[PresetId]]
  ): Node =
    val priceStyle = Seq(fontSize := "14px", fontWeight := "700", color := ink, whiteSpace := "nowrap")
    val priceText  = div(
      display.contents,
      child <-- c
        .quoteOf(preset)
        .map({
          case QuoteStatus.Ready(res) =>
            span(cls := "mp-num", priceStyle, formatMoney(res.pricing.effectiveQuote.grossTotal, c.currency, c.lang))
          case QuoteStatus.Failed(_) => span(priceStyle, "—")
          case QuoteStatus.Loading   => LoadingIndicators.inlinePrice(c.loadingPriceLabel, widthPx = 64, heightPx = 14)
        })
    )

    button(
      cls          := (if isActive then "mp-pd-preset mp-pd-preset-active" else "mp-pd-preset"),
      role         := "radio",
      aria.checked := isActive.toString,
      onClick.run(selectedRef.set(Some(preset.id))),
      span(cls := "mp-pd-radio", if isActive then span(cls := "mp-pd-radio-dot") else emptyNode),
      div(
        flexDirection.column,
        gap      := "2px",
        flexGrow := 1.0,
        minWidth := "0",
        span(fontSize := "14px", fontWeight := "700", color := ink, preset.name(c.lang)),
        span(smallText, presetSummary(preset, c.lang, c.qtyOf(preset)))
      ),
      priceText
    )

  /** Quick quantity choices around the preset's default: a log-scale ladder, the 6 values nearest the default. */
  private def quantityChoices(default: Int): List[Int] =
    val ladder               = List(1, 2, 5, 10, 25, 50, 100, 250, 500, 1000, 2500, 5000, 10000)
    def dist(q: Int): Double = math.abs(math.log(q.toDouble) - math.log(default.toDouble))
    (default :: ladder).distinct.sortBy(dist).take(6).sorted

  private val MaxPresetQuantity = 1000000

  private def renderQuantityPicker(c: Ctx, preset: CategoryPreset): Node =
    val current                   = c.qtyOf(preset)
    def setQty(q: Int): UIO[Unit] =
      if q == current then ZIO.unit else c.state.setPresetQuantity(c.cat.id, preset.id, Quantity.unsafe(q))
    // Commit on change (blur / Enter) only: re-pricing re-renders the box, which would fight the caret while typing.
    def applyRaw(raw: String): UIO[Unit] =
      raw.trim.toIntOption match
        case Some(n) if n >= 1 && n <= MaxPresetQuantity => setQty(n)
        case _                                           => ZIO.unit
    val choices = quantityChoices(preset.defaultSpecs.quantity.value)

    div(
      cls := "mp-pd-qty",
      div(
        rowBetween,
        label(labelStyle, child.text <-- c.t("detail-quantity-label")),
        if current != preset.defaultSpecs.quantity.value then
          button(
            cls := "mp-pd-link",
            onClick.run(setQty(preset.defaultSpecs.quantity.value)),
            child.text <-- c.t("detail-quantity-reset")
          )
        else emptyNode
      ),
      div(
        cls := "mp-pd-qty-row",
        choices.map { q =>
          button(
            cls     := (if q == current then "mp-pill-active" else "mp-pill"),
            padding := "6px 12px",
            onClick.run(setQty(q)),
            q.toString
          )
        },
        input(
          cls        := "mp-input mp-pd-qty-input",
          aria.label := (if c.isCs then "Vlastní počet kusů" else "Custom quantity"),
          value      := current.toString,
          InputFilter.Digits.modifier,
          onChange.mapToValue.runWith(applyRaw)
        )
      )
    )

  /** Price + order-as-is actions for the selected preset (secondary to the custom paths above). */
  private def renderPresetOrder(c: Ctx, preset: CategoryPreset): Node =
    val quote = c.quoteOf(preset)

    div(
      cls := "mp-pd-price-box",
      renderQuantityPicker(c, preset),
      child <-- quote.map({
        case QuoteStatus.Loading =>
          LoadingIndicators.priceBlock(c.loadingPriceLabel)
        case QuoteStatus.Failed(err) =>
          span(fontSize := "13px", color := roseInk, err.message)
        case QuoteStatus.Ready(res) =>
          val q   = res.pricing.effectiveQuote
          val qty = c.qtyOf(preset)
          div(
            stackXs,
            div(
              flexDirection.row,
              alignItems := "flex-end",
              gap        := "10px",
              flexWrap   := "wrap",
              span(cls := "mp-pd-price mp-num", formatMoney(q.grossTotal, c.currency, c.lang)),
              res.pricing.walkInBaseQuote
                .map(w =>
                  span(
                    mutedText,
                    textDecoration := "line-through",
                    padding        := "0 0 4px 0",
                    formatMoney(w.grossTotal, c.currency, c.lang)
                  )
                )
                .getOrElse(emptyNode),
              res.pricing.savingsPercent
                .filter(_ > BigDecimal(0))
                .map(pct =>
                  span(
                    padding := "0 0 4px 0",
                    badge(s"-${pct.setScale(0, BigDecimal.RoundingMode.HALF_UP)}% B2B", BadgeTone.Emerald)
                  )
                )
                .getOrElse(emptyNode)
            ),
            span(
              smallText,
              s"${if c.isCs then "Bez DPH" else "Excl. VAT"}: ${formatMoney(q.netTotal, c.currency, c.lang)}" +
                (if qty > 0 then
                   s" · ${formatMoney(q.grossTotal / qty, c.currency, c.lang)} / ${if c.isCs then "ks" else "pc"}"
                 else "")
            )
          )
      }),
      div(
        rowSm,
        padding   := "10px 0 0 0",
        borderTop := s"1px solid ${Palette.edge}",
        span(color := emerald, flexDirection.row, alignItems := "center", Icons(Icon.Truck, 15)),
        span(smallText, child.text <-- c.t("detail-dispatch-note")),
        if c.speedOf(preset) != ManufacturingSpeed.Standard then
          reactiveBadge(
            c.state.i18n.t("matrix-speed-selected", Map("speed" -> speedLabel(c.speedOf(preset), c.lang))),
            if c.speedOf(preset) == ManufacturingSpeed.Economy then BadgeTone.Emerald else BadgeTone.Amber
          )
        else emptyNode
      ),
      div(
        flexDirection.row,
        gap      := "8px",
        flexWrap := "wrap",
        button(
          cls       := "mp-btn mp-btn-secondary",
          flexGrow  := 1.0,
          flexBasis := "150px",
          onClick.run(c.state.addPresetToCart(c.cat.id, preset.id)),
          Icons(Icon.Cart, 16),
          span(child.text <-- c.t("detail-add-cart"))
        ),
        child <-- quote.map({
          case QuoteStatus.Ready(_) =>
            button(
              cls       := "mp-btn mp-btn-ghost",
              flexGrow  := 1.0,
              flexBasis := "130px",
              onClick.run(c.state.startPresetQuickOrder(c.cat.id, preset.id)),
              Icons(Icon.Zap, 15),
              span(child.text <-- c.t("detail-quick-order"))
            ): Node
          case _ => emptyNode: Node
        })
      )
    )

  // ── Quantity & Speed Price Matrix ──────────────────────────────────────────

  private def renderPriceMatrixSection(c: Ctx, preset: CategoryPreset): Node =
    val speedOpts = c.quoteOf(preset).mapDistinct {
      case QuoteStatus.Ready(res) => res.speedOptions
      case _                      => Nil
    }
    div(
      display.contents,
      child <-- c
        .matrixOf(preset)
        .combineLatest(speedOpts)
        .map({ case (status, opts) =>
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
        })
    )

  // ── Trust strip ────────────────────────────────────────────────────────────

  private def renderTrustStrip(c: Ctx): Node =
    def item(icon: Icon, titleKey: String, descKey: String): Node =
      div(
        cls := "mp-pd-trust-item",
        span(cls := "mp-pd-trust-icon", Icons(icon, 18)),
        div(
          flexDirection.column,
          gap      := "2px",
          minWidth := "0",
          span(fontSize := "14px", fontWeight := "700", color := ink, child.text <-- c.t(titleKey)),
          span(smallText, child.text <-- c.t(descKey))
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

  private def renderDescription(c: Ctx): Node =
    val long    = c.listing.map(_.detailedDescription(c.lang)).filter(_.nonEmpty)
    val catDesc = c.cat.description.map(_(c.lang)).filter(d => !long.contains(d))
    div(
      cls := "mp-card",
      h2(sectionTitle, margin := "0", child.text <-- c.t("detail-about-title")),
      long
        .map(d => p(fontSize := "15px", lineHeight := "1.7", color := inkSecondary, margin := "0", d))
        .getOrElse(emptyNode),
      catDesc
        .map(d => p(fontSize := "15px", lineHeight := "1.7", color := inkSecondary, margin := "0", d))
        .getOrElse(emptyNode),
      ul(
        cls := "mp-pd-bullets",
        li(Icons(Icon.Check, 15), span(child.text <-- c.t("detail-bullet-materials"))),
        li(Icons(Icon.Check, 15), span(child.text <-- c.t("detail-bullet-artwork"))),
        li(Icons(Icon.Check, 15), span(child.text <-- c.t("detail-bullet-imposition")))
      )
    )

  // ── Below: Preset comparison ───────────────────────────────────────────────

  private def renderPresetComparison(
      c: Ctx,
      presets: List[CategoryPreset],
      active: Option[CategoryPreset],
      selectedRef: VarRef[Option[PresetId]]
  ): Node =
    div(
      stackMd,
      div(
        stackXs,
        h2(sectionTitle, margin := "0", child.text <-- c.t("detail-presets-title")),
        p(mutedText, margin     := "0", child.text <-- c.t("detail-presets-subtitle"))
      ),
      div(
        cls := "mp-pd-compare",
        presets.map { preset =>
          val isActive = active.exists(_.id == preset.id)
          div(
            cls := (if isActive then "mp-pd-compare-card mp-pd-compare-card-active" else "mp-pd-compare-card"),
            div(
              stackXs,
              div(
                rowBetween,
                h3(margin := "0", fontSize := "16px", fontWeight := "700", color := ink, preset.name(c.lang)),
                if isActive then
                  span(color := brand, flexDirection.row, alignItems := "center", Icons(Icon.CheckCircle, 18))
                else emptyNode
              ),
              preset.description.map(d => p(smallText, margin := "0", d(c.lang))).getOrElse(emptyNode)
            ),
            presetFacts(c, preset),
            div(
              rowBetween,
              padding   := "10px 0 0 0",
              borderTop := s"1px solid ${Palette.edge}",
              child <-- c
                .quoteOf(preset)
                .map({
                  case QuoteStatus.Ready(res) =>
                    span(
                      cls        := "mp-num",
                      fontSize   := "18px",
                      fontWeight := "800",
                      color      := ink,
                      formatMoney(res.pricing.effectiveQuote.grossTotal, c.currency, c.lang)
                    )
                  case QuoteStatus.Failed(_) => span(mutedText, "—")
                  case QuoteStatus.Loading   =>
                    LoadingIndicators.inlinePrice(c.loadingPriceLabel, widthPx = 88, heightPx = 20)
                }),
              button(
                cls      := (if isActive then "mp-btn mp-btn-secondary mp-btn-sm" else "mp-btn mp-btn-ghost mp-btn-sm"),
                disabled := isActive,
                onClick.run(selectedRef.set(Some(preset.id))),
                child.text <-- c.t(if isActive then "detail-selected" else "detail-select")
              )
            )
          )
        }
      )
    )

  private def presetFacts(c: Ctx, preset: CategoryPreset): Node =
    def fact(icon: Icon, text: String): Node =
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
    ul(cls := "mp-pd-facts", fact(Icon.Ruler, presetSummary(preset, c.lang, c.qtyOf(preset))) :: comps)

  // ── Below: Specifications ──────────────────────────────────────────────────

  private def renderSpecs(c: Ctx, active: Option[CategoryPreset]): Node =
    def row(label: Node, value: String): Node =
      div(
        cls := "mp-pd-spec-row",
        span(labelStyle, label),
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
      h2(sectionTitle, margin := "0", child.text <-- c.t("detail-specs-title")),
      div(
        flexDirection.column,
        compRows ++
          Option
            .when(methods.nonEmpty)(row(span(child.text <-- c.t("detail-spec-printing")), methods.mkString(", ")))
            .toList ++
          active
            .map(p =>
              row(
                span(child.text <-- c.t("detail-starting-specs")),
                presetSummary(p, c.lang, p.defaultSpecs.quantity.value)
              )
            )
            .toList ++
          active
            .flatMap(_.defaultSpecs.bleed)
            .map(b => row(span(child.text <-- c.t("detail-spec-bleed")), s"${b.value} mm"))
            .toList
      )
    )

  private def renderHowItWorks(c: Ctx): Node =
    def step(n: Int, key: String): Node =
      li(
        span(cls      := "mp-pd-step-num", n.toString),
        span(fontSize := "13px", color := inkSecondary, lineHeight := "1.45", child.text <-- c.t(key))
      )
    div(
      cls := "mp-card",
      h2(sectionTitle, margin := "0", child.text <-- c.t("detail-how-title")),
      ol(
        cls := "mp-pd-steps",
        step(1, "detail-how-1"),
        step(2, "detail-how-2"),
        step(3, "detail-how-3"),
        step(4, "detail-how-4")
      )
    )

  // ── Below: Design Studio promo ─────────────────────────────────────────────

  private def renderStudioPromo(c: Ctx, active: Option[CategoryPreset]): Node =
    val cta: Node =
      (c.onDesignInStudio, active) match
        case (Some(open), Some(preset)) =>
          button(
            cls := "mp-btn mp-studio-cta",
            onClick.run(open(c.cat, preset.id)),
            Icons(Icon.Palette, 17),
            span(child.text <-- c.t("detail-design-studio-cta")),
            Icons(Icon.ArrowRight, 16)
          )
        case _ =>
          c.designStudioHref match
            case Some(href) =>
              a(
                cls    := "mp-btn mp-studio-cta",
                L.href := href,
                Icons(Icon.Palette, 17),
                span(child.text <-- c.t("studio-open")),
                Icons(Icon.ArrowRight, 16)
              )
            case None => emptyNode
    if c.onDesignInStudio.isEmpty && c.designStudioHref.isEmpty then emptyNode
    else StudioPromo.render(c.state, cta)

/** Design Studio promotional band shared by the catalog and the product detail page. */
object StudioPromo:

  def render(state: StorefrontState, cta: Node): Node =
    def feat(icon: Icon, key: String): Node =
      li(span(cls := "mp-studio-feat-icon", Icons(icon, 15)), span(child.text <-- state.i18n.t(key)))

    sectionTag(
      cls := "mp-studio-promo",
      div(
        cls := "mp-studio-copy",
        span(cls := "mp-studio-eyebrow", Icons(Icon.Sparkles, 13), child.text <-- state.i18n.t("studio-eyebrow")),
        h2(cls   := "mp-studio-title", child.text <-- state.i18n.t("studio-title")),
        p(
          margin     := "0",
          fontSize   := "15px",
          lineHeight := "1.6",
          color      := "rgba(255, 255, 255, 0.86)",
          child.text <-- state.i18n.t("studio-subtitle")
        ),
        ul(
          cls := "mp-studio-feats",
          feat(Icon.Grid, "studio-feat-templates"),
          feat(Icon.Image, "studio-feat-photos"),
          feat(Icon.Ruler, "studio-feat-bleed"),
          feat(Icon.CheckCircle, "studio-feat-preflight")
        ),
        div(flexDirection.row, flexWrap := "wrap", gap := "10px", margin := "4px 0 0 0", cta)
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
