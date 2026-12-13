package mpbuilder.ui.storefront

import kyo.*
import mpbuilder.ui.shared.KyoOps.*
import kyo.UI.*
import kyo.Style.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.Icons
import mpbuilder.ui.shared.components.{LineSpecFormat, ProductionNoteEditor}
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Slide-over Shopping Cart Drawer with copy steppers, promo code input + quick demo chips, and live totals. */
object CartDrawer:

  private val demoPromoCodes: List[String] = List("SAVE10", "FREESHIP", "FLAT100", "VIP25", "ONEUSE")

  def render(state: StorefrontState): UI < Async =
    for promoInput <- Signal.initRef("")
    yield
      val contentSignal =
        state.cart
          .combineLatest(state.cartError)
          .combineLatest(state.i18n.language)

      UI.when(state.cartDrawerOpen)(
        div
          .cssClass("mp-backdrop mp-cart-backdrop")
          .onClickSelf(state.cartDrawerOpen.set(false))(
            div
              .cssClass("mp-drawer")
              .role("dialog")
              .aria("modal", "true")(
                div.cssClass("mp-drawer-grabber").aria("hidden", "true"),
                // Pinned Drawer Header
                div.cssClass("mp-drawer-header")(
                  div.style(rowSm)(
                    span.style(Style.row.color(brand))(Icons(Icons.Icon.Cart, 20)),
                    h2(state.i18n.t("cart-title")).style(sectionTitle.margin(0.px))
                  ),
                  button
                    .cssClass("mp-icon-btn mp-icon-btn-sm")
                    .aria("label", "Close")
                    .onClick(state.cartDrawerOpen.set(false))(Icons(Icons.Icon.Close, 17))
                ),

                // Scrollable Body + Pinned Footer
                contentSignal.render { case ((cartOpt, errOpt), lang) =>
                  cartOpt match
                    case Some(cart) if cart.lines.nonEmpty =>
                      renderNonEmptyCart(state, cart, errOpt, promoInput, lang)
                    case _ =>
                      div.cssClass("mp-drawer-body")(
                        div.style(
                          Style.column
                            .align(Alignment.center)
                            .textAlign(TextAlign.center)
                            .gap(10.px)
                            .padding(40.px, 12.px)
                        )(
                          h3(state.i18n.t("cart-empty-title")).style(Style.margin(0.px).fontSize(17.px).color(ink)),
                          p(state.i18n.t("cart-empty-desc")).style(mutedText.margin(0.px)),
                          button
                            .cssClass("mp-btn mp-btn-primary")
                            .onClick(state.cartDrawerOpen.set(false).andThen(state.openCatalog))(
                              state.i18n.t("cart-browse-cta")
                            )
                        )
                      )
                }
              )
          )
      )

  private def renderNonEmptyCart(
      state: StorefrontState,
      cart: CartView,
      errOpt: Option[String],
      promoInput: SignalRef[String],
      lang: Language
  ): UI =
    val cur = cart.currency

    UI.fragment(
      div.cssClass("mp-drawer-body")(
        // Cart Lines
        div.style(Style.column.gap(10.px))(
          cart.lines.map { line =>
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
                button
                  .cssClass("mp-btn mp-btn-ghost mp-btn-sm")
                  .style(Style.color(roseInk).padding(4.px, 8.px))
                  .onClick(state.removeCartLine(line.lineId))(state.i18n.t("cart-remove"))
              ),
              div.cssClass("mp-cart-line-actions")(
                button
                  .cssClass("mp-btn mp-btn-ghost mp-btn-sm mp-cart-line-edit")
                  .onClick(state.editCartLine(line.lineId))(
                    Icons(Icons.Icon.Pencil, 14),
                    span(state.i18n.t("cart-edit"))
                  ),
                button
                  .cssClass("mp-btn mp-btn-ghost mp-btn-sm mp-cart-line-copy")
                  .onClick(state.copyCartLine(line.lineId))(Icons(Icons.Icon.Copy, 14), span(state.i18n.t("cart-copy")))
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
                  button
                    .cssClass("mp-btn mp-btn-secondary mp-btn-sm")
                    .style(Style.padding(2.px, 9.px))
                    .onClick(state.updateCartLineCopies(line.lineId, line.copies.value - 1))("−"),
                  span(line.copies.value.toString).style(
                    Style.fontWeight(FontWeight.w700).fontSize(14.px).minWidth(20.px).textAlign(TextAlign.center)
                  ),
                  button
                    .cssClass("mp-btn mp-btn-secondary mp-btn-sm")
                    .style(Style.padding(2.px, 9.px))
                    .onClick(state.updateCartLineCopies(line.lineId, line.copies.value + 1))("+")
                ),
                span(formatMoney(line.lineGrossTotal, cur, lang))
                  .style(Style.fontWeight(FontWeight.w800).fontSize(15.px).color(ink))
              ),
              // Changed only by editing the whole line (Edit above), like every other part of it
              line.productionNote.map(ProductionNoteEditor.readOnly(_, state.i18n)).getOrElse(UI.empty)
            )
          }*
        ),

        // Promo Code Section
        div.style(Style.column.gap(8.px).padding(14.px).rounded(12.px).border(1.px, Palette.border))(
          label.style(labelStyle)(state.i18n.t("cart-promo-label")),
          cart.appliedPromo match
            case Some(promo) =>
              div.style(rowBetween.padding(8.px, 10.px).rounded(8.px).bg(emeraldSoft).border(1.px, emeraldBorder))(
                div.style(Style.row.gap(6.px).align(Alignment.center))(
                  badge(promo.code.value, BadgeTone.Emerald),
                  span(
                    if promo.freeDelivery then (if lang == Language.Cs then "Doprava zdarma" else "Free Shipping")
                    else s"−${formatMoney(promo.discountNet, cur, lang)}"
                  ).style(Style.fontSize(13.px).fontWeight(FontWeight.w700).color(emeraldInk))
                ),
                button
                  .cssClass("mp-btn mp-btn-ghost mp-btn-sm")
                  .onClick(state.removeCartPromo)(state.i18n.t("cart-promo-remove"))
              )
            case None =>
              div.style(Style.column.gap(8.px))(
                div.style(Style.row.gap(8.px))(
                  input
                    .cssClass("mp-input")
                    .style(Style.flexGrow(1.0))
                    .value(promoInput)
                    .placeholder("SAVE10, FREESHIP..."),
                  button
                    .cssClass("mp-btn mp-btn-secondary")
                    .onClick(promoInput.get.flatMap(state.applyCartPromo))(state.i18n.t("cart-promo-apply"))
                ),
                div.style(Style.row.flexWrap(FlexWrap.wrap).gap(6.px).align(Alignment.center))(
                  span(state.i18n.t("cart-promo-try")).style(smallText),
                  UI.fragment(
                    demoPromoCodes.map { code =>
                      button
                        .cssClass("mp-pill")
                        .style(Style.padding(3.px, 9.px).fontSize(11.px))
                        .onClick(promoInput.set(code).andThen(state.applyCartPromo(code)))(code)
                    }*
                  )
                )
              ),
          errOpt
            .map(msg => div.style(Style.fontSize(12.px).color(roseInk).fontWeight(FontWeight.w600))(msg))
            .getOrElse(UI.empty)
        ),

        // Totals Breakdown (itemized details in scrollable body)
        div
          .cssClass("mp-num")
          .style(Style.column.gap(6.px).padding(14.px).rounded(12.px).bg(surfaceAlt).border(1.px, Palette.border))(
            div.style(rowBetween.fontSize(13.px))(
              span(state.i18n.t("cart-subtotal-net")).style(Style.color(inkSecondary)),
              span(formatMoney(cart.linesNetTotal, cur, lang)).style(Style.fontWeight(FontWeight.w600))
            ),
            if cart.promoDiscountNet.value > BigDecimal(0) then
              div.style(rowBetween.fontSize(13.px))(
                span(state.i18n.t("cart-promo-discount")).style(Style.color(emeraldInk)),
                span(s"−${formatMoney(cart.promoDiscountNet, cur, lang)}")
                  .style(Style.fontWeight(FontWeight.w700).color(emeraldInk))
              )
            else UI.empty,
            div.style(rowBetween.fontSize(13.px))(
              span(state.i18n.t("cart-tax")).style(Style.color(inkSecondary)),
              span(formatMoney(cart.taxTotal, cur, lang))
            )
          ),

        // Clear Cart (kept at bottom of scrollable body, away from the pinned Checkout CTA)
        button
          .cssClass("mp-btn mp-btn-ghost mp-btn-sm")
          .style(Style.width(100.pct).color(roseInk))
          .onClick(state.clearCart)(state.i18n.t("cart-clear"))
      ),

      // Pinned Footer: Live Gross Total + Proceed to Checkout CTA
      div.cssClass("mp-drawer-footer")(
        div
          .cssClass("mp-num")
          .style(rowBetween)(
            div.style(Style.column.gap(1.px))(
              span(state.i18n.t("cart-total-gross"))
                .style(Style.fontWeight(FontWeight.w700).fontSize(14.px).color(ink)),
              span(state.i18n.t("cart-excl-vat-summary", Dict("amount" -> formatMoney(cart.netTotal, cur, lang))))
                .style(smallText)
            ),
            span(formatMoney(cart.grossTotal, cur, lang))
              .style(Style.fontWeight(FontWeight.w800).fontSize(20.px).color(ink))
          ),
        button
          .cssClass("mp-btn mp-btn-primary mp-btn-lg mp-drawer-cta")
          .onClick(state.startCartCheckout)(state.i18n.t("cart-checkout-cta"))
      )
    )
