package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.{Button as _, *, given}
import cats.effect.IO
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.configurator.CartLineReturn
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.{FieldIssue, FormField}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.shared.components.CompanyLookup

/** Checkout page of a [[CheckoutSession]], and the confirmation once the order is placed.
  *
  * The page itself never re-renders while the customer fills it in: every part that follows some state is its own small
  * region, and no input is inside a region that follows what is typed.
  */
object CheckoutView:

  def render(state: StorefrontState, session: CheckoutSession): UI =
    given AppI18n[Language] = state.i18n
    session.confirmationRef.render {
      case Some(confirmation) => state.i18n.language.render(lang => renderConfirmation(state, confirmation, lang))
      case None               => page(state, session)
    }

  private def page(state: StorefrontState, session: CheckoutSession)(using i18n: AppI18n[Language]): UI =
    div(
      flexDirection.column,
      gap   := "20px",
      width := "100%",
      div(
        cls := "mp-row-between",
        h1(margin := "0px", fontSize := "26px", fontWeight := "800", color := ink, i18n.t("checkout-title")),
        Button(i18n.t("checkout-back-catalog"))(
          _.ghost,
          _.small,
          _.icon := Icon.ArrowLeft,
          onClick.run(state.openCatalog)
        )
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
            i18n.t("checkout-quick-banner")
          )
        case _ => UI.empty
      ,
      errorSummary(session),
      session.errorRef.render {
        case Some(issue) => div(role := "alert", alertBanner(BadgeTone.Rose, span(FieldIssue.text(issue)), Nil))
        case None        => UI.empty
      },
      // Not a `<form>`: Enter in a field must not place an order.
      div(
        cls := "mp-split-layout",
        div(
          cls := "mp-split-main",
          contactCard(state, session),
          deliveryCard(session),
          paymentCard(session),
          noteCard(session)
        ),
        // Desktop only: hidden <= 960px, where the sticky bottom dock takes over.
        div(
          cls := "mp-split-aside mp-dock-aside",
          div(
            cls := "mp-card",
            h2(cls := "mp-section-title", margin := "0px", i18n.t("checkout-summary-title")),
            summary(state, session),
            UI.when(session.previewRef.mapDistinct(_.isDefined))(placeOrder(session)(_.large, _.fullWidth))
          )
        )
      ),
      renderCheckoutDock(state, session)
    )

  private def placeOrder(session: CheckoutSession)(mods: KitMod[Button.Options]*)(using
      i18n: AppI18n[Language]
  ): HtmlElement =
    val standard: Seq[KitMod[Button.Options]] =
      Seq(_.primary, _.busy <-- session.form.busy, onClick.run(session.submitOrder))
    Button(
      session.form.busy.flatMapSwitch(busy => i18n.t(if busy then "checkout-placing" else "checkout-place-order"))
    )((standard ++ mods)*)

  private def errorSummary(session: CheckoutSession)(using i18n: AppI18n[Language]): UI =
    val labels: Seq[(FormField[?, ?], Live[String])] = Seq(
      session.ico         -> i18n.t("checkout-ico"),
      session.companyName -> i18n.t("checkout-company"),
      session.dic         -> i18n.t("checkout-dic"),
      session.fullName    -> i18n.t("checkout-full-name"),
      session.email       -> i18n.t("checkout-email"),
      session.phone       -> i18n.t("checkout-phone"),
      session.promo       -> i18n.t("cart-promo-label")
    )
    ErrorSummary(session.form)(
      (labels ++ session.billing.labels(i18n.t("account-billing-address")) ++
        session.shipping.labels(i18n.t("checkout-shipping-title")))*
    )

  // ── Step 1: Contact & Billing ──────────────────────────────────────────────

  private def contactCard(state: StorefrontState, session: CheckoutSession)(using i18n: AppI18n[Language]): UI =
    div(
      cls := "mp-card",
      h2(cls := "mp-section-title", margin := "0px", i18n.t("checkout-step-contact")),
      accountPrompt(state),
      buyerBlock(session),
      FormLayout.row(
        FormLayout.cell(2)(
          TextField(session.fullName, i18n.t("checkout-full-name"))(
            _.required,
            _.placeholder := "Jan Novák",
            autoComplete := "name"
          )
        ),
        FormLayout.cell(2)(
          TextField(session.email, i18n.t("checkout-email"))(
            _.email,
            _.required,
            _.placeholder := "jan@example.com",
            autoComplete := "email"
          )
        ),
        FormLayout.cell(2)(
          TextField(session.phone, i18n.t("checkout-phone"))(
            _.phone,
            _.placeholder := "+420 601 234 567",
            autoComplete := "tel"
          )
        )
      ),
      session.billing.view("billing")
    )

  /** Sign-in call-to-action for guests; a "signed in as" note once the customer is logged in. */
  private def accountPrompt(state: StorefrontState)(using i18n: AppI18n[Language]): UI =
    state.authSession.render {
      case None =>
        div(
          cls             := "mp-checkout-login mp-row-between",
          flexWrap        := "wrap",
          gap             := "10px",
          padding         := "12px 14px",
          borderRadius    := "12px",
          backgroundColor := brandSoft,
          border          := s"1px solid ${brandBorder}",
          div(
            flexDirection.column,
            gap      := "2px",
            flexGrow := "1",
            minWidth := "200px",
            span(fontWeight := "700", fontSize := "14px", color := brandDark, i18n.t("checkout-login-title")),
            span(fontSize   := "13px", color   := brandDark, i18n.t("checkout-login-hint"))
          ),
          Button(i18n.t("checkout-login-cta"))(
            _.primary,
            _.small,
            _.icon := Icon.LogIn,
            onClick.run(state.authModalOpen.set(true))
          )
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
            i18n.t("checkout-logged-in-as", Map("name" -> sess.displayName))
          )
        )
    }

  /** "Buying as" switch; in company mode the IČO comes first and fills the rest from ARES. */
  private def buyerBlock(session: CheckoutSession)(using i18n: AppI18n[Language]): UI =
    div(
      flexDirection.column,
      gap := "12px",
      div(
        flexDirection.column,
        gap := "6px",
        span(cls := "mp-label", i18n.t("checkout-buyer-type")),
        session.companyModeRef.combineLatest(i18n.t("checkout-buyer-type")).render { (company, label) =>
          Controls.segmented[Boolean](
            options = List(
              false -> span(i18n.t("checkout-buyer-person")),
              true  -> span(i18n.t("checkout-buyer-company"))
            ),
            current = company,
            onSelect = v => session.companyModeRef.set(v),
            ariaLabel = label
          )
        }
      ),
      UI.when(session.companyModeRef.signal)(
        div(
          cls := "mp-checkout-company",
          flexDirection.column,
          gap := "10px",
          span(cls := "mp-small", i18n.t("checkout-buyer-company-hint")),
          CompanyLookup.field(session.companyLookup, i18n.t("checkout-ico"))(_.required),
          FormLayout.row(
            FormLayout.cell(2)(
              TextField(session.companyName, i18n.t("checkout-company"))(
                _.required,
                _.placeholder := "Print Shop Pro s.r.o.",
                autoComplete := "organization"
              )
            ),
            FormLayout.cell(2)(TextField(session.dic, i18n.t("checkout-dic"))(_.placeholder := "CZ27074358"))
          )
        )
      )
    )

  // ── Step 2: Delivery ───────────────────────────────────────────────────────

  private def deliveryCard(session: CheckoutSession)(using i18n: AppI18n[Language]): UI =
    div(
      cls := "mp-card",
      h2(cls := "mp-section-title", margin := "0px", i18n.t("checkout-step-delivery")),
      session.optionsRef.combineLatest(session.selectedDeliv).combineLatest(i18n.language).render {
        case ((None, _), _)                 => span(cls := "mp-muted", i18n.t("checkout-options-loading"))
        case ((Some(opts), selected), lang) =>
          div(
            cls      := "mp-option-grid",
            idAttr   := CheckoutSession.DeliveryId,
            tabIndex := -1,
            opts.deliveryOptions.map(o => deliveryOption(session, o, selected.exists(_.id == o.id), lang))
          )
      },
      UI.when(session.selectedDeliv.mapDistinct(_.exists(!_.isPickup)))(
        div(
          flexDirection.column,
          gap       := "10px",
          padding   := "10px 0px 0px 0px",
          borderTop := s"1px solid ${Palette.borderDefault}",
          session.savedShipRef.render { saved =>
            if saved.isEmpty then
              label(
                flexDirection.row,
                alignItems := "center",
                gap        := "8px",
                input(tpe     := "checkbox", bindChecked(session.sameShipRef)),
                span(fontSize := "13px", color := inkSecondary, i18n.t("checkout-same-shipping"))
              )
            else savedShippingPicker(session, saved)
          },
          UI.when(session.sameShipRef.mapDistinct(!_))(
            div(
              flexDirection.column,
              gap := "8px",
              span(cls := "mp-label", i18n.t("checkout-shipping-title")),
              session.shipping.view("shipping")
            )
          )
        )
      )
    )

  private def deliveryOption(
      session: CheckoutSession,
      option: DeliveryOptionQuote,
      selected: Boolean,
      lang: Language
  )(using i18n: AppI18n[Language]): HtmlElement =
    button(
      typ      := "button",
      cls      := (if selected then "mp-option-card-active" else "mp-option-card"),
      disabled := !option.available,
      onClick.run(session.selectedDeliv.set(Some(option)) *> session.refreshPreview),
      div(
        cls := "mp-row-between",
        span(fontWeight := "700", fontSize := "14px", color := ink, option.name(lang)),
        if option.freeShippingApplied || option.feeGross.value == BigDecimal(0) then
          reactiveBadge(i18n.t("checkout-free-badge"), BadgeTone.Emerald)
        else badge(formatMoney(option.feeGross, option.currency, lang), BadgeTone.Neutral)
      ),
      div(cls := "mp-small", option.description(lang)),
      option.unavailableReason.map(r => div(fontSize := "12px", color := roseInk, r))
    )

  /** One-click picker over the account's saved delivery addresses, plus "same as billing" and "different address". */
  private def savedShippingPicker(session: CheckoutSession, saved: List[SavedShippingAddress])(using
      i18n: AppI18n[Language]
  ): UI =
    val ship   = session.shipping
    val choice =
      Signal
        .combineWithFn(
          session.sameShipRef.signal,
          ship.street.raw,
          ship.city.raw,
          ship.postalCode.raw,
          ship.country.raw
        )(ShippingChoice.of(_, saved, _, _, _, _))
        .distinct
    div(
      flexDirection.column,
      gap := "8px",
      span(cls := "mp-label", i18n.t("checkout-ship-to")),
      choice.render { current =>
        def title(text: UI): UI = span(fontWeight := "700", fontSize := "14px", color := ink, text)
        def card(of: ShippingChoice, pick: IO[Unit])(content: UI*): UI =
          button(
            typ := "button",
            cls := (if current == of then "mp-option-card-active mp-ship-choice" else "mp-option-card mp-ship-choice"),
            onClick.run(pick *> session.refreshPreview),
            content
          )
        div(
          cls := "mp-option-grid",
          card(ShippingChoice.SameAsBilling, session.sameShipRef.set(true))(
            title(i18n.t("checkout-ship-same-billing")),
            div(cls := "mp-small", i18n.t("checkout-ship-same-billing-desc"))
          ),
          UI.fragment(saved.zipWithIndex.map { (s, index) =>
            card(ShippingChoice.Saved(index), session.selectSavedShipping(s.address))(
              div(
                cls := "mp-row-between",
                title(s.address.street.value),
                if s.isDefault then reactiveBadge(i18n.t("account-default-badge"), BadgeTone.Emerald) else UI.empty
              ),
              div(
                cls := "mp-small",
                s"${s.address.postalCode.value} ${s.address.city.value}, ${s.address.countryCode.value}"
              )
            )
          }*),
          card(ShippingChoice.Other, session.selectNewShipping)(
            title(i18n.t("checkout-ship-new")),
            div(cls := "mp-small", i18n.t("checkout-ship-new-desc"))
          )
        )
      }
    )

  // ── Step 3: Payment ────────────────────────────────────────────────────────

  private def paymentCard(session: CheckoutSession)(using i18n: AppI18n[Language]): UI =
    div(
      cls := "mp-card",
      h2(cls := "mp-section-title", margin := "0px", i18n.t("checkout-step-payment")),
      session.optionsRef.combineLatest(session.selectedPay).render {
        case (None, _)              => span(cls := "mp-muted", i18n.t("checkout-options-loading"))
        case (Some(opts), selected) =>
          div(
            cls := "mp-option-grid",
            opts.paymentOptions.map { option =>
              val (titleKey, descKey) = option.method match
                case PaymentMethod.BankTransferQR   => ("checkout-pay-qr", "checkout-pay-qr-desc")
                case PaymentMethod.Card             => ("checkout-pay-card", "checkout-pay-card-desc")
                case PaymentMethod.InvoiceOnAccount => ("checkout-pay-invoice", "checkout-pay-invoice-desc")
              button(
                typ      := "button",
                cls      := (if selected == option.method then "mp-option-card-active" else "mp-option-card"),
                disabled := !option.available,
                onClick.run(session.selectedPay.set(option.method)),
                div(
                  cls := "mp-row-between",
                  span(fontWeight := "700", fontSize := "14px", color := ink, i18n.t(titleKey)),
                  if option.method == PaymentMethod.InvoiceOnAccount && option.available then
                    opts.prefill.invoiceDueDays.fold(UI.empty)(d => badge(s"Net $d", BadgeTone.Emerald))
                  else UI.empty
                ),
                div(cls := "mp-small", i18n.t(descKey)),
                option.unavailableReason.map(r => div(fontSize := "12px", color := roseInk, r))
              )
            }
          )
      }
    )

  // ── Step 4: Promo Code & Order Note ────────────────────────────────────────

  private def noteCard(session: CheckoutSession)(using i18n: AppI18n[Language]): UI =
    div(
      cls := "mp-card",
      h2(cls := "mp-section-title", margin := "0px", i18n.t("checkout-step-note")),
      TextField(session.promo, i18n.t("cart-promo-label"))(
        _.placeholder <-- i18n.t("cart-promo-placeholder"),
        _.action(
          Button(i18n.t("cart-promo-apply"))(
            _.ghost,
            _.extraSmall,
            _.busy <-- session.promoBusy,
            onClick.run(session.applyPromo)
          )
        ),
        onEnter.run(session.applyPromo)
      ),
      TextArea(session.note, i18n.t("checkout-note-label"))(_.placeholder <-- i18n.t("checkout-note-placeholder"))
    )

  // ── Order Summary ──────────────────────────────────────────────────────────

  private def summary(state: StorefrontState, session: CheckoutSession): UI =
    session.previewRef.combineLatest(state.i18n.language).render { (preview, lang) =>
      renderOrderSummary(state, session, preview, lang)
    }

  private def renderOrderSummary(
      state: StorefrontState,
      session: CheckoutSession,
      prevOpt: Option[CheckoutPreview],
      lang: Language
  ): UI =
    prevOpt match
      case None =>
        span(cls := "mp-muted", state.i18n.t("cfg-quote-calculating"))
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
                  cls      := "mp-row-between",
                  fontSize := "13px",
                  span(
                    color := inkSecondary,
                    s"${ln.copies.value}× ${ln.product.categoryName(lang)} (${ln.runQuantity.value} pcs)"
                  ),
                  span(fontWeight := ("600"), formatMoney(ln.lineNetTotal, pCur, lang))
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
                  else UI.empty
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
            border          := s"1px solid ${Palette.borderDefault}",
            div(
              cls      := "mp-row-between",
              fontSize := "13px",
              span(color := inkSecondary, state.i18n.t("cart-subtotal-net")),
              span(formatMoney(prev.itemsNetTotal, pCur, lang))
            ),
            if prev.promoDiscountNet.value > BigDecimal(0) then
              div(
                cls      := "mp-row-between",
                fontSize := "13px",
                span(color := emeraldInk, state.i18n.t("cart-promo-discount")),
                span(color := emeraldInk, fontWeight := ("700"), s"−${formatMoney(prev.promoDiscountNet, pCur, lang)}")
              )
            else UI.empty,
            div(
              cls      := "mp-row-between",
              fontSize := "13px",
              span(color := inkSecondary, state.i18n.t("checkout-shipping")),
              span(formatMoney(prev.shippingNet, pCur, lang))
            ),
            div(
              cls      := "mp-row-between",
              fontSize := "13px",
              span(color := inkSecondary, state.i18n.t("cart-tax")),
              span(formatMoney(prev.taxTotal, pCur, lang))
            ),
            div(
              cls       := "mp-row-between",
              padding   := "8px 0px 0px 0px",
              borderTop := s"1px solid ${Palette.borderDefault}",
              span(fontWeight := ("700"), state.i18n.t("cart-total-gross")),
              span(
                fontSize   := "22px",
                fontWeight := ("800"),
                color      := ink,
                formatMoney(prev.grandTotalGross, pCur, lang)
              )
            )
          )
        )

  // ── Mobile / Tablet Sticky Checkout Dock ─────────────────────────────────
  //
  // Below 960px the Order Summary sidebar is hidden and this dock sticks to the bottom of the
  // viewport: a compact bar (live grand total + item count / shipping + Place Order CTA) that
  // expands into a sheet with the full order summary. Any validation error is echoed right above
  // the bar so tapping Place Order mid-form gives immediate feedback without scrolling up.

  private def renderCheckoutDock(state: StorefrontState, session: CheckoutSession)(using
      i18n: AppI18n[Language]
  ): UI =
    UI.fragment(
      UI.when(session.dockExpanded.signal)(
        div(cls := "mp-dock-backdrop", aria.hidden := true, onClick.run(session.collapseDock))
      ),
      div(
        cls := "mp-dock",
        cls("mp-dock-open") <-- session.dockExpanded.signal,
        role := "region",
        aria.label <-- i18n.t("checkout-summary-title"),
        UI.when(session.dockExpanded.signal)(
          div(
            cls := "mp-dock-sheet",
            div(cls := "mp-dock-grabber"),
            div(
              cls := "mp-row-between",
              gap := "10px",
              h2(cls := "mp-section-title", margin := "0px", fontSize := "16px", i18n.t("checkout-summary-title")),
              IconButton(Icon.Close, i18n.t("action-close"))(_.small, onClick.run(session.collapseDock))
            ),
            summary(state, session)
          )
        ),
        dockError(session),
        div(
          cls := "mp-dock-bar",
          button(
            typ := "button",
            cls := "mp-dock-toggle",
            aria.expanded <-- session.dockExpanded.signal,
            aria.label <-- i18n.t("checkout-dock-toggle"),
            onClick.run(session.toggleDock),
            session.previewRef.combineLatest(i18n.language).render(renderDockTotal(state, _, _)),
            span(
              cls := "mp-dock-chevron",
              child <-- session.dockExpanded.map(open => Icons(if open then Icon.ChevronDown else Icon.ChevronUp, 18))
            )
          ),
          placeOrder(session)(_.disabled <-- session.previewRef.mapDistinct(_.isEmpty), cls := "mp-dock-cta")
        )
      )
    )

  /** The page's error, or that some fields need correcting. */
  private def dockError(session: CheckoutSession)(using AppI18n[Language]): UI =
    val shown = Signal
      .combineWithFn(session.errorRef.signal, session.form.refused, session.form.issues) { (error, refused, issues) =>
        error.orElse(Option.when(refused && issues.nonEmpty)(FieldIssue.App("checkout-validation-error")))
      }
      .distinct
    shown.render {
      case Some(issue) =>
        div(cls := "mp-dock-error", role := "alert", Icons(Icon.AlertTriangle, 15), span(FieldIssue.text(issue)))
      case None => UI.empty
    }

  private def renderDockTotal(state: StorefrontState, prevOpt: Option[CheckoutPreview], lang: Language): UI =
    div(
      cls := "mp-num",
      flexDirection.column,
      gap        := "1px",
      minWidth   := "0px",
      flexGrow   := "1",
      alignItems := "flex-start",
      (prevOpt match
        case None =>
          UI.fragment(
            span(cls := "mp-dock-label", state.i18n.t("cart-total-gross")),
            span(cls := "mp-dock-price", color := inkMuted, fontSize := "15px", state.i18n.t("cfg-quote-calculating"))
          )
        case Some(prev) =>
          val itemCount = prev.lines.map(_.copies.value).sum
          val itemsKey  = pluralKey("checkout-dock-items", itemCount, lang)
          UI.fragment(
            span(cls := "mp-dock-label", state.i18n.t("cart-total-gross")),
            span(cls := "mp-dock-price", formatMoney(prev.grandTotalGross, prev.currency, lang)),
            div(
              cls := "mp-dock-sub",
              flexDirection.row,
              alignItems := "center",
              gap        := "5px",
              span(state.i18n.t(itemsKey, Map("count" -> itemCount.toString))),
              if prev.shippingNet.value == BigDecimal(0) then
                UI.fragment(
                  span("·"),
                  span(color := emeraldInk, state.i18n.t("checkout-dock-free-shipping"))
                )
              else UI.empty
            )
          )
      )
    )

  private def renderConfirmation(
      state: StorefrontState,
      conf: CheckoutConfirmation,
      lang: Language
  ): UI =
    val order = conf.order
    div(
      flexDirection.column,
      gap      := "20px",
      maxWidth := "820px",
      margin   := "0px auto",
      width    := "100%",
      div(
        cls := "mp-card",
        gap := "16px",
        div(
          flexDirection.row,
          alignItems := "center",
          gap        := "10px",
          reactiveBadge(state.i18n.t("confirm-badge"), BadgeTone.Emerald),
          span(fontWeight := ("800"), fontSize := "15px", color := ink, order.orderNumber.value)
        ),
        h1(margin := "0px", fontSize := "26px", fontWeight := ("800"), color := ink, state.i18n.t("confirm-title")),
        div(
          cls := "mp-field-row",
          div(
            cls := "mp-field",
            span(cls        := "mp-small", fontWeight := ("700"), state.i18n.t("confirm-order-number")),
            span(fontWeight := ("700"), fontSize      := "15px", order.orderNumber.value)
          ),
          div(
            cls := "mp-field",
            span(cls        := "mp-small", fontWeight := ("700"), state.i18n.t("confirm-status")),
            span(fontWeight := ("700"), fontSize      := "15px", orderStatusLabel(order.status, lang))
          ),
          div(
            cls := "mp-field",
            span(cls := "mp-small", fontWeight := ("700"), state.i18n.t("confirm-amount")),
            span(
              fontWeight := ("800"),
              fontSize   := "18px",
              color      := brand,
              formatMoney(order.totals.grandTotalGross, order.totals.currency, lang)
            )
          )
        )
      ), // Payment Instructions Card
      div(
        cls := "mp-card",
        h2(cls := "mp-section-title", margin := "0px", state.i18n.t("confirm-payment-title")),
        (conf.paymentInstructions match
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
                span(cls := "mp-small", fontWeight := ("700"), state.i18n.t("confirm-qr-title"))
              ),
              div(
                flexDirection.column,
                gap      := "8px",
                flexGrow := "1",
                minWidth := "240px",
                kvRow(state.i18n.t("confirm-iban"), iban.value),
                bic.map(b => kvRow(state.i18n.t("confirm-bic"), b.value)).getOrElse(UI.empty),
                kvRow(state.i18n.t("confirm-holder"), holder.value),
                kvRow(state.i18n.t("confirm-vs"), vs.value),
                kvRow(state.i18n.t("confirm-amount"), formatMoney(amount, cur, lang)),
                div(
                  flexDirection.column,
                  gap             := "4px",
                  padding         := "8px",
                  borderRadius    := "8px",
                  backgroundColor := surfaceAlt,
                  border          := s"1px solid ${Palette.borderDefault}",
                  span(cls      := "mp-small", fontWeight := ("700"), state.i18n.t("confirm-qr-payload")),
                  code(fontSize := "11px", color          := inkSecondary, fontFamily := monoStack, qrPayload)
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
              div(fontWeight := ("700"), state.i18n.t("confirm-invoice-title")),
              p(
                margin   := "4px 0px 0px 0px",
                fontSize := "14px",
                state.i18n.t("confirm-invoice-desc", Map("ref" -> invoiceRef.value, "days" -> dueDays.toString))
              )
            )

          case PaymentInstructions.CardPending(_, message) =>
            div(
              padding         := "14px",
              borderRadius    := "12px",
              backgroundColor := brandSoft,
              border          := s"1px solid ${brandBorder}",
              color           := brandDark,
              div(fontWeight := ("700"), state.i18n.t("confirm-card-title")),
              p(margin       := "4px 0px 0px 0px", fontSize := "14px", message)
            )
        )
      ), // Ordered Items & Actions
      div(
        cls := "mp-card",
        h2(cls := "mp-section-title", margin := "0px", state.i18n.t("confirm-items-title")),
        div(
          flexDirection.column,
          gap := "8px",
          order.lines.toList.map { ln =>
            div(
              cls      := "mp-row-between",
              fontSize := "14px",
              span(
                s"${ln.copies.value}× ${ln.product.categoryName(lang)} · ${ln.runQuantity.value} pcs (${speedLabel(ln.speed, lang)})"
              ),
              span(fontWeight := ("700"), formatMoney(ln.lineGrossTotal, ln.price.currency, lang))
            )
          }
        ),
        div(
          flexDirection.row,
          flexWrap  := "wrap",
          gap       := "10px",
          padding   := "12px 0px 0px 0px",
          borderTop := s"1px solid ${Palette.borderDefault}",
          Button(state.i18n.t("confirm-btn-new"))(_.primary, onClick.run(state.openBuilder())),
          ( // A guest follows the order through its own page (the link e-mailed with it), customers in their account.
            conf.order.accessKey match
              case Some(key) =>
                Button(state.i18n.t("confirm-btn-order-link"))(onClick.run(state.navigate(AppRoute.OrderLink(key))))
              case None =>
                Button(state.i18n.t("confirm-btn-orders"))(onClick.run(state.openAccount))
          )
        ),
        if conf.order.accessKey.isDefined then
          p(cls := "mp-muted", margin := "0px", state.i18n.t("confirm-order-link-note"))
        else UI.empty
      ),
      (conf.order.accessKey match
        case Some(key) => OrderLinkView.linkToAccountCard(state, key)
        case None      => UI.empty
      )
    )

  private def kvRow(lbl: Signal[String], value: String): UI =
    div(
      cls      := "mp-row-between",
      fontSize := "13px",
      span(color      := inkSecondary, lbl),
      span(fontWeight := ("700"), color := ink, value)
    )
end CheckoutView
