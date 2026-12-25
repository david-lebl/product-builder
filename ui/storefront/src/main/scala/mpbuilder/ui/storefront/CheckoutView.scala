package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.{Button as _, TextArea as _, *, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.FieldIssue
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.shared.components.CompanyLookup
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.configurator.CartLineReturn
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Checkout page and order confirmation of a [[CheckoutSession]]. The form mounts once; each section follows only the
  * state it shows, so neither typing nor a re-priced order touches the inputs.
  */
object CheckoutView:

  def render(state: StorefrontState, session: CheckoutSession): Node =
    div(
      display.contents,
      child <-- session.confirmation.map({
        case None         => checkoutPage(state, session)
        case Some(placed) =>
          div(display.contents, child <-- state.i18n.language.map(renderConfirmation(state, placed, _)))
      })
    )

  private def checkoutPage(state: StorefrontState, session: CheckoutSession): Node =
    given AppI18n[Language] = state.i18n
    div(
      flexDirection.column,
      gap   := "20px",
      width := "100%",
      div(
        rowBetween,
        h1(
          margin     := "0",
          fontSize   := "26px",
          fontWeight := "800",
          color      := ink,
          child.text <-- state.i18n.t("checkout-title")
        ),
        Button(state.i18n.t("checkout-back-catalog"), state.openCatalog).ghost.small.icon(Icon.ArrowLeft).ui
      ),
      session.source match
        case _: CheckoutSource.QuickSingleLine =>
          div(
            padding         := "12px 14px",
            borderRadius    := "12px",
            backgroundColor := brandSoft,
            border          := s"1px solid ${brandBorder}",
            color           := brandDark,
            fontSize        := "13px",
            fontWeight      := "600",
            child.text <-- state.i18n.t("checkout-quick-banner")
          )
        case CheckoutSource.FromCart => emptyNode
      ,
      FormLayout.issue(session.issue),
      div(
        cls := "mp-split-layout", // Left form steps
        div(
          cls := "mp-split-main",
          contactCard(state, session),
          deliveryCard(state, session),
          paymentCard(state, session),
          promoAndNoteCard(state, session)
        ),
        // Right Summary Sidebar (desktop; hidden <= 960px where the sticky bottom dock takes over)
        div(
          cls := "mp-split-aside mp-dock-aside",
          card(
            state,
            "checkout-summary-title",
            orderSummary(state, session),
            placeOrderButton(state, session).large.fullWidth.ui
          )
        )
      ),
      // Mobile / tablet: sticky bottom checkout dock (hidden on desktop)
      renderCheckoutDock(state, session)
    )

  private def card(state: StorefrontState, titleKey: String, content: Mod[HtmlElement]*): HtmlElement =
    div(cls := "mp-card", h2(sectionTitle, margin := "0", child.text <-- state.i18n.t(titleKey)), content)

  private def placeOrderButton(state: StorefrontState, session: CheckoutSession): Button =
    val text =
      session.placing.flatMapSwitch(busy => state.i18n.t(if busy then "checkout-placing" else "checkout-place-order"))
    Button(text, session.submitOrder(state)).primary
      .loading(session.placing)
      .disabled(session.preview.map(_.isEmpty))

  // ── Step 1: Contact & Billing ──────────────────────────────────────────────

  private def contactCard(state: StorefrontState, session: CheckoutSession)(using AppI18n[Language]): HtmlElement =
    card(
      state,
      "checkout-step-contact",
      accountPrompt(state),
      buyerBlock(state, session),
      div(
        cls := "mp-field-row",
        TextField(session.fullName)
          .label(state.i18n.t("checkout-full-name"))
          .required
          .placeholder("Jan Novák")
          .autoComplete("name")
          .ui,
        TextField.email(session.email).label(state.i18n.t("checkout-email")).required.placeholder("jan@example.com").ui,
        TextField.phone(session.phone).label(state.i18n.t("checkout-phone")).placeholder("+420 601 234 567").ui
      ),
      session.billing.ui("billing", ("Vodičkova 12", "Praha", "11000"))
    )

  /** "Buying as" switch; in company mode the IČO comes first and fills the rest from ARES. */
  private def buyerBlock(state: StorefrontState, session: CheckoutSession)(using AppI18n[Language]): Node =
    div(
      flexDirection.column,
      gap := "12px",
      div(
        flexDirection.column,
        gap := "6px",
        span(labelStyle, child.text <-- state.i18n.t("checkout-buyer-type")),
        child <-- session.companyMode.signal
          .combineLatest(state.i18n.t("checkout-buyer-type"))
          .map({ case (company, name) =>
            Controls.segmented[Boolean](
              options = List(
                false -> span(child.text <-- state.i18n.t("checkout-buyer-person")),
                true  -> span(child.text <-- state.i18n.t("checkout-buyer-company"))
              ),
              current = company,
              onSelect = session.companyMode.set,
              ariaLabel = name
            )
          })
      ),
      child.maybe <-- session.companyMode.map(Option.when(_)(companyBlock(state, session)))
    )

  private def companyBlock(state: StorefrontState, session: CheckoutSession)(using AppI18n[Language]): HtmlElement =
    div(
      cls := "mp-checkout-company",
      flexDirection.column,
      gap := "10px",
      span(smallText, child.text <-- state.i18n.t("checkout-buyer-company-hint")),
      CompanyLookup.field(
        state.i18n,
        session.companyLookup,
        state.i18n.t("checkout-ico"),
        required = true,
        issue = session.ico.visibleIssue,
        id = session.ico.id,
        onBlur = session.ico.touch
      ),
      div(
        cls := "mp-field-row",
        TextField(session.companyName)
          .label(state.i18n.t("checkout-company"))
          .required
          .placeholder("Print Shop Pro s.r.o.")
          .autoComplete("organization")
          .ui,
        TextField(session.dic).label(state.i18n.t("checkout-dic")).placeholder("CZ27074358").ui
      )
    )

  /** Sign-in call-to-action for guests; a "signed in as" note once the customer is logged in. */
  private def accountPrompt(state: StorefrontState): Node =
    div(
      display.contents,
      child <-- state.authSession.distinct.map({
        case None =>
          div(
            cls := "mp-checkout-login",
            rowBetween,
            flexWrap        := "wrap",
            gap             := "10px",
            padding         := "12px 14px",
            borderRadius    := "12px",
            backgroundColor := brandSoft,
            border          := s"1px solid ${brandBorder}",
            div(
              flexDirection.column,
              gap      := "2px",
              flexGrow := 1.0,
              minWidth := "200px",
              span(
                fontWeight := "700",
                fontSize   := "14px",
                color      := brandDark,
                child.text <-- state.i18n.t("checkout-login-title")
              ),
              span(fontSize := "13px", color := brandDark, child.text <-- state.i18n.t("checkout-login-hint"))
            ),
            Button(state.i18n.t("checkout-login-cta"), state.authModalOpen.set(true)).primary.small.icon(Icon.LogIn).ui
          )
        case Some(sess) =>
          div(
            flexDirection.row,
            alignItems      := "center",
            gap             := "8px",
            padding         := "10px 14px",
            borderRadius    := "12px",
            backgroundColor := emeraldSoft,
            border          := s"1px solid ${emeraldBorder}",
            span(
              fontSize   := "13px",
              fontWeight := "600",
              color      := emeraldInk,
              child.text <-- state.i18n.t("checkout-logged-in-as", Map("name" -> sess.displayName))
            )
          )
      })
    )

  // ── Step 2: Delivery ───────────────────────────────────────────────────────

  private def deliveryCard(state: StorefrontState, session: CheckoutSession)(using AppI18n[Language]): HtmlElement =
    val field = session.delivery
    card(
      state,
      "checkout-step-delivery",
      optionsLoading(state, session),
      div(
        idAttr := field.id,
        cls    := "mp-option-grid",
        role   := "group",
        aria.label <-- state.i18n.t("checkout-step-delivery"),
        children <-- session.options.signal
          .map(_.fold(Nil)(_.deliveryOptions))
          .split(_.id)((id, _, option) => deliveryOption(state, session, id, option.distinct))
      ),
      FieldChrome.foot(field.id, FieldSettings(), field.visibleIssue, None),
      div(
        flexDirection.column,
        gap       := "10px",
        padding   := "10px 0 0 0",
        borderTop := s"1px solid ${Palette.edge}",
        hidden <-- field.raw.map(!_.exists(!_.isPickup)),
        child <-- session.savedShipping.map({
          case Nil   => sameShippingBox(state, session)
          case saved => savedShippingPicker(state, session, saved)
        }),
        div(
          flexDirection.column,
          gap := "8px",
          hidden <-- session.sameShipping,
          span(labelStyle, child.text <-- state.i18n.t("checkout-shipping-title")),
          session.shipping.ui("shipping", ("Doručovací 5", "Brno", "60200"))
        )
      )
    )

  private def optionsLoading(state: StorefrontState, session: CheckoutSession): Mod[HtmlElement] =
    child.maybe <-- session.options
      .mapDistinct(_.isEmpty)
      .map(
        Option.when(_)(span(mutedText, child.text <-- state.i18n.t("checkout-options-loading")))
      )

  /** A selectable card. It stays mounted while its content is re-priced, so it keeps the keyboard focus. */
  private def optionCard(active: Signal[Boolean], extraClass: String, onPick: => UIO[Unit])(
      content: Mod[HtmlElement]*
  ): HtmlElement =
    button(
      typ := "button",
      cls <-- active.map(on => s"${if on then "mp-option-card-active" else "mp-option-card"} $extraClass".trim),
      attr("aria-pressed") <-- active.map(_.toString),
      onClick.run(onPick),
      content
    )

  private val optionTitle: Mod[HtmlElement] = Seq(fontWeight := "700", fontSize := "14px", color := ink)

  private def unavailable(reason: Signal[Option[String]]): Mod[HtmlElement] =
    child.maybe <-- reason.map(_.map(text => div(fontSize := "12px", color := roseInk, text)))

  private def deliveryOption(
      state: StorefrontState,
      session: CheckoutSession,
      id: DeliveryOptionId,
      option: Signal[DeliveryOptionQuote]
  ): HtmlElement =
    val lang = state.i18n.language.signal
    optionCard(
      session.delivery.raw.mapDistinct(_.exists(_.id == id)),
      "",
      option.current.flatMap(quote => session.delivery.set(Some(quote))) *> session.refreshPreview(state)
    )(
      disabled <-- option.map(!_.available),
      div(
        rowBetween,
        span(optionTitle, child.text <-- option.combineWithFn(lang)(_.name(_))),
        child <-- option.combineWithFn(lang)((quote, language) =>
          if quote.freeShippingApplied || quote.feeGross.value == BigDecimal(0) then
            reactiveBadge(state.i18n.t("checkout-free-badge"), BadgeTone.Emerald)
          else badge(formatMoney(quote.feeGross, quote.currency, language), BadgeTone.Neutral)
        )
      ),
      div(smallText, child.text <-- option.combineWithFn(lang)(_.description(_))),
      unavailable(option.map(_.unavailableReason))
    )

  private def sameShippingBox(state: StorefrontState, session: CheckoutSession): HtmlElement =
    label(
      flexDirection.row,
      alignItems := "center",
      gap        := "8px",
      cursor     := "pointer",
      input(
        idAttr := "checkout-same-shipping",
        typ    := "checkbox",
        checked <-- session.sameShipping.signal,
        onChange.mapToChecked --> session.sameShipping.writer
      ),
      span(fontSize := "13px", color := inkSecondary, child.text <-- state.i18n.t("checkout-same-shipping"))
    )

  /** One-click picker over the account's saved delivery addresses, plus "same as billing" and "different address". */
  private def savedShippingPicker(
      state: StorefrontState,
      session: CheckoutSession,
      saved: List[SavedShippingAddress]
  ): HtmlElement =
    val to     = session.shipping
    val choice = session.sameShipping.signal
      .combineWithFn(to.street.raw.signal, to.city.raw.signal, to.postalCode.raw.signal, to.country.raw.signal)(
        ShippingChoice.of(_, saved, _, _, _, _)
      )
      .distinct
    def pick(option: ShippingChoice, onPick: UIO[Unit])(title: Mod[HtmlElement], desc: Mod[HtmlElement]) =
      optionCard(choice.map(_ == option), "mp-ship-choice", onPick *> session.refreshPreview(state))(
        title,
        div(smallText, desc)
      )
    div(
      flexDirection.column,
      gap := "8px",
      span(labelStyle, child.text <-- state.i18n.t("checkout-ship-to")),
      div(
        cls := "mp-option-grid",
        pick(ShippingChoice.SameAsBilling, session.sameShipping.set(true))(
          span(optionTitle, child.text <-- state.i18n.t("checkout-ship-same-billing")),
          child.text <-- state.i18n.t("checkout-ship-same-billing-desc")
        ),
        saved.zipWithIndex.map { case (SavedShippingAddress(address, isDefault), index) =>
          pick(ShippingChoice.Saved(index), session.selectSavedShipping(address))(
            div(
              rowBetween,
              span(optionTitle, address.street.value),
              if isDefault then reactiveBadge(state.i18n.t("account-default-badge"), BadgeTone.Emerald) else emptyNode
            ),
            s"${address.postalCode.value} ${address.city.value}, ${address.countryCode.value}"
          )
        },
        pick(ShippingChoice.Other, session.selectNewShipping)(
          span(optionTitle, child.text <-- state.i18n.t("checkout-ship-new")),
          child.text <-- state.i18n.t("checkout-ship-new-desc")
        )
      )
    )

  // ── Step 3: Payment ────────────────────────────────────────────────────────

  private def paymentCard(state: StorefrontState, session: CheckoutSession): HtmlElement =
    card(
      state,
      "checkout-step-payment",
      optionsLoading(state, session),
      div(
        cls  := "mp-option-grid",
        role := "group",
        aria.label <-- state.i18n.t("checkout-step-payment"),
        children <-- session.options.signal
          .map(_.fold(Nil)(_.paymentOptions))
          .split(_.method)((method, _, option) => paymentOption(state, session, method, option.distinct))
      )
    )

  private def paymentOption(
      state: StorefrontState,
      session: CheckoutSession,
      method: PaymentMethod,
      option: Signal[PaymentOption]
  ): HtmlElement =
    val key = method match
      case PaymentMethod.BankTransferQR   => "checkout-pay-qr"
      case PaymentMethod.Card             => "checkout-pay-card"
      case PaymentMethod.InvoiceOnAccount => "checkout-pay-invoice"
    val dueDays = option.combineWithFn(session.options.signal)((payment, all) =>
      Option
        .when(method == PaymentMethod.InvoiceOnAccount && payment.available)(all.flatMap(_.prefill.invoiceDueDays))
        .flatten
    )
    optionCard(session.payment.mapDistinct(_ == method), "", session.payment.set(method))(
      disabled <-- option.map(!_.available),
      div(
        rowBetween,
        span(optionTitle, child.text <-- state.i18n.t(key)),
        child.maybe <-- dueDays.distinct.map(
          _.map(days => reactiveBadge(state.i18n.t("checkout-pay-due", Map("days" -> days)), BadgeTone.Emerald))
        )
      ),
      div(smallText, child.text <-- state.i18n.t(s"$key-desc")),
      unavailable(option.map(_.unavailableReason))
    )

  // ── Step 4: Promo Override & Order Note ────────────────────────────────────

  private def promoAndNoteCard(state: StorefrontState, session: CheckoutSession)(using AppI18n[Language]): HtmlElement =
    card(
      state,
      "checkout-step-note",
      div(
        cls := "mp-promo-row",
        TextField(session.promo)
          .label(state.i18n.t("cart-promo-label"))
          .placeholder(state.i18n.t("cart-promo-placeholder"))
          .autoComplete("off")
          .clearable
          .onEnter(session.applyPromo(state))
          .ui,
        Button(state.i18n.t("cart-promo-apply"), session.applyPromo(state)).ui
      ),
      TextArea(session.note)
        .label(state.i18n.t("checkout-note-label"))
        .placeholder(state.i18n.t("checkout-note-placeholder"))
        .ui
    )

  // ── Order Summary ──────────────────────────────────────────────────────────

  private def orderSummary(state: StorefrontState, session: CheckoutSession): Node =
    div(
      display.contents,
      child <-- session.preview.signal.combineWithFn(state.i18n.language.signal)(
        renderOrderSummary(state, session, _, _)
      )
    )

  private def renderOrderSummary(
      state: StorefrontState,
      session: CheckoutSession,
      prevOpt: Option[CheckoutPreview],
      lang: Language
  ): Node =
    prevOpt match
      case None =>
        span(mutedText, child.text <-- state.i18n.t("cfg-quote-calculating"))
      case Some(prev) =>
        val pCur = prev.currency
        div(
          flexDirection.column,
          gap := "12px",
          div(
            flexDirection.column,
            gap := "8px",
            prev.lines.map { ln =>
              div(
                flexDirection.column,
                gap := "4px",
                div(
                  rowBetween,
                  fontSize := "13px",
                  span(
                    color := inkSecondary,
                    s"${ln.copies.value}× ${ln.product.categoryName(lang)} (${ln.runQuantity.value} pcs)"
                  ),
                  span(fontWeight := "600", formatMoney(ln.lineNetTotal, pCur, lang))
                ),
                div(
                  flexDirection.row,
                  flexWrap   := "wrap",
                  alignItems := "center",
                  gap := "4px", // Cart lines re-open for editing; a quick order is still in the configurator's hands.
                  CartLineArtwork.render(
                    state,
                    ln,
                    Option.when(session.source == CheckoutSource.FromCart)(
                      state.editCartLine(ln.lineId, CartLineReturn.Checkout)
                    )
                  ),
                  if ln.productionNote.isDefined then
                    reactiveBadge(state.i18n.t("note-production-badge"), BadgeTone.Brand)
                  else emptyNode
                )
              )
            }
          ),
          div(
            cls := "mp-num",
            flexDirection.column,
            gap             := "6px",
            padding         := "12px",
            borderRadius    := "12px",
            backgroundColor := surfaceAlt,
            border          := s"1px solid ${Palette.edge}",
            div(
              rowBetween,
              fontSize := "13px",
              span(color := inkSecondary, child.text <-- state.i18n.t("cart-subtotal-net")),
              span(formatMoney(prev.itemsNetTotal, pCur, lang))
            ),
            if prev.promoDiscountNet.value > BigDecimal(0) then
              div(
                rowBetween,
                fontSize := "13px",
                span(color := emeraldInk, child.text <-- state.i18n.t("cart-promo-discount")),
                span(color := emeraldInk, fontWeight := "700", s"−${formatMoney(prev.promoDiscountNet, pCur, lang)}")
              )
            else emptyNode,
            div(
              rowBetween,
              fontSize := "13px",
              span(color := inkSecondary, child.text <-- state.i18n.t("checkout-shipping")),
              span(formatMoney(prev.shippingNet, pCur, lang))
            ),
            div(
              rowBetween,
              fontSize := "13px",
              span(color := inkSecondary, child.text <-- state.i18n.t("cart-tax")),
              span(formatMoney(prev.taxTotal, pCur, lang))
            ),
            div(
              rowBetween,
              padding   := "8px 0 0 0",
              borderTop := s"1px solid ${Palette.edge}",
              span(fontWeight := "700", child.text <-- state.i18n.t("cart-total-gross")),
              span(fontSize := "22px", fontWeight := "800", color := ink, formatMoney(prev.grandTotalGross, pCur, lang))
            )
          )
        )

  // ── Mobile / Tablet Sticky Checkout Dock ─────────────────────────────────
  //
  // Below 960px the Order Summary sidebar is hidden and this dock sticks to the bottom of the
  // viewport: a compact bar (live grand total + item count / shipping + Place Order CTA) that
  // expands into a sheet with the full order summary. Any validation error is echoed right above
  // the bar so tapping Place Order mid-form gives immediate feedback without scrolling up.

  private def renderCheckoutDock(state: StorefrontState, session: CheckoutSession)(using AppI18n[Language]): Node =
    val expanded = session.dockExpanded.signal
    div(
      display.contents,
      child.maybe <-- expanded.map(
        Option.when(_)(div(cls := "mp-dock-backdrop", aria.hidden := true, onClick.run(session.collapseDock)))
      ),
      div(
        cls := "mp-dock",
        cls("mp-dock-open") <-- expanded,
        role := "region",
        aria.label <-- state.i18n.t("checkout-summary-title"),
        child.maybe <-- expanded.map(
          Option.when(_)(
            div(
              cls := "mp-dock-sheet",
              div(cls := "mp-dock-grabber"),
              div(
                rowBetween,
                gap := "10px",
                h2(
                  sectionTitle,
                  margin   := "0",
                  fontSize := "16px",
                  child.text <-- state.i18n.t("checkout-summary-title")
                ),
                Button.close(session.collapseDock).small.ui
              ),
              orderSummary(state, session)
            )
          )
        ),
        // Announced by the banner on top of the page.
        child.maybe <-- session.issue.map(
          _.map(issue =>
            div(
              cls := "mp-dock-error",
              Icons(Icon.AlertTriangle, 15),
              span(child.text <-- FieldIssue.text(issue))
            )
          )
        ),
        div(
          cls := "mp-dock-bar",
          button(
            typ := "button",
            cls := "mp-dock-toggle",
            attr("aria-expanded") <-- expanded.map(_.toString),
            aria.label <-- state.i18n.t("checkout-dock-toggle"),
            onClick.run(session.toggleDock),
            child <-- session.preview.signal.combineWithFn(state.i18n.language.signal)(renderDockTotal(state, _, _)),
            span(
              cls := "mp-dock-chevron",
              child <-- expanded.map(open => Icons(if open then Icon.ChevronDown else Icon.ChevronUp, 18))
            )
          ),
          placeOrderButton(state, session).mods(cls := "mp-dock-cta").ui
        )
      )
    )

  private def renderDockTotal(state: StorefrontState, prevOpt: Option[CheckoutPreview], lang: Language): Node =
    div(
      cls := "mp-num",
      flexDirection.column,
      gap        := "1px",
      minWidth   := "0",
      flexGrow   := 1.0,
      alignItems := "flex-start",
      prevOpt match
        case None =>
          div(
            display.contents,
            span(cls := "mp-dock-label", child.text <-- state.i18n.t("cart-total-gross")),
            span(
              cls      := "mp-dock-price",
              color    := inkMuted,
              fontSize := "15px",
              child.text <-- state.i18n.t("cfg-quote-calculating")
            )
          )
        case Some(prev) =>
          val itemCount = prev.lines.map(_.copies.value).sum
          val itemsKey  = pluralKey("checkout-dock-items", itemCount, lang)
          div(
            display.contents,
            span(cls := "mp-dock-label", child.text <-- state.i18n.t("cart-total-gross")),
            span(cls := "mp-dock-price", formatMoney(prev.grandTotalGross, prev.currency, lang)),
            div(
              cls := "mp-dock-sub",
              flexDirection.row,
              alignItems := "center",
              gap        := "5px",
              span(child.text <-- state.i18n.t(itemsKey, Map("count" -> itemCount.toString))),
              if prev.shippingNet.value == BigDecimal(0) then
                div(
                  display.contents,
                  span("·"),
                  span(color := emeraldInk, child.text <-- state.i18n.t("checkout-dock-free-shipping"))
                )
              else emptyNode
            )
          )
    )

  // ── Confirmation ───────────────────────────────────────────────────────────

  private def renderConfirmation(
      state: StorefrontState,
      conf: CheckoutConfirmation,
      lang: Language
  ): Node =
    val order = conf.order
    div(
      flexDirection.column,
      gap      := "20px",
      maxWidth := "820px",
      margin   := "0 auto",
      width    := "100%",
      div(
        cls := "mp-card",
        gap := "16px",
        div(
          flexDirection.row,
          alignItems := "center",
          gap        := "10px",
          reactiveBadge(state.i18n.t("confirm-badge"), BadgeTone.Emerald),
          span(fontWeight := "800", fontSize := "15px", color := ink, order.orderNumber.value)
        ),
        h1(
          margin     := "0",
          fontSize   := "26px",
          fontWeight := "800",
          color      := ink,
          child.text <-- state.i18n.t("confirm-title")
        ),
        div(
          cls := "mp-field-row",
          div(
            cls := "mp-field",
            span(smallText, fontWeight := "700", child.text <-- state.i18n.t("confirm-order-number")),
            span(fontWeight            := "700", fontSize := "15px", order.orderNumber.value)
          ),
          div(
            cls := "mp-field",
            span(smallText, fontWeight := "700", child.text <-- state.i18n.t("confirm-status")),
            span(fontWeight            := "700", fontSize := "15px", orderStatusLabel(order.status, lang))
          ),
          div(
            cls := "mp-field",
            span(smallText, fontWeight := "700", child.text <-- state.i18n.t("confirm-amount")),
            span(
              fontWeight := "800",
              fontSize   := "18px",
              color      := brand,
              formatMoney(order.totals.grandTotalGross, order.totals.currency, lang)
            )
          )
        )
      ),

      // Payment Instructions Card
      div(
        cls := "mp-card",
        h2(sectionTitle, margin := "0", child.text <-- state.i18n.t("confirm-payment-title")),
        conf.paymentInstructions match
          case PaymentInstructions.BankTransferQR(iban, bic, holder, vs, amount, cur, qrPayload) =>
            div(
              flexDirection.row,
              flexWrap   := "wrap",
              gap        := "24px",
              alignItems := "flex-start",
              div(
                flexDirection.column,
                alignItems := "center",
                gap        := "8px",
                QrCodeVisual(qrPayload, 168),
                span(smallText, fontWeight := "700", child.text <-- state.i18n.t("confirm-qr-title"))
              ),
              div(
                flexDirection.column,
                gap      := "8px",
                flexGrow := 1.0,
                minWidth := "240px",
                kvRow(state.i18n.t("confirm-iban"), iban.value),
                bic.map(b => kvRow(state.i18n.t("confirm-bic"), b.value)).getOrElse(emptyNode),
                kvRow(state.i18n.t("confirm-holder"), holder.value),
                kvRow(state.i18n.t("confirm-vs"), vs.value),
                kvRow(state.i18n.t("confirm-amount"), formatMoney(amount, cur, lang)),
                div(
                  flexDirection.column,
                  gap             := "4px",
                  padding         := "8px",
                  borderRadius    := "8px",
                  backgroundColor := surfaceAlt,
                  border          := s"1px solid ${Palette.edge}",
                  span(smallText, fontWeight := "700", child.text <-- state.i18n.t("confirm-qr-payload")),
                  code(fontSize              := "11px", color := inkSecondary, fontFamily := "monospace", qrPayload)
                )
              )
            )

          case PaymentInstructions.InvoiceScheduled(dueDays, invoiceRef) =>
            div(
              padding         := "14px",
              borderRadius    := "12px",
              backgroundColor := emeraldSoft,
              border          := s"1px solid ${emeraldBorder}",
              color           := emeraldInk,
              div(fontWeight := "700", child.text <-- state.i18n.t("confirm-invoice-title")),
              p(
                margin   := "4px 0 0 0",
                fontSize := "14px",
                child.text <-- state.i18n
                  .t("confirm-invoice-desc", Map("ref" -> invoiceRef.value, "days" -> dueDays.toString))
              )
            )

          case PaymentInstructions.CardPending(_, message) =>
            div(
              padding         := "14px",
              borderRadius    := "12px",
              backgroundColor := brandSoft,
              border          := s"1px solid ${brandBorder}",
              color           := brandDark,
              div(fontWeight := "700", child.text <-- state.i18n.t("confirm-card-title")),
              p(margin       := "4px 0 0 0", fontSize := "14px", message)
            )
      ),

      // Ordered Items & Actions
      div(
        cls := "mp-card",
        h2(sectionTitle, margin := "0", child.text <-- state.i18n.t("confirm-items-title")),
        div(
          flexDirection.column,
          gap := "8px",
          order.lines.toList.map { ln =>
            div(
              rowBetween,
              fontSize := "14px",
              span(
                s"${ln.copies.value}× ${ln.product.categoryName(lang)} · ${ln.runQuantity.value} pcs (${speedLabel(ln.speed, lang)})"
              ),
              span(fontWeight := "700", formatMoney(ln.lineGrossTotal, ln.price.currency, lang))
            )
          }
        ),
        div(
          flexDirection.row,
          flexWrap  := "wrap",
          gap       := "10px",
          padding   := "12px 0 0 0",
          borderTop := s"1px solid ${Palette.edge}",
          Button(state.i18n.t("confirm-btn-new"), state.openBuilder()).primary.ui,
          // A guest follows the order through its own page (the link e-mailed with it), customers in their account.
          conf.order.accessKey match
            case Some(key) =>
              Button(state.i18n.t("confirm-btn-order-link"), state.navigate(AppRoute.OrderLink(key))).ui
            case None =>
              Button(state.i18n.t("confirm-btn-orders"), state.openAccount).ui
        ),
        if conf.order.accessKey.isDefined then
          p(mutedText, margin := "0", child.text <-- state.i18n.t("confirm-order-link-note"))
        else emptyNode
      ),
      conf.order.accessKey match
        case Some(key) => OrderLinkView.linkToAccountCard(state, key)
        case None      => emptyNode
    )

  private def kvRow(lbl: Signal[String], valueText: String): Node =
    div(
      rowBetween,
      fontSize := "13px",
      span(color      := inkSecondary, child.text <-- lbl),
      span(fontWeight := "700", color := ink, valueText)
    )
