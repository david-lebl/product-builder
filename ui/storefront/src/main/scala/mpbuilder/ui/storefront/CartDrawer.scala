package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.{Button as _, *, given}
import cats.effect.IO
import cats.syntax.all.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.{FormField, Rule}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.shared.components.{LineSpecFormat, ProductionNoteEditor}

/** Slide-over Shopping Cart Drawer with copy steppers, promo code input + quick demo chips, and live totals. */
object CartDrawer:

  private val demoPromoCodes: List[String] = List("SAVE10", "FREESHIP", "FLAT100", "VIP25", "ONEUSE")

  def render(state: StorefrontState): IO[UI] = IO(render(state, FormField.text("cart-promo", Rule.text)))

  def render(state: StorefrontState, promo: FormField[String, String]): UI =
    given i18n: AppI18n[Language] = state.i18n
    UI.when(state.cartDrawerOpen.signal)(
      div(
        cls := "mp-backdrop mp-cart-backdrop",
        onClickSelf.run(state.cartDrawerOpen.set(false)),
        div(
          cls               := "mp-drawer",
          role              := "dialog",
          ariaAttr("modal") := "true",
          aria.label <-- i18n.t("cart-title"),
          div(cls := "mp-drawer-grabber", aria.hidden := true),
          // Pinned header
          div(
            cls := "mp-drawer-header",
            div(
              cls := "mp-row-sm",
              span(flexDirection.row, color := brand, Icons(Icon.Cart, 20)),
              h2(cls                        := "mp-section-title", margin := "0px", i18n.t("cart-title"))
            ),
            IconButton(Icon.Close, i18n.t("action-close"))(_.small, onClick.run(state.cartDrawerOpen.set(false)))
          ),
          state.cart
            .mapDistinct(_.exists(_.lines.nonEmpty))
            .render(hasLines => if hasLines then filledCart(state, promo) else emptyCart(state))
        )
      )
    )

  private def emptyCart(state: StorefrontState)(using i18n: AppI18n[Language]): UI =
    div(
      cls := "mp-drawer-body",
      div(
        flexDirection.column,
        alignItems := "center",
        textAlign  := "center",
        gap        := "10px",
        padding    := "40px 12px",
        h3(margin := "0px", fontSize    := "17px", color := ink, i18n.t("cart-empty-title")),
        p(cls     := "mp-muted", margin := "0px", i18n.t("cart-empty-desc")),
        Button(i18n.t("cart-browse-cta"))(
          _.primary,
          onClick.run(state.cartDrawerOpen.set(false) *> state.openCatalog)
        ),
        cartError(state)
      )
    )

  /** Scrollable body and pinned footer. The parts follow the cart one by one, so a price does not reset the promo field. */
  private def filledCart(state: StorefrontState, promo: FormField[String, String])(using
      i18n: AppI18n[Language]
  ): UI =
    def withCart(build: (CartView, Language) => UI): UI =
      state.cart.combineLatest(i18n.language).render {
        case (Some(cart), lang) => build(cart, lang)
        case (None, _)          => UI.empty
      }
    UI.fragment(
      div(
        cls := "mp-drawer-body",
        withCart((cart, lang) =>
          div(flexDirection.column, gap := "10px", UI.fragment(cart.lines.map(cartLine(state, cart, _, lang))*))
        ),
        promoSection(state, promo),
        cartError(state),
        withCart(totals),
        // Kept at the bottom of the scrollable body, away from the pinned checkout button.
        Button(i18n.t("cart-clear"))(
          _.ghost,
          _.small,
          _.fullWidth,
          _.icon := Icon.Trash,
          onClick.run(state.clearCart)
        )
      ),
      div(
        cls := "mp-drawer-footer",
        withCart(grandTotal),
        Button(i18n.t("cart-checkout-cta"))(
          _.primary,
          _.large,
          _.fullWidth,
          onClick.run(state.startCartCheckout)
        )
      )
    )

  private def cartError(state: StorefrontState): UI =
    state.cartError.render {
      case Some(message) => div(role := "alert", fontSize := "12px", color := roseInk, fontWeight := "600", message)
      case None          => UI.empty
    }

  private def cartLine(state: StorefrontState, cart: CartView, line: CartLine, lang: Language): UI =
    val firstComp = line.product.components.head
    div(
      flexDirection.column,
      gap             := "8px",
      padding         := "14px",
      borderRadius    := "12px",
      border          := s"1px solid ${Palette.borderDefault}",
      backgroundColor := surfaceAlt,
      div(
        cls := "mp-row-between",
        div(
          flexDirection.column,
          gap := "2px",
          div(fontWeight := ("700"), fontSize := "14px", color := ink, line.product.categoryName(lang)),
          div(
            cls := "mp-small",
            s"${firstComp.materialName(lang)} · ${formatDimension(firstComp.finishedSize)} · ${line.runQuantity.value} pcs"
          ),
          div(cls := "mp-cart-line-spec", cls := "mp-small", LineSpecFormat.lineSummary(line.product, lang))
        ),
        Button(state.i18n.t("cart-remove"))(
          _.ghost,
          _.extraSmall,
          _.icon := Icon.Trash,
          onClick.run(state.removeCartLine(line.lineId))
        )
      ),
      div(
        cls := "mp-cart-line-actions",
        Button(state.i18n.t("cart-edit"))(
          _.ghost,
          _.small,
          _.icon := Icon.Pencil,
          onClick.run(state.editCartLine(line.lineId))
        ),
        Button(state.i18n.t("cart-copy"))(
          _.ghost,
          _.small,
          _.icon := Icon.Copy,
          onClick.run(state.copyCartLine(line.lineId))
        )
      ),
      div(
        flexDirection.row,
        flexWrap := "wrap",
        gap      := "6px",
        badge(speedLabel(line.speed, lang), BadgeTone.Brand),
        firstComp.inkNotation.map(ink => badge(ink, BadgeTone.Neutral)).getOrElse(UI.empty),
        line.totalWeightGrams.map(w => badge(formatWeight(w), BadgeTone.Neutral)).getOrElse(UI.empty),
        CartLineArtwork.render(state, line, Some(state.editCartLine(line.lineId)))
      ),
      div(
        cls := "mp-row-between",
        div(
          flexDirection.row,
          alignItems := "center",
          gap        := "6px",
          span(cls := "mp-small", state.i18n.t("cart-copies")),
          IconButton(Icon.Minus, state.i18n.t("cart-copies-fewer"))(
            _.outlined,
            _.small,
            onClick.run(state.updateCartLineCopies(line.lineId, line.copies.value - 1))
          ),
          span(
            fontWeight := ("700"),
            fontSize   := "14px",
            minWidth   := "20px",
            textAlign  := "center",
            line.copies.value.toString
          ),
          IconButton(Icon.Plus, state.i18n.t("cart-copies-more"))(
            _.outlined,
            _.small,
            onClick.run(state.updateCartLineCopies(line.lineId, line.copies.value + 1))
          )
        ),
        span(
          fontWeight := ("800"),
          fontSize   := "15px",
          color      := ink,
          formatMoney(line.lineGrossTotal, cart.currency, lang)
        )
      ), // Changed only by editing the whole line (Edit above), like every other part of it
      line.productionNote.map(ProductionNoteEditor.readOnly(_, state.i18n)).getOrElse(UI.empty)
    )

  private def promoSection(state: StorefrontState, promo: FormField[String, String])(using
      i18n: AppI18n[Language]
  ): UI =
    def applyCode(code: String): IO[Unit] = state.applyCartPromo(code).flatMap(_.traverse_(promo.fail))
    val applyTyped                        = promo.get.flatMap(applyCode)
    val applied                           =
      state.cart.mapDistinct(_.flatMap(cart => cart.appliedPromo.map(_ -> cart.currency)))
    div(
      flexDirection.column,
      gap          := "8px",
      padding      := "14px",
      borderRadius := "12px",
      border       := s"1px solid ${Palette.borderDefault}",
      applied.render {
        case Some((code, currency)) =>
          UI.fragment(
            span(cls := "mp-label", i18n.t("cart-promo-label")),
            div(
              cls             := "mp-row-between",
              padding         := "8px 10px",
              borderRadius    := "8px",
              backgroundColor := emeraldSoft,
              border          := s"1px solid ${emeraldBorder}",
              div(
                flexDirection.row,
                gap        := "6px",
                alignItems := "center",
                badge(code.code.value, BadgeTone.Emerald),
                span(
                  fontSize   := "13px",
                  fontWeight := "700",
                  color      := emeraldInk,
                  child.text <-- i18n.language.map { lang =>
                    if !code.freeDelivery then s"−${formatMoney(code.discountNet, currency, lang)}"
                    else if lang == Language.Cs then "Doprava zdarma"
                    else "Free Shipping"
                  }
                )
              ),
              Button(i18n.t("cart-promo-remove"))(_.ghost, _.small, onClick.run(state.removeCartPromo))
            )
          )
        case None =>
          UI.fragment(
            TextField(promo, i18n.t("cart-promo-label"))(
              _.compact,
              _.placeholder <-- i18n.t("cart-promo-placeholder"),
              _.action(Button(i18n.t("cart-promo-apply"))(_.ghost, _.extraSmall, onClick.run(applyTyped))),
              onEnter.run(applyTyped)
            ),
            div(
              flexDirection.row,
              flexWrap   := "wrap",
              gap        := "6px",
              alignItems := "center",
              span(cls := "mp-small", i18n.t("cart-promo-try")),
              UI.fragment(demoPromoCodes.map { code =>
                button(
                  typ      := "button",
                  cls      := "mp-pill",
                  padding  := "3px 9px",
                  fontSize := "11px",
                  onClick.run(IO(promo.edit(code)) *> applyCode(code)),
                  code
                )
              }*)
            )
          )
      }
    )

  /** Itemized totals in the scrollable body. */
  private def totals(cart: CartView, lang: Language)(using i18n: AppI18n[Language]): UI =
    div(
      cls := "mp-num",
      flexDirection.column,
      gap             := "6px",
      padding         := "14px",
      borderRadius    := "12px",
      backgroundColor := surfaceAlt,
      border          := s"1px solid ${Palette.borderDefault}",
      div(
        cls      := "mp-row-between",
        fontSize := "13px",
        span(color      := inkSecondary, i18n.t("cart-subtotal-net")),
        span(fontWeight := ("600"), formatMoney(cart.linesNetTotal, cart.currency, lang))
      ),
      if cart.promoDiscountNet.value > BigDecimal(0) then
        div(
          cls      := "mp-row-between",
          fontSize := "13px",
          span(color := emeraldInk, i18n.t("cart-promo-discount")),
          span(
            fontWeight := ("700"),
            color      := emeraldInk,
            s"−${formatMoney(cart.promoDiscountNet, cart.currency, lang)}"
          )
        )
      else UI.empty,
      div(
        cls      := "mp-row-between",
        fontSize := "13px",
        span(color := inkSecondary, i18n.t("cart-tax")),
        span(formatMoney(cart.taxTotal, cart.currency, lang))
      )
    )

  private def grandTotal(cart: CartView, lang: Language)(using i18n: AppI18n[Language]): UI =
    div(
      cls := "mp-num",
      cls := "mp-row-between",
      div(
        flexDirection.column,
        gap := "1px",
        span(fontWeight := ("700"), fontSize := "14px", color := ink, i18n.t("cart-total-gross")),
        span(
          cls := "mp-small",
          i18n.t("cart-excl-vat-summary", Map("amount" -> formatMoney(cart.netTotal, cart.currency, lang)))
        )
      ),
      span(fontWeight := ("800"), fontSize := "20px", color := ink, formatMoney(cart.grossTotal, cart.currency, lang))
    )
end CartDrawer
