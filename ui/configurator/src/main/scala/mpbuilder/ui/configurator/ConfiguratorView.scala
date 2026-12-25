package mpbuilder.ui.configurator

import com.raquo.laminar.api.L.{Button as _, *, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.files.BlobLinks
import mpbuilder.ui.shared.files.UploadZone
import mpbuilder.ui.kit.components.{Button, Controls, LoadingIndicators}
import mpbuilder.ui.shared.components.PriceMatrixView
import mpbuilder.ui.kit.components.Icons
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

enum ConfiguratorHost:
  case Storefront(
      /** Adds the configured product to the cart; returns whether it succeeded (drives the "Added ✓" feedback). */
      onAddToCart: (DraftConfig, ProductBuilderQuoteResult) => UIO[Boolean],
      onQuickOrder: (DraftConfig, ProductBuilderQuoteResult) => UIO[Unit],
      /** The drop zone of a component's draft artwork (uploads run in the host's background). */
      artworkUpload: ComponentKey => UploadZone,
      /** Download links of uploaded artwork files. */
      blobLinks: BlobLinks,
      onPreviewArtwork: (ArtworkSubmissionView, Option[String]) => UIO[Unit] = (_, _) => ZIO.unit,
      onLinkCopied: String => UIO[Unit] = _ => ZIO.unit,
      onArtworkRemoved: () => UIO[Unit] = () => ZIO.unit,
      /** Opens the Visual Editor (only hosts that bundle it provide this). */
      onDesignOnline: Option[DesignOnlineRequest => UIO[Unit]] = None
  )
  case Calculator(
      orderEmail: Option[String],
      onRequestEmailOrder: (DraftConfig, ProductBuilderQuoteResult) => UIO[Unit]
  )

/** Shared, fully responsive Laminar Product Configurator used by both the Storefront SPA and Standalone Calculator Widget. */
object ConfiguratorView:

  /** @param idPrefix starts the DOM id of every field; unique on the page when it shows several configurators */
  def render(
      ctrl: ConfiguratorController,
      host: ConfiguratorHost,
      idPrefix: String,
      showHeader: Boolean = true
  ): Node =
    val quoteCombined =
      ctrl.quoteStatus
        .combineLatest(ctrl.draft)
        .combineLatest(ctrl.displayCurrency)
        .combineLatest(ctrl.i18n.language)
        .combineLatest(ctrl.cartFeedback)

    div(
      flexDirection.column,
      gap   := "20px",
      width := "100%",
      if showHeader then
        div(
          flexDirection.column,
          gap := "4px",
          h1(
            fontSize   := "26px",
            fontWeight := "800",
            margin     := "0",
            color      := ink,
            child.text <-- ctrl.i18n.t("cfg-title")
          ),
          p(mutedText, margin := "0", child.text <-- ctrl.i18n.t("cfg-subtitle"))
        )
      else emptyNode,
      lineModeBanner(ctrl),
      div(
        cls := "mp-split-layout", // Left: 5-step configuration & artwork form
        div(
          cls := "mp-split-main",
          ConfiguratorForm(ctrl, host, idPrefix).render
        ),
        // Right: Sticky Live Price Summary (replaced by the price dock at <= 960px)
        div(
          cls := "mp-split-aside mp-dock-aside",
          child <-- quoteCombined.map({ case ((((status, d), cur), lang), feedback) =>
            renderQuoteSidebar(ctrl, status, d, cur, lang, host, feedback)
          })
        )
      ),
      // Mobile / tablet: sticky bottom price dock (hidden on desktop)
      renderDock(ctrl, host),
      // On-demand Quantity & Speed Price Matrix popup modal
      renderPriceMatrixModal(ctrl)
    )

  // ── Quantity & Speed Price Matrix Popup Modal ──────────────────────────────

  private def renderPriceMatrixModal(ctrl: ConfiguratorController): Node =
    div(
      display.contents,
      child <-- ctrl.priceMatrixOpen
        .combineLatest(ctrl.priceMatrix)
        .combineLatest(ctrl.draft)
        .combineLatest(ctrl.quoteStatus)
        .combineLatest(ctrl.i18n.language)
        .map({ case ((((isOpen, matStatus), d), qStatus), lang) =>
          if !isOpen then emptyNode
          else
            val speedOpts = qStatus match
              case QuoteStatus.Ready(res) => res.speedOptions
              case _                      => Nil
            PriceMatrixView.renderModal(
              status = matStatus,
              selectedQuantity = d.specs.quantity,
              selectedSpeed = d.speed,
              i18n = ctrl.i18n,
              lang = lang,
              subtitle = ctrl.i18n.t("matrix-subtitle"),
              onSelect = (qty, speed) => ctrl.selectQuantityAndSpeed(qty, speed),
              onClose = ctrl.closePriceMatrix,
              speedOptions = speedOpts
            )
        })
    )

  // ── Sticky Right Sidebar: Live Quote, B2B Savings, Breakdown & CTAs ────────

  private def renderQuoteSidebar(
      ctrl: ConfiguratorController,
      status: QuoteStatus,
      d: DraftConfig,
      currency: Currency,
      lang: Language,
      host: ConfiguratorHost,
      feedback: CartFeedback
  ): Node =
    div(
      cls := "mp-card",
      gap := "16px",
      div(
        rowBetween,
        h2(sectionTitle, margin := "0", child.text <-- ctrl.i18n.t("cfg-quote-title")),
        currencySwitch(ctrl, currency, lang)
      ),
      status match
        case QuoteStatus.Loading =>
          quoteSkeleton(ctrl, withCtas = true)
        case QuoteStatus.Failed(err) =>
          quoteErrorBanner(ctrl, err)
        case QuoteStatus.Ready(res) =>
          div(
            flexDirection.column,
            gap := "14px",
            renderPriceBlock(ctrl, res, lang),
            renderSavingsAndBadges(ctrl, res, d, lang),
            renderCtas(ctrl, host, d, res, feedback),
            renderQuoteFootnotes(ctrl, res, lang)
          )
    )

  /** Quote panel placeholder: price block, savings line and (sidebar only) the CTA buttons' footprint. */
  private def quoteSkeleton(ctrl: ConfiguratorController, withCtas: Boolean): Node =
    div(
      flexDirection.column,
      gap := "14px",
      LoadingIndicators.priceBlock(ctrl.i18n.t("cfg-quote-calculating")),
      div(
        cls         := "mp-skel-stack",
        aria.hidden := true,
        LoadingIndicators.block("100%", 12),
        LoadingIndicators.block("70%", 12),
        if withCtas then LoadingIndicators.block("100%", 44, "mp-skel-btn") else emptyNode,
        if withCtas then LoadingIndicators.block("100%", 40, "mp-skel-btn") else emptyNode
      )
    )

  private def currencySwitch(ctrl: ConfiguratorController, currency: Currency, lang: Language): Node =
    Controls.segmented[Currency](
      List(Currency.CZK, Currency.EUR).map(c => c -> (span(c.toString): Node)),
      currency,
      c => ctrl.setDisplayCurrency(c),
      ariaLabel = if lang == Language.Cs then "Měna" else "Currency"
    )

  private def quoteErrors(err: StorefrontError): List[String] = err match
    case StorefrontError.CatalogFailure(CatalogError.ConfigurationValidationFailed(errs)) =>
      errs.toList.map(_.message)
    case other => List(other.message)

  private def quoteErrorBanner(ctrl: ConfiguratorController, err: StorefrontError): Node =
    alertBanner(BadgeTone.Rose, span(child.text <-- ctrl.i18n.t("cfg-errors-title")), quoteErrors(err))

  private def unitNetOf(res: ProductBuilderQuoteResult): Money =
    val q = res.pricing.effectiveQuote
    Money(q.netTotal.value / BigDecimal(q.quantity.value.max(1))).rounded

  /** Headline price block: optional walk-in strikethrough, gross, net, VAT & per-piece price. */
  private def renderPriceBlock(ctrl: ConfiguratorController, res: ProductBuilderQuoteResult, lang: Language): Node =
    val q      = res.pricing.effectiveQuote
    val qCur   = q.currency
    val vatPct = q.tax.rate.value.bigDecimal.stripTrailingZeros.toPlainString
    div(
      cls := "mp-num",
      flexDirection.column,
      gap             := "6px",
      padding         := "16px",
      borderRadius    := "14px",
      backgroundColor := surfaceAlt,
      border          := s"1px solid ${Palette.edge}",
      res.pricing.walkInBaseQuote match {
        case Some(walkIn) =>
          div(
            rowBetween,
            span(smallText, child.text <-- ctrl.i18n.t("cfg-quote-walkin")),
            span(smallText, textDecoration := "line-through", formatMoney(walkIn.grossTotal, qCur, lang))
          )
        case None => emptyNode
      },
      div(
        rowBetween,
        span(
          fontSize   := "13px",
          fontWeight := "600",
          color      := inkSecondary,
          child.text <-- ctrl.i18n.t("cfg-quote-gross")
        ),
        span(fontSize := "26px", fontWeight := "800", color := ink, formatMoney(q.grossTotal, qCur, lang))
      ),
      div(
        rowBetween,
        span(smallText, child.text <-- ctrl.i18n.t("cfg-quote-net")),
        span(fontSize := "13px", fontWeight := "600", color := inkSecondary, formatMoney(q.netTotal, qCur, lang))
      ),
      div(
        rowBetween,
        span(smallText, child.text <-- ctrl.i18n.t("cfg-quote-vat", Map("rate" -> vatPct))),
        span(smallText, formatMoney(q.tax.taxAmount, qCur, lang))
      ),
      div(
        rowBetween,
        span(smallText, child.text <-- ctrl.i18n.t("cfg-quote-unit")),
        span(fontSize := "13px", fontWeight := "700", color := brand, formatMoney(unitNetOf(res), qCur, lang))
      )
    )

  /** B2B savings banner plus volume-multiplier / attached-artwork badges. */
  private def renderSavingsAndBadges(
      ctrl: ConfiguratorController,
      res: ProductBuilderQuoteResult,
      d: DraftConfig,
      lang: Language
  ): Node =
    val q    = res.pricing.effectiveQuote
    val qCur = q.currency
    div(
      display.contents,
      (res.pricing.savingsNet, res.pricing.savingsPercent) match {
        case (Some(sav), Some(pct)) if sav.value > BigDecimal(0) =>
          div(
            padding         := "10px 12px",
            borderRadius    := "10px",
            backgroundColor := emeraldSoft,
            border          := s"1px solid ${emeraldBorder}",
            color           := emeraldInk,
            fontSize        := "13px",
            fontWeight      := "600",
            child.text <-- ctrl.i18n.t(
              "cfg-quote-savings",
              Map(
                "amount" -> formatMoney(sav, qCur, lang),
                "pct"    -> pct.setScale(1, BigDecimal.RoundingMode.HALF_UP).toString
              )
            )
          )
        case _ => emptyNode
      },
      if q.volumeMultiplier != BigDecimal(1) || d.artworks.nonEmpty then
        div(
          flexDirection.row,
          flexWrap := "wrap",
          gap      := "6px",
          if q.volumeMultiplier != BigDecimal(1) then
            badge(
              s"${if lang == Language.Cs then "Množstevní koef." else "Volume mult."}: ${q.volumeMultiplier}×",
              BadgeTone.Brand
            )
          else emptyNode,
          if d.artworks.nonEmpty then
            reactiveBadge(
              ctrl.i18n.t("cfg-artwork-attached-badge", Map("count" -> d.artworks.size.toString)),
              BadgeTone.Emerald
            )
          else emptyNode
        )
      else emptyNode
    )

  /** Prepress warnings, press imposition / weight and the localized price breakdown. */
  private def renderQuoteFootnotes(ctrl: ConfiguratorController, res: ProductBuilderQuoteResult, lang: Language): Node =
    val qCur = res.pricing.effectiveQuote.currency
    div(
      display.contents,
      if res.configuration.warnings.nonEmpty then
        alertBanner(
          BadgeTone.Amber,
          span(child.text <-- ctrl.i18n.t("cfg-warnings-title")),
          res.configuration.warnings.map(_.reason(lang))
        )
      else emptyNode,
      renderImpositionDetails(ctrl, res.configuration.product, lang),
      if res.localizedBreakdown.nonEmpty then
        div(
          flexDirection.column,
          gap       := "6px",
          borderTop := s"1px solid ${Palette.edge}",
          padding   := "12px 0 0 0",
          div(
            fontSize      := "12px",
            fontWeight    := "700",
            color         := inkMuted,
            letterSpacing := "0.3px",
            child.text <-- ctrl.i18n.t("cfg-quote-breakdown")
          ),
          div(
            cls := "mp-num",
            flexDirection.column,
            gap := "4px",
            res.localizedBreakdown.map { line =>
              div(
                rowBetween,
                fontSize := "12px",
                gap      := "12px",
                span(color      := inkSecondary, line.label),
                span(fontWeight := "600", color := ink, formatMoney(line.total, qCur, lang))
              )
            }
          )
        )
      else emptyNode
    )

  /** Compact "what you're ordering" recap shown in the expanded mobile sheet. */
  private def renderConfigRecap(
      ctrl: ConfiguratorController,
      res: ProductBuilderQuoteResult,
      d: DraftConfig,
      lang: Language
  ): Node =
    val prod                                       = res.configuration.product
    def row(labelKey: String, value: String): Node =
      div(
        rowBetween,
        fontSize   := "13px",
        gap        := "12px",
        alignItems := "flex-start",
        span(color      := inkSecondary, flexShrink := 0.0, child.text <-- ctrl.i18n.t(labelKey)),
        span(fontWeight := "600", color             := ink, textAlign := "right", value)
      )
    div(
      flexDirection.column,
      gap := "6px",
      div(
        fontSize      := "12px",
        fontWeight    := "700",
        color         := inkMuted,
        letterSpacing := "0.3px",
        child.text <-- ctrl.i18n.t("cfg-dock-recap")
      ),
      row("cfg-dock-recap-product", prod.categoryName(lang)),
      row("cfg-dock-recap-size", formatDimension(prod.specs.dimensions.finishedBoundingBox)),
      row("cfg-dock-recap-quantity", s"${prod.specs.quantity.value} ${if lang == Language.Cs then "ks" else "pcs"}"),
      row("cfg-dock-recap-speed", speedLabel(d.speed, lang)),
      prod.components.toList.map { c =>
        val print = c.print.map(p => s" · ${p.ink.notation}").getOrElse("")
        val fins  = if c.finishes.isEmpty then "" else " · " + c.finishes.map(_.finish.name(lang)).mkString(", ")
        div(
          rowBetween,
          fontSize   := "13px",
          gap        := "12px",
          alignItems := "flex-start",
          span(
            color      := inkSecondary,
            flexShrink := 0.0,
            child.text <-- (if prod.components.size > 1 then Val(c.key.value)
                            else ctrl.i18n.t("cfg-dock-recap-material"))
          ),
          span(fontWeight := "600", color := ink, textAlign := "right", s"${c.material.name(lang)}$print$fins")
        )
      }
    )

  /** Banner shown while a cart line is re-opened: what saving will do, and a way out. */
  private def lineModeBanner(ctrl: ConfiguratorController): Node =
    div(
      display.contents,
      child <-- ctrl.lineMode.map({
        case None       => emptyNode
        case Some(mode) =>
          val (icon, title, desc) = mode match
            case _: CartLineMode.Edit => (Icons.Icon.Pencil, "cfg-line-edit-title", "cfg-line-edit-desc")
            case _: CartLineMode.Copy => (Icons.Icon.Copy, "cfg-line-copy-title", "cfg-line-copy-desc")
          div(
            cls  := "mp-cfg-line-banner",
            role := "status",
            span(cls := "mp-cfg-line-banner-icon", Icons(icon, 18)),
            div(
              flexDirection.column,
              gap      := "2px",
              flexGrow := 1.0,
              div(fontWeight := "700", fontSize    := "14px", child.text <-- ctrl.i18n.t(title)),
              div(fontSize   := "13px", lineHeight := "1.4", child.text <-- ctrl.i18n.t(desc))
            ),
            Button(ctrl.i18n.t("cfg-line-cancel"), ctrl.leaveLineMode).ghost.small.ui
          )
      })
    )

  /** Add-to-cart button with idle → adding → added ✓ feedback ("Save changes" while editing a cart line). */
  private def addToCartButton(
      ctrl: ConfiguratorController,
      feedback: CartFeedback,
      compactLabel: Boolean,
      action: => UIO[Boolean]
  )(look: Button => Button): Node =
    div(
      display.contents,
      child <-- ctrl.lineMode.map { mode =>
        val editing         = mode.exists(_.isInstanceOf[CartLineMode.Edit])
        val (icon, textKey) = (feedback, editing) match
          case (CartFeedback.Idle, false) =>
            (Icons.Icon.Cart, if compactLabel then "cfg-dock-add" else "cfg-btn-add-cart")
          case (CartFeedback.Idle, true) =>
            (Icons.Icon.Check, if compactLabel then "cfg-dock-save-line" else "cfg-btn-save-line")
          case (CartFeedback.Adding, false) => (Icons.Icon.Clock, "cfg-btn-adding")
          case (CartFeedback.Adding, true)  => (Icons.Icon.Clock, "cfg-btn-saving-line")
          case (CartFeedback.Added, false)  => (Icons.Icon.Check, "cfg-btn-added")
          case (CartFeedback.Added, true)   => (Icons.Icon.Check, "cfg-btn-saved-line")
        val button = Button(ctrl.i18n.t(textKey), ctrl.runAddToCart(action))
          .icon(icon)
          .loading(feedback == CartFeedback.Adding)
          .mods(aria.live := "polite")
        look(if feedback == CartFeedback.Added then button.success else button.primary).ui
      }
    )

  /** "Quick Order" for a new product; hidden while a cart line is re-opened (it belongs in the cart). */
  private def quickOrderButton(ctrl: ConfiguratorController, action: => UIO[Unit])(look: Button => Button): Node =
    div(
      display.contents,
      child.maybe <-- ctrl.lineMode.map(mode =>
        Option.when(mode.isEmpty)(
          look(
            Button(ctrl.i18n.t("cfg-btn-quick-order"), ctrl.inputs.whenValid(ctrl.collapseDock *> action))
              .icon(Icons.Icon.Zap)
              .fullWidth
          ).ui
        )
      )
    )

  /** Host-specific call-to-action buttons (desktop sidebar & expanded mobile sheet). */
  private def renderCtas(
      ctrl: ConfiguratorController,
      host: ConfiguratorHost,
      d: DraftConfig,
      res: ProductBuilderQuoteResult,
      feedback: CartFeedback
  ): Node =
    host match
      case sf: ConfiguratorHost.Storefront =>
        div(
          flexDirection.column,
          gap := "8px",
          addToCartButton(ctrl, feedback, compactLabel = false, sf.onAddToCart(d, res))(_.large.fullWidth),
          quickOrderButton(ctrl, sf.onQuickOrder(d, res))(_.large)
        )
      case ConfiguratorHost.Calculator(_, onRequestEmailOrder) =>
        Button(
          ctrl.i18n.t("cfg-btn-email-order"),
          ctrl.inputs.whenValid(onRequestEmailOrder(d, res))
        ).primary.large.fullWidth
          .icon(Icons.Icon.Mail)
          .ui

  // ── Mobile / Tablet Price Dock ───────────────────────────────────────────
  //
  // Below 960px the sidebar is hidden and this dock sticks to the bottom of the viewport:
  // a compact bar (live gross price + per-piece + primary CTA) that expands into a sheet with the
  // full summary, configuration recap, breakdown & secondary actions. Adding to cart collapses
  // the sheet, flips the button to "Added ✓" and the cart rises from the same bottom edge.

  private val DockCta: Mod[HtmlElement] = cls := "mp-dock-cta"

  private def renderDock(ctrl: ConfiguratorController, host: ConfiguratorHost): Node =
    val dockSignal =
      ctrl.quoteStatus
        .combineLatest(ctrl.draft)
        .combineLatest(ctrl.displayCurrency)
        .combineLatest(ctrl.i18n.language)
        .combineLatest(ctrl.dockExpanded)
        .combineLatest(ctrl.cartFeedback)

    div(
      display.contents,
      child <-- dockSignal.map({ case (((((status, d), cur), lang), expanded), feedback) =>
        val readyOpt = status match
          case QuoteStatus.Ready(res) => Some(res)
          case _                      => None

        div(
          display.contents,
          if expanded then div(cls := "mp-dock-backdrop", aria.hidden := true, onClick.run(ctrl.collapseDock))
          else emptyNode,
          div(
            cls        := (if expanded then "mp-dock mp-dock-open" else "mp-dock"),
            role       := "region",
            aria.label := (if lang == Language.Cs then "Cena" else "Price"),
            if expanded then renderDockSheet(ctrl, status, d, cur, lang, host, feedback) else emptyNode,
            div(
              cls := "mp-dock-bar",
              button(
                typ           := "button",
                cls           := "mp-dock-toggle",
                aria.expanded := expanded,
                aria.label    := (if lang == Language.Cs then "Zobrazit detail ceny" else "Show price details"),
                onClick.run(ctrl.toggleDock),
                renderDockPrice(ctrl, status, lang),
                span(
                  cls := "mp-dock-chevron",
                  Icons(if expanded then Icons.Icon.ChevronDown else Icons.Icon.ChevronUp, 18)
                )
              ),
              readyOpt match
                case Some(res) =>
                  host match
                    case sf: ConfiguratorHost.Storefront =>
                      addToCartButton(ctrl, feedback, compactLabel = true, sf.onAddToCart(d, res))(_.mods(DockCta))
                    case ConfiguratorHost.Calculator(_, onRequestEmailOrder) =>
                      Button(ctrl.i18n.t("cfg-dock-email"), ctrl.inputs.whenValid(onRequestEmailOrder(d, res))).primary
                        .icon(Icons.Icon.Mail)
                        .mods(DockCta)
                        .ui
                case None =>
                  Button(ctrl.i18n.t("cfg-dock-add"), ZIO.unit).primary
                    .icon(Icons.Icon.Cart)
                    .disabled()
                    .mods(DockCta)
                    .ui
            )
          )
        )
      })
    )

  /** Collapsed-bar price: gross total headline + per-piece / quantity subline (or loading / error state). */
  private def renderDockPrice(ctrl: ConfiguratorController, status: QuoteStatus, lang: Language): Node =
    div(
      cls := "mp-num",
      flexDirection.column,
      gap        := "1px",
      minWidth   := "0",
      flexGrow   := 1.0,
      alignItems := "flex-start",
      status match
        case QuoteStatus.Loading =>
          div(
            display.contents,
            span(cls := "mp-dock-label", child.text <-- ctrl.i18n.t("cfg-quote-gross")),
            LoadingIndicators.inlinePrice(ctrl.i18n.t("cfg-quote-calculating"), widthPx = 110, heightPx = 20),
            span(cls := "mp-skel mp-dock-sub", aria.hidden := true, width := "90px", height := "10px")
          )
        case QuoteStatus.Failed(err) =>
          div(
            display.contents,
            span(cls := "mp-dock-label", color := rose, child.text <-- ctrl.i18n.t("cfg-errors-title")),
            span(
              cls      := "mp-dock-price",
              color    := roseInk,
              fontSize := "15px",
              child.text <-- ctrl.i18n.t("cfg-dock-fix", Map("count" -> quoteErrors(err).size.toString))
            )
          )
        case QuoteStatus.Ready(res) =>
          val q          = res.pricing.effectiveQuote
          val qCur       = q.currency
          val hasSavings = res.pricing.savingsNet.exists(_.value > BigDecimal(0))
          div(
            display.contents,
            span(cls := "mp-dock-label", child.text <-- ctrl.i18n.t("cfg-quote-gross")),
            div(
              flexDirection.row,
              alignItems := "center",
              gap        := "8px",
              minWidth   := "0",
              span(cls := "mp-dock-price", formatMoney(q.grossTotal, qCur, lang)),
              res.pricing.walkInBaseQuote match
                case Some(walkIn) if hasSavings =>
                  span(
                    cls := "mp-hide-sm",
                    smallText,
                    textDecoration := "line-through",
                    formatMoney(walkIn.grossTotal, qCur, lang)
                  )
                case _ => emptyNode
            ),
            span(
              cls := "mp-dock-sub",
              child.text <-- ctrl.i18n.t(
                "cfg-dock-unit",
                Map("unit" -> formatMoney(unitNetOf(res), qCur, lang), "qty" -> q.quantity.value.toString)
              )
            )
          )
    )

  private def renderDockSheet(
      ctrl: ConfiguratorController,
      status: QuoteStatus,
      d: DraftConfig,
      cur: Currency,
      lang: Language,
      host: ConfiguratorHost,
      feedback: CartFeedback
  ): Node =
    div(
      cls := "mp-dock-sheet",
      div(cls := "mp-dock-grabber"),
      div(
        rowBetween,
        gap := "10px",
        h2(sectionTitle, margin := "0", fontSize := "16px", child.text <-- ctrl.i18n.t("cfg-quote-title")),
        div(
          flexDirection.row,
          alignItems := "center",
          gap        := "6px",
          currencySwitch(ctrl, cur, lang),
          Button
            .icon(Icons.Icon.Close, if lang == Language.Cs then "Zavřít" else "Close", ctrl.collapseDock)
            .small
            .ui
        )
      ),
      status match
        case QuoteStatus.Loading =>
          quoteSkeleton(ctrl, withCtas = false)
        case QuoteStatus.Failed(err) =>
          quoteErrorBanner(ctrl, err)
        case QuoteStatus.Ready(res) =>
          div(
            display.contents,
            renderPriceBlock(ctrl, res, lang),
            renderSavingsAndBadges(ctrl, res, d, lang),
            renderConfigRecap(ctrl, res, d, lang),
            renderQuoteFootnotes(ctrl, res, lang),
            host match
              case sf: ConfiguratorHost.Storefront =>
                quickOrderButton(ctrl, sf.onQuickOrder(d, res))(identity)
              case _: ConfiguratorHost.Calculator => emptyNode
          )
    )

  private def renderImpositionDetails(
      ctrl: ConfiguratorController,
      prod: ConfiguredProduct,
      lang: Language
  ): Node =
    div(
      flexDirection.column,
      gap       := "6px",
      borderTop := s"1px solid ${Palette.edge}",
      padding   := "12px 0 0 0",
      div(
        fontSize      := "12px",
        fontWeight    := "700",
        color         := inkMuted,
        letterSpacing := "0.3px",
        child.text <-- ctrl.i18n.t("cfg-quote-imposition")
      ),
      prod.weight match
        case Some(w) =>
          div(
            rowBetween,
            fontSize := "12px",
            span(color      := inkSecondary, child.text <-- ctrl.i18n.t("cfg-quote-weight")),
            span(fontWeight := "600", color := ink, formatWeight(w.totalWeight.value))
          )
        case None => emptyNode,
      prod.components.toList.map { c =>
        val summary = c.geometry.imposition match
          case ImpositionResult.SheetImposition(_, sheetSz, pcs, sheets, _, _) =>
            s"$sheets × ${formatDimension(sheetSz)} ($pcs/sh)"
          case ImpositionResult.RollImposition(_, rollW, _, linM, sqM) =>
            s"${linM.setScale(2, BigDecimal.RoundingMode.HALF_UP)} m (${sqM.value.setScale(2, BigDecimal.RoundingMode.HALF_UP)} m², ${rollW.value.intValue}mm)"
          case ImpositionResult.DiscreteUnit(units) =>
            s"$units pcs"
        div(
          rowBetween,
          fontSize := "12px",
          span(color      := inkSecondary, c.key.value),
          span(fontWeight := "600", color := ink, summary)
        )
      }
    )
