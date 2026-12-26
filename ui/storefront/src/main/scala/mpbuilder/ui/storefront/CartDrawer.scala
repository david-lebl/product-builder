package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.dsl.{combineLatest, mapDistinct}
import mpbuilder.ui.kit.reactive.*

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

  def render(state: StorefrontState): Node = {
    val promoInput    = VarRef("")
    val contentSignal =
      state.cart
        .combineLatest(state.cartError)
        .combineLatest(state.i18n.language)

    div(
      display.contents,
      child <-- state.cartDrawerOpen.map(if _ then
        div(
          cls := "mp-backdrop mp-cart-backdrop",
          onClick.filter(e => e.target == e.currentTarget).run(state.cartDrawerOpen.set(false)),
          div(
            cls                := "mp-drawer",
            role               := "dialog",
            attr("aria-modal") := "true",
            div(cls := "mp-drawer-grabber", aria.hidden := true),
            // Pinned Drawer Header
            div(
              cls := "mp-drawer-header",
              div(
                rowSm,
                span(flexDirection.row, color := brand, Icons(Icons.Icon.Cart, 20)),
                h2(sectionTitle, margin       := "0", child.text <-- state.i18n.t("cart-title"))
              ),
              button(
                cls        := "mp-icon-btn mp-icon-btn-sm",
                aria.label := "Close",
                onClick.run(state.cartDrawerOpen.set(false)),
                Icons(Icons.Icon.Close, 17)
              )
            ),

            // Scrollable Body + Pinned Footer
            child <-- contentSignal.map({ case ((cartOpt, errOpt), lang) =>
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
                      h3(
                        margin   := "0",
                        fontSize := "17px",
                        color    := ink,
                        child.text <-- state.i18n.t("cart-empty-title")
                      ),
                      p(mutedText, margin := "0", child.text <-- state.i18n.t("cart-empty-desc")),
                      button(
                        cls := "mp-btn mp-btn-primary",
                        onClick.run(state.cartDrawerOpen.set(false) *> state.openCatalog),
                        child.text <-- state.i18n.t("cart-browse-cta")
                      )
                    )
                  )
            })
          )
        )
      else emptyNode)
    )
  }

  private def renderNonEmptyCart(
      state: StorefrontState,
      cart: CartView,
      errOpt: Option[String],
      promoInput: VarRef[String],
      lang: Language
  ): Node =
    val cur = cart.currency

    div(
      display.contents,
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
              border          := s"1px solid ${Palette.edge}",
              backgroundColor := surfaceAlt,
              div(
                rowBetween,
                div(
                  flexDirection.column,
                  gap := "2px",
                  div(fontWeight := "700", fontSize := "14px", color := ink, line.product.categoryName(lang)),
                  div(
                    smallText,
                    s"${firstComp.materialName(lang)} · ${formatDimension(firstComp.finishedSize)} · ${line.runQuantity.value} pcs"
                  ),
                  div(cls := "mp-cart-line-spec", smallText, LineSpecFormat.lineSummary(line.product, lang))
                ),
                button(
                  cls     := "mp-btn mp-btn-ghost mp-btn-sm",
                  color   := roseInk,
                  padding := "4px 8px",
                  onClick.run(state.removeCartLine(line.lineId)),
                  child.text <-- state.i18n.t("cart-remove")
                )
              ),
              div(
                cls := "mp-cart-line-actions",
                button(
                  cls := "mp-btn mp-btn-ghost mp-btn-sm mp-cart-line-edit",
                  onClick.run(state.editCartLine(line.lineId)),
                  Icons(Icons.Icon.Pencil, 14),
                  span(child.text <-- state.i18n.t("cart-edit"))
                ),
                button(
                  cls := "mp-btn mp-btn-ghost mp-btn-sm mp-cart-line-copy",
                  onClick.run(state.copyCartLine(line.lineId)),
                  Icons(Icons.Icon.Copy, 14),
                  span(child.text <-- state.i18n.t("cart-copy"))
                )
              ),
              div(
                flexDirection.row,
                flexWrap := "wrap",
                gap      := "6px",
                badge(speedLabel(line.speed, lang), BadgeTone.Brand),
                firstComp.inkNotation.map(ink => badge(ink, BadgeTone.Neutral)).getOrElse(emptyNode),
                line.totalWeightGrams.map(w => badge(formatWeight(w), BadgeTone.Neutral)).getOrElse(emptyNode),
                CartLineArtwork.render(state, line, Some(state.editCartLine(line.lineId)))
              ),
              div(
                rowBetween,
                div(
                  flexDirection.row,
                  alignItems := "center",
                  gap        := "6px",
                  span(smallText, child.text <-- state.i18n.t("cart-copies")),
                  button(
                    cls     := "mp-btn mp-btn-secondary mp-btn-sm",
                    padding := "2px 9px",
                    onClick.run(state.updateCartLineCopies(line.lineId, line.copies.value - 1)),
                    "−"
                  ),
                  span(
                    fontWeight := "700",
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
                span(fontWeight := "800", fontSize := "15px", color := ink, formatMoney(line.lineGrossTotal, cur, lang))
              ),
              // Changed only by editing the whole line (Edit above), like every other part of it
              line.productionNote.map(ProductionNoteEditor.readOnly(_, state.i18n)).getOrElse(emptyNode)
            )
          }
        ),

        // Promo Code Section
        div(
          flexDirection.column,
          gap          := "8px",
          padding      := "14px",
          borderRadius := "12px",
          border       := s"1px solid ${Palette.edge}",
          label(labelStyle, child.text <-- state.i18n.t("cart-promo-label")),
          cart.appliedPromo match
            case Some(promo) =>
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
                  badge(promo.code.value, BadgeTone.Emerald),
                  span(
                    fontSize   := "13px",
                    fontWeight := "700",
                    color      := emeraldInk,
                    if promo.freeDelivery then (if lang == Language.Cs then "Doprava zdarma" else "Free Shipping")
                    else s"−${formatMoney(promo.discountNet, cur, lang)}"
                  )
                ),
                button(
                  cls := "mp-btn mp-btn-ghost mp-btn-sm",
                  onClick.run(state.removeCartPromo),
                  child.text <-- state.i18n.t("cart-promo-remove")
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
                    flexGrow := 1.0,
                    value <-- promoInput.signal,
                    onInput.mapToValue --> promoInput.writer,
                    placeholder := "SAVE10, FREESHIP..."
                  ),
                  button(
                    cls := "mp-btn mp-btn-secondary",
                    onClick.run(promoInput.get.flatMap(state.applyCartPromo)),
                    child.text <-- state.i18n.t("cart-promo-apply")
                  )
                ),
                div(
                  flexDirection.row,
                  flexWrap   := "wrap",
                  gap        := "6px",
                  alignItems := "center",
                  span(smallText, child.text <-- state.i18n.t("cart-promo-try")),
                  demoPromoCodes.map { code =>
                    button(
                      cls      := "mp-pill",
                      padding  := "3px 9px",
                      fontSize := "11px",
                      onClick.run(promoInput.set(code) *> state.applyCartPromo(code)),
                      code
                    )
                  }
                )
              ),
          errOpt
            .map(msg => div(fontSize := "12px", color := roseInk, fontWeight := "600", msg))
            .getOrElse(emptyNode)
        ),

        // Totals Breakdown (itemized details in scrollable body)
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
        ),

        // Clear Cart (kept at bottom of scrollable body, away from the pinned Checkout CTA)
        button(
          cls   := "mp-btn mp-btn-ghost mp-btn-sm",
          width := "100%",
          color := roseInk,
          onClick.run(state.clearCart),
          child.text <-- state.i18n.t("cart-clear")
        )
      ),
      div(
        cls := "mp-drawer-footer",
        div(
          cls := "mp-num",
          rowBetween,
          div(
            flexDirection.column,
            gap := "1px",
            span(
              fontWeight := "700",
              fontSize   := "14px",
              color      := ink,
              child.text <-- state.i18n.t("cart-total-gross")
            ),
            span(
              smallText,
              child.text <-- state.i18n
                .t("cart-excl-vat-summary", Map("amount" -> formatMoney(cart.netTotal, cur, lang)))
            )
          ),
          span(fontWeight := "800", fontSize := "20px", color := ink, formatMoney(cart.grossTotal, cur, lang))
        ),
        button(
          cls := "mp-btn mp-btn-primary mp-btn-lg mp-drawer-cta",
          onClick.run(state.startCartCheckout),
          child.text <-- state.i18n.t("cart-checkout-cta")
        )
      )
    )
