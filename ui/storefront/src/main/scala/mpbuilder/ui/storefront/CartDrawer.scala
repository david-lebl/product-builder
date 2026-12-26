package mpbuilder.ui.storefront

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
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

  def render(state: StorefrontState): IO[UI] =
    for promoInput <- Ref.init("")
    yield
      val contentSignal =
        state.cart
          .combineLatest(state.cartError)
          .combineLatest(state.i18n.language)

      UI.when(state.cartDrawerOpen)(
        div(
          cls := "mp-backdrop mp-cart-backdrop",
          onClickSelf.run(state.cartDrawerOpen.set(false)),
          div(
            cls               := "mp-drawer",
            role              := "dialog",
            ariaAttr("modal") := "true",
            div(cls := "mp-drawer-grabber", aria.hidden := true), // Pinned Drawer Header
            div(
              cls := "mp-drawer-header",
              div(
                cls := "mp-row-sm",
                span(flexDirection.row, color := brand, Icons(Icons.Icon.Cart, 20)),
                h2(cls                        := "mp-section-title", margin := "0px", state.i18n.t("cart-title"))
              ),
              button(
                cls        := "mp-icon-btn mp-icon-btn-sm",
                aria.label := "Close",
                onClick.run(state.cartDrawerOpen.set(false)),
                Icons(Icons.Icon.Close, 17)
              )
            ), // Scrollable Body + Pinned Footer
            contentSignal.render { case ((cartOpt, errOpt), lang) =>
              cartOpt match
                case Some(cart) if cart.lines.nonEmpty =>
                  renderNonEmptyCart(state, cart, errOpt, promoInput, lang)
                case _ =>
                  div(
                    cls := "mp-drawer-body",
                    div(
                      flexDirection.column,
                      alignItems := "center",
                      textAlign  := "center",
                      gap        := "10px",
                      padding    := "40px 12px",
                      h3(margin := "0px", fontSize    := "17px", color := ink, state.i18n.t("cart-empty-title")),
                      p(cls     := "mp-muted", margin := "0px", state.i18n.t("cart-empty-desc")),
                      button(
                        cls := "mp-btn mp-btn-primary",
                        onClick.run(state.cartDrawerOpen.set(false).flatMap(_ => state.openCatalog)),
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
      promoInput: Ref[String],
      lang: Language
  ): UI =
    val cur = cart.currency

    UI.fragment(
      div(
        cls := "mp-drawer-body", // Cart Lines
        div(
          flexDirection.column,
          gap := "10px",
          cart.lines.map { line =>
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
                button(
                  cls     := "mp-btn mp-btn-ghost mp-btn-sm",
                  color   := roseInk,
                  padding := "4px 8px",
                  onClick.run(state.removeCartLine(line.lineId)),
                  state.i18n.t("cart-remove")
                )
              ),
              div(
                cls := "mp-cart-line-actions",
                button(
                  cls := "mp-btn mp-btn-ghost mp-btn-sm mp-cart-line-edit",
                  onClick.run(state.editCartLine(line.lineId)),
                  Icons(Icons.Icon.Pencil, 14),
                  span(state.i18n.t("cart-edit"))
                ),
                button(
                  cls := "mp-btn mp-btn-ghost mp-btn-sm mp-cart-line-copy",
                  onClick.run(state.copyCartLine(line.lineId)),
                  Icons(Icons.Icon.Copy, 14),
                  span(state.i18n.t("cart-copy"))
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
                  button(
                    cls     := "mp-btn mp-btn-secondary mp-btn-sm",
                    padding := "2px 9px",
                    onClick.run(state.updateCartLineCopies(line.lineId, line.copies.value - 1)),
                    "−"
                  ),
                  span(
                    fontWeight := ("700"),
                    fontSize   := "14px",
                    minWidth   := "20px",
                    textAlign  := "center",
                    line.copies.value.toString
                  ),
                  button(
                    cls     := "mp-btn mp-btn-secondary mp-btn-sm",
                    padding := "2px 9px",
                    onClick.run(state.updateCartLineCopies(line.lineId, line.copies.value + 1)),
                    "+"
                  )
                ),
                span(
                  fontWeight := ("800"),
                  fontSize   := "15px",
                  color      := ink,
                  formatMoney(line.lineGrossTotal, cur, lang)
                )
              ), // Changed only by editing the whole line (Edit above), like every other part of it
              line.productionNote.map(ProductionNoteEditor.readOnly(_, state.i18n)).getOrElse(UI.empty)
            )
          }
        ), // Promo Code Section
        div(
          flexDirection.column,
          gap          := "8px",
          padding      := "14px",
          borderRadius := "12px",
          border       := s"1px solid ${Palette.borderDefault}",
          label(cls := "mp-label", state.i18n.t("cart-promo-label")),
          (cart.appliedPromo match
            case Some(promo) =>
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
                  badge(promo.code.value, BadgeTone.Emerald),
                  span(
                    fontSize   := "13px",
                    fontWeight := ("700"),
                    color      := emeraldInk,
                    if promo.freeDelivery then (if lang == Language.Cs then "Doprava zdarma" else "Free Shipping")
                    else s"−${formatMoney(promo.discountNet, cur, lang)}"
                  )
                ),
                button(
                  cls := "mp-btn mp-btn-ghost mp-btn-sm",
                  onClick.run(state.removeCartPromo),
                  state.i18n.t("cart-promo-remove")
                )
              )
            case None =>
              div(
                flexDirection.column,
                gap := "8px",
                div(
                  flexDirection.row,
                  gap := "8px",
                  input(
                    cls      := "mp-input",
                    flexGrow := "1",
                    bindValue(promoInput),
                    placeholder.bind("SAVE10, FREESHIP...")
                  ),
                  button(
                    cls := "mp-btn mp-btn-secondary",
                    onClick.run(promoInput.get.flatMap(state.applyCartPromo)),
                    state.i18n.t("cart-promo-apply")
                  )
                ),
                div(
                  flexDirection.row,
                  flexWrap   := "wrap",
                  gap        := "6px",
                  alignItems := "center",
                  span(cls := "mp-small", state.i18n.t("cart-promo-try")),
                  UI.fragment(
                    demoPromoCodes.map { code =>
                      button(
                        cls      := "mp-pill",
                        padding  := "3px 9px",
                        fontSize := "11px",
                        onClick.run(promoInput.set(code).flatMap(_ => state.applyCartPromo(code))),
                        code
                      )
                    }*
                  )
                )
              )
          ),
          errOpt
            .map(msg => div(fontSize := "12px", color := roseInk, fontWeight := ("600"), msg))
            .getOrElse(UI.empty)
        ), // Totals Breakdown (itemized details in scrollable body)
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
            span(color      := inkSecondary, state.i18n.t("cart-subtotal-net")),
            span(fontWeight := ("600"), formatMoney(cart.linesNetTotal, cur, lang))
          ),
          if cart.promoDiscountNet.value > BigDecimal(0) then
            div(
              cls      := "mp-row-between",
              fontSize := "13px",
              span(color      := emeraldInk, state.i18n.t("cart-promo-discount")),
              span(fontWeight := ("700"), color := emeraldInk, s"−${formatMoney(cart.promoDiscountNet, cur, lang)}")
            )
          else UI.empty,
          div(
            cls      := "mp-row-between",
            fontSize := "13px",
            span(color := inkSecondary, state.i18n.t("cart-tax")),
            span(formatMoney(cart.taxTotal, cur, lang))
          )
        ), // Clear Cart (kept at bottom of scrollable body, away from the pinned Checkout CTA)
        button(
          cls   := "mp-btn mp-btn-ghost mp-btn-sm",
          width := "100%",
          color := roseInk,
          onClick.run(state.clearCart),
          state.i18n.t("cart-clear")
        )
      ),

      // Pinned Footer: Live Gross Total + Proceed to Checkout CTA
      div(
        cls := "mp-drawer-footer",
        div(
          cls := "mp-num",
          cls := "mp-row-between",
          div(
            flexDirection.column,
            gap := "1px",
            span(fontWeight := ("700"), fontSize := "14px", color := ink, state.i18n.t("cart-total-gross")),
            span(
              cls := "mp-small",
              state.i18n.t("cart-excl-vat-summary", Map("amount" -> formatMoney(cart.netTotal, cur, lang)))
            )
          ),
          span(fontWeight := ("800"), fontSize := "20px", color := ink, formatMoney(cart.grossTotal, cur, lang))
        ),
        button(
          cls := "mp-btn mp-btn-primary mp-btn-lg mp-btn-full mp-drawer-cta",
          onClick.run(state.startCartCheckout),
          state.i18n.t("cart-checkout-cta")
        )
      )
    )
