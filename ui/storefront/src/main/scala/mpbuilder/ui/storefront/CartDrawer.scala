package mpbuilder.ui.storefront

import kyo.*
import kyo.UI.*
import kyo.Style.{Prop as _, *}
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.SignalOps.{mapDistinct, prompt}
import mpbuilder.ui.kit.form.{FormField, Rule}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.shared.components.{LineSpecFormat, ProductionNoteEditor}

/** Slide-over Shopping Cart Drawer with copy steppers, promo code input + quick demo chips, and live totals. */
object CartDrawer:

  private val demoPromoCodes: List[String] = List("SAVE10", "FREESHIP", "FLAT100", "VIP25", "ONEUSE")

  def render(state: StorefrontState): UI < Async =
    FormField.text("cart-promo", Rule.text).map(render(state, _))

  def render(state: StorefrontState, promo: FormField[String, String]): UI =
    given i18n: AppI18n[Language] = state.i18n
    val close                     = state.cartDrawerOpen.set(false)
    UI.when(state.cartDrawerOpen)(
      div
        .cssClass("mp-backdrop mp-cart-backdrop")
        .onClickSelf(close)(
          div
            .cssClass("mp-drawer")
            .role("dialog")
            .aria("modal", "true")(
              div.cssClass("mp-drawer-grabber").aria("hidden", "true"),
              // Pinned Drawer Header
              div.cssClass("mp-drawer-header")(
                div.style(rowSm)(
                  span.style(Style.row.color(brand))(Icons(Icon.Cart, 20)),
                  h2(i18n.t("cart-title")).style(sectionTitle.margin(0.px))
                ),
                IconButton(Icon.Close, i18n.t("action-close")).small.onClick(close).ui
              ),
              state.cart.mapDistinct(_.exists(_.lines.nonEmpty)).render { hasLines =>
                if hasLines then filledCart(state, promo): UI else emptyCart(state): UI
              }
            )
        )
    )

  private def emptyCart(state: StorefrontState)(using i18n: AppI18n[Language]): UI =
    div.cssClass("mp-drawer-body")(
      div.style(
        Style.column
          .align(Alignment.center)
          .textAlign(TextAlign.center)
          .gap(10.px)
          .padding(40.px, 12.px)
      )(
        h3(i18n.t("cart-empty-title")).style(Style.margin(0.px).fontSize(17.px).color(ink)),
        p(i18n.t("cart-empty-desc")).style(mutedText.margin(0.px)),
        Button(i18n.t("cart-browse-cta")).primary
          .onClick(state.cartDrawerOpen.set(false).andThen(state.openCatalog))
          .ui,
        cartError(state)
      )
    )

  /** Scrollable Body + Pinned Footer. The parts follow the cart one by one, so a price does not reset the promo field. */
  private def filledCart(state: StorefrontState, promo: FormField[String, String])(using
      i18n: AppI18n[Language]
  ): UI =
    def withCart(build: (CartView, Language) => UI): UI =
      state.cart.combineLatest(i18n.language).prompt.render {
        case (Some(cart), lang) => build(cart, lang)
        case (None, _)          => UI.empty
      }
    UI.fragment(
      div.cssClass("mp-drawer-body")(
        withCart((cart, lang) =>
          div.style(Style.column.gap(10.px))(cart.lines.map(line => cartLine(state, cart, line, lang))*)
        ),
        promoSection(state, promo),
        cartError(state),
        withCart(totals),
        // Clear Cart (kept at bottom of scrollable body, away from the pinned Checkout CTA)
        Button(i18n.t("cart-clear")).ghost.small.fullWidth.icon(Icon.Trash).onClick(state.clearCart).ui
      ),
      // Pinned Footer: Live Gross Total + Proceed to Checkout CTA
      div.cssClass("mp-drawer-footer")(
        withCart(grandTotal),
        Button(i18n.t("cart-checkout-cta")).primary.large.fullWidth
          .layout("mp-drawer-cta")
          .onClick(state.startCartCheckout)
          .ui
      )
    )

  private def cartError(state: StorefrontState): UI =
    state.cartError.render {
      case Some(message) =>
        div.role("alert").style(Style.fontSize(12.px).color(roseInk).fontWeight(FontWeight.w600))(message): UI
      case None => UI.empty: UI
    }

  private def cartLine(state: StorefrontState, cart: CartView, line: CartLine, lang: Language): UI =
    val firstComp = line.product.components.head
    div.style(Style.column.gap(8.px).padding(14.px).rounded(12.px).border(1.px, Palette.border).bg(surfaceAlt))(
      div.style(rowBetween)(
        div.style(Style.column.gap(2.px))(
          div.style(Style.fontWeight(FontWeight.w700).fontSize(14.px).color(ink))(
            line.product.categoryName(lang)
          ),
          div.style(smallText)(
            s"${firstComp.materialName(lang)} · ${formatDimension(firstComp.finishedSize)} · ${line.runQuantity.value} pcs"
          ),
          div.cssClass("mp-cart-line-spec").style(smallText)(LineSpecFormat.lineSummary(line.product, lang))
        ),
        Button(state.i18n.t("cart-remove")).ghost.extraSmall
          .icon(Icon.Trash)
          .onClick(state.removeCartLine(line.lineId))
          .ui
      ),
      div.cssClass("mp-cart-line-actions")(
        Button(state.i18n.t("cart-edit")).ghost.small
          .icon(Icon.Pencil)
          .onClick(state.editCartLine(line.lineId))
          .ui,
        Button(state.i18n.t("cart-copy")).ghost.small
          .icon(Icon.Copy)
          .onClick(state.copyCartLine(line.lineId))
          .ui
      ),
      div.style(Style.row.flexWrap(FlexWrap.wrap).gap(6.px))(
        badge(speedLabel(line.speed, lang), BadgeTone.Brand),
        firstComp.inkNotation.map(ink => badge(ink, BadgeTone.Neutral)).getOrElse(UI.empty),
        line.totalWeightGrams.map(w => badge(formatWeight(w), BadgeTone.Neutral)).getOrElse(UI.empty),
        CartLineArtwork.render(state, line, Some(state.editCartLine(line.lineId)))
      ),
      div.style(rowBetween)(
        div.style(Style.row.align(Alignment.center).gap(6.px))(
          span(state.i18n.t("cart-copies")).style(smallText),
          IconButton(Icon.Minus, state.i18n.t("cart-copies-fewer")).outlined.small
            .onClick(state.updateCartLineCopies(line.lineId, line.copies.value - 1))
            .ui,
          span(line.copies.value.toString).style(
            Style.fontWeight(FontWeight.w700).fontSize(14.px).minWidth(20.px).textAlign(TextAlign.center)
          ),
          IconButton(Icon.Plus, state.i18n.t("cart-copies-more")).outlined.small
            .onClick(state.updateCartLineCopies(line.lineId, line.copies.value + 1))
            .ui
        ),
        span(formatMoney(line.lineGrossTotal, cart.currency, lang))
          .style(Style.fontWeight(FontWeight.w800).fontSize(15.px).color(ink))
      ),
      // Changed only by editing the whole line (Edit above), like every other part of it
      line.productionNote.map(ProductionNoteEditor.readOnly(_, state.i18n)).getOrElse(UI.empty)
    )

  private def promoSection(state: StorefrontState, promo: FormField[String, String])(using
      i18n: AppI18n[Language]
  ): UI =
    // Not awaited: the server decides whether the code is valid.
    def applyCode(code: String): Unit < Sync =
      state.loaders.spawn(state.applyCartPromo(code).map(_.fold(Kyo.unit)(promo.fail)))
    div.style(Style.column.gap(8.px).padding(14.px).rounded(12.px).border(1.px, Palette.border))(
      state.cart
        .mapDistinct(_.flatMap(cart => cart.appliedPromo.map(_ -> cart.currency)))
        .combineLatest(i18n.language)
        .prompt
        .render {
          case (Some((applied, currency)), lang) =>
            UI.fragment(
              span(i18n.t("cart-promo-label")).style(labelStyle),
              div.style(rowBetween.padding(8.px, 10.px).rounded(8.px).bg(emeraldSoft).border(1.px, emeraldBorder))(
                div.style(Style.row.gap(6.px).align(Alignment.center))(
                  badge(applied.code.value, BadgeTone.Emerald),
                  span(
                    if applied.freeDelivery then (if lang == Language.Cs then "Doprava zdarma" else "Free Shipping")
                    else s"−${formatMoney(applied.discountNet, currency, lang)}"
                  ).style(Style.fontSize(13.px).fontWeight(FontWeight.w700).color(emeraldInk))
                ),
                Button(i18n.t("cart-promo-remove")).ghost.small.onClick(state.removeCartPromo).ui
              )
            )
          case (None, _) =>
            UI.fragment(
              TextField(promo, i18n.t("cart-promo-label"))
                .placeholder(i18n.t("cart-promo-placeholder"))
                .compact
                .onEnter(promo.raw.get.map(applyCode))
                .action(
                  Button(i18n.t("cart-promo-apply")).ghost.extraSmall.onClick(promo.raw.get.map(applyCode)).ui
                )
                .ui,
              div.style(Style.row.flexWrap(FlexWrap.wrap).gap(6.px).align(Alignment.center))(
                span(i18n.t("cart-promo-try")).style(smallText),
                UI.fragment(
                  demoPromoCodes.map { code =>
                    button
                      .cssClass("mp-pill")
                      .style(Style.padding(3.px, 9.px).fontSize(11.px))
                      .onClick(promo.edit(code).andThen(applyCode(code)))(code)
                  }*
                )
              )
            )
        }
    )

  /** Itemized totals in the scrollable body. */
  private def totals(cart: CartView, lang: Language)(using i18n: AppI18n[Language]): UI =
    div
      .cssClass("mp-num")
      .style(Style.column.gap(6.px).padding(14.px).rounded(12.px).bg(surfaceAlt).border(1.px, Palette.border))(
        div.style(rowBetween.fontSize(13.px))(
          span(i18n.t("cart-subtotal-net")).style(Style.color(inkSecondary)),
          span(formatMoney(cart.linesNetTotal, cart.currency, lang)).style(Style.fontWeight(FontWeight.w600))
        ),
        if cart.promoDiscountNet.value > BigDecimal(0) then
          div.style(rowBetween.fontSize(13.px))(
            span(i18n.t("cart-promo-discount")).style(Style.color(emeraldInk)),
            span(s"−${formatMoney(cart.promoDiscountNet, cart.currency, lang)}")
              .style(Style.fontWeight(FontWeight.w700).color(emeraldInk))
          )
        else UI.empty,
        div.style(rowBetween.fontSize(13.px))(
          span(i18n.t("cart-tax")).style(Style.color(inkSecondary)),
          span(formatMoney(cart.taxTotal, cart.currency, lang))
        )
      )

  private def grandTotal(cart: CartView, lang: Language)(using i18n: AppI18n[Language]): UI =
    div
      .cssClass("mp-num")
      .style(rowBetween)(
        div.style(Style.column.gap(1.px))(
          span(i18n.t("cart-total-gross"))
            .style(Style.fontWeight(FontWeight.w700).fontSize(14.px).color(ink)),
          span(i18n.t("cart-excl-vat-summary", Dict("amount" -> formatMoney(cart.netTotal, cart.currency, lang))))
            .style(smallText)
        ),
        span(formatMoney(cart.grossTotal, cart.currency, lang))
          .style(Style.fontWeight(FontWeight.w800).fontSize(20.px).color(ink))
      )
end CartDrawer
