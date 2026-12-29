package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.{Button as _, *, given}
import zio.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.form.{FormField, Rule}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.shared.components.{LineSpecFormat, ProductionNoteEditor}

/** Slide-over Shopping Cart Drawer with copy steppers, promo code input + quick demo chips, and live totals. */
object CartDrawer:

  private val demoPromoCodes: List[String] = List("SAVE10", "FREESHIP", "FLAT100", "VIP25", "ONEUSE")

  def render(state: StorefrontState): UI = render(state, FormField.text("cart-promo", Rule.text))

  def render(state: StorefrontState, promo: FormField[String, String]): UI =
    given i18n: AppI18n[Language] = state.i18n
    val hasLines                  = state.cart.mapDistinct(_.exists(_.lines.nonEmpty))
    val confirm                   = ConfirmDialog.Handle()
    UI.fragment(
      Drawer("cart", i18n.t("cart-title"), state.cartDrawerOpen)(
        _.icon := Icon.Cart,
        _.bottomOnPhone,
        _.body(hasLines.render(if _ then lines(state, promo, confirm) else empty(state))),
        _.footer(hasLines.render(if _ then checkout(state) else UI.empty))
      ),
      confirm.render
    )

  private def empty(state: StorefrontState)(using i18n: AppI18n[Language]): UI =
    UI.fragment(
      EmptyState(Icon.Cart, i18n.t("cart-empty-title"))(
        _.compact,
        _.text <-- i18n.t("cart-empty-desc"),
        _.action(
          Button(i18n.t("cart-browse-cta"))(
            _.primary,
            onClick.run(state.cartDrawerOpen.set(false) *> state.openCatalog)
          )
        )
      ),
      cartError(state)
    )

  /** The parts follow the cart one by one, so a price does not reset the promo field. */
  private def withCart(state: StorefrontState)(build: (CartView, Language) => UI): UI =
    state.cart.combineLatest(state.i18n.language).render {
      case (Some(cart), lang) => build(cart, lang)
      case (None, _)          => UI.empty
    }

  private def lines(state: StorefrontState, promo: FormField[String, String], confirm: ConfirmDialog.Handle)(using
      i18n: AppI18n[Language]
  ): UI =
    UI.fragment(
      withCart(state)((cart, lang) => div(cls := "mp-stack-sm", cart.lines.map(cartLine(state, cart, _, lang)))),
      promoSection(state, promo),
      cartError(state),
      withCart(state)(totals),
      // Away from the checkout button.
      Button(i18n.t("cart-clear"))(
        _.ghost,
        _.small,
        _.fullWidth,
        _.icon := Icon.Trash,
        onClick.run(confirm.open(clearConfirmation(state)))
      )
    )

  private def clearConfirmation(state: StorefrontState)(using i18n: AppI18n[Language]): ConfirmDialog.Config =
    ConfirmDialog.Config(
      title = i18n.t("cart-clear-title"),
      message = i18n.t("cart-clear-message"),
      confirmLabel = i18n.t("cart-clear"),
      cancelLabel = i18n.t("cart-clear-cancel"),
      tone = ButtonTone.Danger,
      onConfirm = _ => state.clearCart
    )

  private def checkout(state: StorefrontState)(using i18n: AppI18n[Language]): UI =
    div(
      cls := "mp-cart-checkout",
      withCart(state)(grandTotal),
      Button(i18n.t("cart-checkout-cta"))(_.primary, _.large, _.fullWidth, onClick.run(state.startCartCheckout))
    )

  private def cartError(state: StorefrontState)(using AppI18n[Language]): UI =
    state.cartError.render(_.fold(UI.empty)(message => Alert(Tone.Danger, message)(_.announced)))

  private def cartLine(state: StorefrontState, cart: CartView, line: CartLine, lang: Language): UI =
    val firstComp = line.product.components.head
    Card(
      _.section,
      _.title(line.product.categoryName(lang)),
      _.subtitle(
        s"${firstComp.materialName(lang)} · ${formatDimension(firstComp.finishedSize)} · ${line.runQuantity.value} pcs"
      ),
      _.actions(
        Button(state.i18n.t("cart-remove"))(
          _.ghost,
          _.extraSmall,
          _.icon := Icon.Trash,
          onClick.run(state.removeCartLine(line.lineId))
        )
      )
    )(
      div(cls := "mp-cart-line-spec", cls := "mp-small", LineSpecFormat.lineSummary(line.product, lang)),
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
        flexWrap   := "wrap",
        alignItems := "center",
        gap        := "6px",
        Badge(speedLabel(line.speed, lang))(_.tone := Tone.Info),
        firstComp.inkNotation.map(ink => Badge(ink)()).getOrElse(UI.empty),
        line.totalWeightGrams.map(w => Badge(formatWeight(w))()).getOrElse(UI.empty),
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
            // The last set goes only with the Remove button: a step too many must not lose the line and its artwork.
            _.disabled := line.copies.value <= 1,
            onClick.run(stepCopies(state, line, -1))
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
            onClick.run(stepCopies(state, line, 1))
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

  private def stepCopies(state: StorefrontState, line: CartLine, by: Int): UIO[Unit] =
    ZIO.foreachDiscard(Quantity(line.copies.value + by).toOption)(state.updateCartLineCopies(line.lineId, _))

  private def promoSection(state: StorefrontState, promo: FormField[String, String])(using
      i18n: AppI18n[Language]
  ): UI =
    def applyCode(code: String): UIO[Unit] = state.applyCartPromo(code).flatMap(ZIO.foreachDiscard(_)(promo.fail))
    val applyTyped                         = promo.get.flatMap(applyCode)
    val applied                            =
      state.cart.mapDistinct(_.flatMap(cart => cart.appliedPromo.map(_ -> cart.currency)))
    Card(_.section)(
      applied.render {
        case Some((code, currency)) =>
          appliedPromo(code, currency)(onClick.run(state.removeCartPromo))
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
                Button(code)(_.extraSmall, onClick.run(ZIO.succeed(promo.edit(code)) *> applyCode(code)))
              }*)
            )
          )
      }
    )

  /** A promo code in use, with what it brings and a button to remove it. Also shown at the checkout. */
  private[storefront] def appliedPromo(promo: AppliedPromoSnapshot, currency: Currency)(
      remove: KitMod[Button.Options]*
  )(using i18n: AppI18n[Language]): UI =
    val look: Seq[KitMod[Button.Options]] = Seq(_.ghost, _.small)
    UI.fragment(
      span(cls := "mp-label", i18n.t("cart-promo-label")),
      Alert(Tone.Success, promo.code.value)(
        _.text <-- i18n.language.flatMapSwitch { lang =>
          if promo.freeDelivery then i18n.t("cart-promo-free-shipping")
          else Val(s"−${formatMoney(promo.discountNet, currency, lang)}")
        },
        _.action(Button(i18n.t("cart-promo-remove"))((look ++ remove)*))
      )
    )

  private def totals(cart: CartView, lang: Language)(using i18n: AppI18n[Language]): UI =
    Card(_.section)(
      Facts(_.inline)(
        Fact(i18n.t("cart-subtotal-net"))(formatMoney(cart.linesNetTotal, cart.currency, lang)),
        if cart.promoDiscountNet.value > BigDecimal(0) then
          Fact(i18n.t("cart-promo-discount"))(
            span(color := emeraldInk, s"−${formatMoney(cart.promoDiscountNet, cart.currency, lang)}")
          )
        else UI.empty,
        Fact(i18n.t("cart-tax"))(formatMoney(cart.taxTotal, cart.currency, lang))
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
