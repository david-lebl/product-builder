package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.{Button as _, TextArea as _, *, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.shared.components.{LineSpecFormat, ProductionNoteEditor}
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Slide-over Shopping Cart Drawer with copy steppers, promo code input + quick demo chips, and live totals. */
object CartDrawer:

  private val demoPromoCodes: List[String] = List("SAVE10", "FREESHIP", "FLAT100", "VIP25", "ONEUSE")

  def render(state: StorefrontState): Node =
    given AppI18n[Language] = state.i18n
    val promoInput          = VarRef("")
    div(
      display.contents,
      child.maybe <-- state.cartDrawerOpen.map(Option.when(_)(drawer(state, promoInput)))
    )

  private def drawer(state: StorefrontState, promoInput: VarRef[String])(using AppI18n[Language]): HtmlElement =
    div(
      cls := "mp-backdrop mp-cart-backdrop",
      onClick.filter(e => e.target == e.currentTarget).run(state.cartDrawerOpen.set(false)),
      div(
        cls                := "mp-drawer",
        role               := "dialog",
        attr("aria-modal") := "true",
        aria.label <-- state.i18n.t("cart-title"),
        div(cls := "mp-drawer-grabber", aria.hidden := true),
        // Pinned Drawer Header
        div(
          cls := "mp-drawer-header",
          div(
            rowSm,
            span(flexDirection.row, color := brand, Icons(Icon.Cart, 20)),
            h2(sectionTitle, margin       := "0", child.text <-- state.i18n.t("cart-title"))
          ),
          Button.close(state.cartDrawerOpen.set(false)).small.ui
        ),
        // Scrollable Body + Pinned Footer
        child <-- state.cart
          .map(_.filter(_.lines.nonEmpty))
          .splitOption((_, cart) => content(state, cart.distinct, promoInput), ifEmpty = emptyCart(state))
      )
    )

  private def emptyCart(state: StorefrontState): HtmlElement =
    div(
      cls := "mp-drawer-body",
      div(
        flexDirection.column,
        alignItems := "center",
        textAlign  := "center",
        gap        := "10px",
        padding    := "40px 12px",
        h3(margin           := "0", fontSize := "17px", color := ink, child.text <-- state.i18n.t("cart-empty-title")),
        p(mutedText, margin := "0", child.text <-- state.i18n.t("cart-empty-desc")),
        Button(state.i18n.t("cart-browse-cta"), state.cartDrawerOpen.set(false) *> state.openCatalog).primary.ui
      )
    )

  private def content(state: StorefrontState, cart: Signal[CartView], promoInput: VarRef[String])(using
      AppI18n[Language]
  ): HtmlElement =
    val lang = state.i18n.language.signal
    div(
      display.contents,
      div(
        cls := "mp-drawer-body",
        div(
          flexDirection.column,
          gap := "10px",
          children <-- cart
            .map(_.lines.toList)
            .split(_.lineId)((lineId, _, line) => cartLine(state, lineId, line.distinct, cart.map(_.currency).distinct))
        ),
        promoSection(state, cart, promoInput),
        child <-- cart.combineWithFn(lang)(totals(state, _, _)),
        // Clear Cart (kept at bottom of scrollable body, away from the pinned Checkout CTA)
        Button(state.i18n.t("cart-clear"), state.clearCart).ghost.small.fullWidth.mods(color := roseInk).ui
      ),
      div(
        cls := "mp-drawer-footer",
        child <-- cart.combineWithFn(lang)(grandTotal(state, _, _)),
        Button(state.i18n.t("cart-checkout-cta"), state.startCartCheckout).primary.large.fullWidth
          .mods(cls := "mp-drawer-cta")
          .ui
      )
    )

  /** One line. Its buttons stay mounted when the cart is re-priced, so stepping the copies keeps the focus. */
  private def cartLine(
      state: StorefrontState,
      lineId: OrderLineId,
      line: Signal[CartLine],
      currency: Signal[Currency]
  ): HtmlElement =
    val lang                         = state.i18n.language.signal
    def step(change: Int): UIO[Unit] =
      line.current.flatMap(shown => state.updateCartLineCopies(lineId, shown.copies.value + change))
    def stepper(sign: String, nameKey: String, change: Int): HtmlElement =
      Button(sign, step(change)).small.ariaLabel(state.i18n.t(nameKey)).mods(padding := "2px 9px").ui
    div(
      flexDirection.column,
      gap             := "8px",
      padding         := "14px",
      borderRadius    := "12px",
      border          := s"1px solid ${Palette.edge}",
      backgroundColor := surfaceAlt,
      div(
        rowBetween,
        child <-- line.combineWithFn(lang)(lineTitle),
        Button(state.i18n.t("cart-remove"), state.removeCartLine(lineId)).ghost.small
          .mods(color := roseInk, padding := "4px 8px")
          .ui
      ),
      div(
        cls := "mp-cart-line-actions",
        Button(state.i18n.t("cart-edit"), state.editCartLine(lineId)).ghost.small
          .icon(Icon.Pencil)
          .mods(cls := "mp-cart-line-edit")
          .ui,
        Button(state.i18n.t("cart-copy"), state.copyCartLine(lineId)).ghost.small
          .icon(Icon.Copy)
          .mods(cls := "mp-cart-line-copy")
          .ui
      ),
      child <-- line.combineWithFn(lang)(lineBadges(state, _, _)),
      div(
        rowBetween,
        div(
          flexDirection.row,
          alignItems := "center",
          gap        := "6px",
          span(smallText, child.text <-- state.i18n.t("cart-copies")),
          stepper("−", "cart-copies-less", -1),
          span(
            fontWeight := "700",
            fontSize   := "14px",
            minWidth   := "20px",
            textAlign  := "center",
            child.text <-- line.map(_.copies.value.toString)
          ),
          stepper("+", "cart-copies-more", 1)
        ),
        span(
          fontWeight := "800",
          fontSize   := "15px",
          color      := ink,
          child.text <-- line.combineWithFn(currency, lang)((shown, cur, language) =>
            formatMoney(shown.lineGrossTotal, cur, language)
          )
        )
      ),
      // Changed only by editing the whole line (Edit above), like every other part of it
      child.maybe <-- line.map(_.productionNote).distinct.map(_.map(ProductionNoteEditor.readOnly(_, state.i18n)))
    )

  private def lineTitle(line: CartLine, lang: Language): HtmlElement =
    val component = line.product.components.head
    div(
      flexDirection.column,
      gap := "2px",
      div(fontWeight := "700", fontSize := "14px", color := ink, line.product.categoryName(lang)),
      div(
        smallText,
        s"${component.materialName(lang)} · ${formatDimension(component.finishedSize)} · ${line.runQuantity.value} pcs"
      ),
      div(cls := "mp-cart-line-spec", smallText, LineSpecFormat.lineSummary(line.product, lang))
    )

  private def lineBadges(state: StorefrontState, line: CartLine, lang: Language): HtmlElement =
    div(
      flexDirection.row,
      flexWrap := "wrap",
      gap      := "6px",
      badge(speedLabel(line.speed, lang), BadgeTone.Brand),
      line.product.components.head.inkNotation.map(badge(_, BadgeTone.Neutral)).getOrElse(emptyNode),
      line.totalWeightGrams.map(w => badge(formatWeight(w), BadgeTone.Neutral)).getOrElse(emptyNode),
      CartLineArtwork.render(state, line, Some(state.editCartLine(line.lineId)))
    )

  private def promoSection(state: StorefrontState, cart: Signal[CartView], promoInput: VarRef[String])(using
      AppI18n[Language]
  ): HtmlElement =
    div(
      flexDirection.column,
      gap          := "8px",
      padding      := "14px",
      borderRadius := "12px",
      border       := s"1px solid ${Palette.edge}",
      child <-- cart
        .map(_.appliedPromo)
        .splitOption(
          (_, promo) => appliedPromo(state, promo, cart.map(_.currency)),
          ifEmpty = promoEntry(state, promoInput)
        ),
      FormLayout.issue(state.cartError.signal)
    )

  private def appliedPromo(
      state: StorefrontState,
      promo: Signal[AppliedPromoSnapshot],
      currency: Signal[Currency]
  ): HtmlElement =
    div(
      flexDirection.column,
      gap := "8px",
      span(labelStyle, child.text <-- state.i18n.t("cart-promo-label")),
      div(
        rowBetween,
        padding         := "8px 10px",
        borderRadius    := "8px",
        backgroundColor := emeraldSoft,
        border          := s"1px solid ${emeraldBorder}",
        div(
          flexDirection.row,
          gap        := "6px",
          alignItems := "center",
          child <-- promo.map(p => badge(p.code.value, BadgeTone.Emerald)),
          span(
            fontSize   := "13px",
            fontWeight := "700",
            color      := emeraldInk,
            child.text <-- promo
              .combineWithFn(currency, state.i18n.language.signal)((_, _, _))
              .flatMapSwitch((p, cur, lang) =>
                if p.freeDelivery then state.i18n.t("cart-promo-free-delivery")
                else Val(s"−${formatMoney(p.discountNet, cur, lang)}")
              )
          )
        ),
        Button(state.i18n.t("cart-promo-remove"), state.removeCartPromo).ghost.small.ui
      )
    )

  private def promoEntry(state: StorefrontState, promoInput: VarRef[String])(using AppI18n[Language]): HtmlElement =
    val apply = promoInput.get.flatMap(state.applyCartPromo)
    div(
      flexDirection.column,
      gap := "8px",
      div(
        cls := "mp-promo-row",
        TextField
          .of(promoInput, "cart-promo")
          .label(state.i18n.t("cart-promo-label"))
          .placeholder(state.i18n.t("cart-promo-placeholder"))
          .autoComplete("off")
          .clearable
          .onEnter(apply)
          .ui,
        Button(state.i18n.t("cart-promo-apply"), apply).ui
      ),
      div(
        flexDirection.row,
        flexWrap   := "wrap",
        gap        := "6px",
        alignItems := "center",
        span(smallText, child.text <-- state.i18n.t("cart-promo-try")),
        demoPromoCodes.map { code =>
          button(
            typ      := "button",
            cls      := "mp-pill",
            padding  := "3px 9px",
            fontSize := "11px",
            onClick.run(promoInput.set(code) *> state.applyCartPromo(code)),
            code
          )
        }
      )
    )

  private def totals(state: StorefrontState, cart: CartView, lang: Language): HtmlElement =
    val cur = cart.currency
    div(
      cls := "mp-num",
      flexDirection.column,
      gap             := "6px",
      padding         := "14px",
      borderRadius    := "12px",
      backgroundColor := surfaceAlt,
      border          := s"1px solid ${Palette.edge}",
      div(
        rowBetween,
        fontSize := "13px",
        span(color      := inkSecondary, child.text <-- state.i18n.t("cart-subtotal-net")),
        span(fontWeight := "600", formatMoney(cart.linesNetTotal, cur, lang))
      ),
      if cart.promoDiscountNet.value > BigDecimal(0) then
        div(
          rowBetween,
          fontSize := "13px",
          span(color      := emeraldInk, child.text <-- state.i18n.t("cart-promo-discount")),
          span(fontWeight := "700", color := emeraldInk, s"−${formatMoney(cart.promoDiscountNet, cur, lang)}")
        )
      else emptyNode,
      div(
        rowBetween,
        fontSize := "13px",
        span(color := inkSecondary, child.text <-- state.i18n.t("cart-tax")),
        span(formatMoney(cart.taxTotal, cur, lang))
      )
    )

  private def grandTotal(state: StorefrontState, cart: CartView, lang: Language): HtmlElement =
    div(
      cls := "mp-num",
      rowBetween,
      div(
        flexDirection.column,
        gap := "1px",
        span(fontWeight := "700", fontSize := "14px", color := ink, child.text <-- state.i18n.t("cart-total-gross")),
        span(
          smallText,
          child.text <-- state.i18n
            .t("cart-excl-vat-summary", Map("amount" -> formatMoney(cart.netTotal, cart.currency, lang)))
        )
      ),
      span(fontWeight := "800", fontSize := "20px", color := ink, formatMoney(cart.grossTotal, cart.currency, lang))
    )
