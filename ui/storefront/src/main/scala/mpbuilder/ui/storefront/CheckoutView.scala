package mpbuilder.ui.storefront

import kyo.*
import kyo.UI.*
import kyo.Style.{Prop as _, *}
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.configurator.CartLineReturn
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.SignalOps.{mapDistinct, prompt}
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
      case Some(confirmation) =>
        state.i18n.language.render(lang => renderConfirmation(state, confirmation, lang)): UI
      case None => renderForm(state, session): UI
    }

  private def renderForm(state: StorefrontState, session: CheckoutSession)(using i18n: AppI18n[Language]): UI =
    val isQuick = session.source match
      case _: CheckoutSource.QuickSingleLine => true
      case _                                 => false

    div.style(Style.column.gap(20.px).width(100.pct))(
      div.style(rowBetween)(
        h1(i18n.t("checkout-title"))
          .style(Style.margin(0.px).fontSize(26.px).fontWeight(FontWeight.w800).color(ink)),
        Button(i18n.t("checkout-back-catalog")).ghost.small.icon(Icon.ArrowLeft).onClick(state.openCatalog).ui
      ),
      if isQuick then
        div.style(
          Style
            .padding(12.px, 14.px)
            .rounded(12.px)
            .bg(brandSoft)
            .border(1.px, brandBorder)
            .color(brandDark)
            .fontSize(13.px)
            .fontWeight(FontWeight.w600)
        )(
          i18n.t("checkout-quick-banner")
        )
      else UI.empty,
      errorSummary(session),
      session.errorRef.render {
        case Some(issue) => alertBanner(BadgeTone.Rose, span(FieldIssue.text(issue)), Nil): UI
        case None        => UI.empty: UI
      },
      // Not a `<form>`: Enter in a field must not place an order, and the option cards are plain buttons.
      div.cssClass("mp-split-layout")(
        div.cssClass("mp-split-main")(
          contactCard(state, session),
          deliveryCard(state, session),
          paymentCard(session),
          noteCard(state, session)
        ),
        // Right Summary Sidebar (desktop; hidden <= 960px where the sticky bottom dock takes over)
        div.cssClass("mp-split-aside mp-dock-aside")(
          div.cssClass("mp-card")(
            h2(i18n.t("checkout-summary-title")).style(sectionTitle.margin(0.px)),
            session.previewRef.combineLatest(i18n.language).prompt.render { (preview, lang) =>
              renderOrderSummary(state, session, preview, lang)
            },
            session.previewRef.mapDistinct(_.isDefined).render { priced =>
              if priced then placeOrder(state, session).large.fullWidth.ui: UI else UI.empty: UI
            }
          )
        )
      ),
      // Mobile / tablet: sticky bottom checkout dock (hidden on desktop)
      renderCheckoutDock(state, session)
    )

  private def placeOrder(state: StorefrontState, session: CheckoutSession)(using i18n: AppI18n[Language]): Button =
    Button(
      session.form.busy.switchMap(busy => i18n.t(if busy then "checkout-placing" else "checkout-place-order"))
    ).primary
      .busy(session.form.busy)
      .onClick(session.submitOrder(state))

  private def errorSummary(session: CheckoutSession)(using i18n: AppI18n[Language]): UI =
    val labels: Seq[(FormField[?, ?], Prop[String])] =
      Seq[(FormField[?, ?], Prop[String])](
        session.ico         -> i18n.t("checkout-ico"),
        session.companyName -> i18n.t("checkout-company"),
        session.dic         -> i18n.t("checkout-dic"),
        session.fullName    -> i18n.t("checkout-full-name"),
        session.email       -> i18n.t("checkout-email"),
        session.phone       -> i18n.t("checkout-phone"),
        session.promo       -> i18n.t("cart-promo-label")
      ) ++ session.billing.labels(i18n.t("account-billing-address")) ++
        session.shipping.labels(i18n.t("checkout-shipping-title"))
    ErrorSummary(session.form)(labels*)

  // ── Step 1: Contact & Billing ──────────────────────────────────────────────

  private def contactCard(state: StorefrontState, session: CheckoutSession)(using i18n: AppI18n[Language]): UI =
    div.cssClass("mp-card")(
      h2(i18n.t("checkout-step-contact")).style(sectionTitle.margin(0.px)),
      accountPrompt(state),
      buyerBlock(session),
      FormLayout.row(
        FormLayout.cell(2)(
          TextField(session.fullName, i18n.t("checkout-full-name")).required
            .placeholder("Jan Novák")
            .autocomplete("name")
            .ui
        ),
        FormLayout.cell(2)(
          TextField(session.email, i18n.t("checkout-email")).email.required
            .placeholder("jan@example.com")
            .autocomplete("email")
            .ui
        ),
        FormLayout.cell(2)(
          TextField(session.phone, i18n.t("checkout-phone")).phone
            .placeholder("+420 601 234 567")
            .autocomplete("tel")
            .ui
        )
      ),
      session.billing.ui("billing")
    )

  /** Sign-in call-to-action for guests; a "signed in as" note once the customer is logged in. */
  private def accountPrompt(state: StorefrontState): UI =
    state.authSession.render {
      case None =>
        div
          .cssClass("mp-checkout-login")
          .style(
            rowBetween
              .flexWrap(FlexWrap.wrap)
              .gap(10.px)
              .padding(12.px, 14.px)
              .rounded(12.px)
              .bg(brandSoft)
              .border(1.px, brandBorder)
          )(
            div.style(Style.column.gap(2.px).flexGrow(1.0).minWidth(200.px))(
              span(state.i18n.t("checkout-login-title"))
                .style(Style.fontWeight(FontWeight.w700).fontSize(14.px).color(brandDark)),
              span(state.i18n.t("checkout-login-hint")).style(Style.fontSize(13.px).color(brandDark))
            ),
            Button(state.i18n.t("checkout-login-cta")).primary.small
              .icon(Icon.LogIn)
              .onClick(state.authModalOpen.set(true))
              .ui
          )
      case Some(sess) =>
        div.style(
          Style.row
            .align(Alignment.center)
            .gap(8.px)
            .padding(10.px, 14.px)
            .rounded(12.px)
            .bg(emeraldSoft)
            .border(1.px, emeraldBorder)
        )(
          span(state.i18n.t("checkout-logged-in-as", Dict("name" -> sess.displayName)))
            .style(Style.fontSize(13.px).fontWeight(FontWeight.w600).color(emeraldInk))
        )
    }

  /** "Buying as" switch; in company mode the IČO comes first and fills the rest from ARES. */
  private def buyerBlock(session: CheckoutSession)(using i18n: AppI18n[Language]): UI =
    div.style(Style.column.gap(12.px))(
      div.style(Style.column.gap(6.px))(
        span(i18n.t("checkout-buyer-type")).style(labelStyle),
        session.companyModeRef.combineLatest(i18n.t("checkout-buyer-type")).prompt.render { (company, label) =>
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
      UI.when(session.companyModeRef)(
        div
          .cssClass("mp-checkout-company")
          .style(Style.column.gap(10.px))(
            span(i18n.t("checkout-buyer-company-hint")).style(smallText),
            CompanyLookup.field(i18n, session.companyLookup, i18n.t("checkout-ico"), required = true),
            FormLayout.row(
              FormLayout.cell(2)(
                TextField(session.companyName, i18n.t("checkout-company")).required
                  .placeholder("Print Shop Pro s.r.o.")
                  .autocomplete("organization")
                  .ui
              ),
              FormLayout.cell(2)(TextField(session.dic, i18n.t("checkout-dic")).placeholder("CZ27074358").ui)
            )
          )
      )
    )

  // ── Step 2: Delivery ───────────────────────────────────────────────────────

  private def deliveryCard(state: StorefrontState, session: CheckoutSession)(using i18n: AppI18n[Language]): UI =
    div.cssClass("mp-card")(
      h2(i18n.t("checkout-step-delivery")).style(sectionTitle.margin(0.px)),
      session.optionsRef.combineLatest(session.selectedDeliv).combineLatest(i18n.language).prompt.render {
        case ((None, _), _)                 => span(i18n.t("checkout-options-loading")).style(mutedText): UI
        case ((Some(opts), selected), lang) =>
          div
            .cssClass("mp-option-grid")
            .id(CheckoutSession.DeliveryId)
            .tabIndex(-1)(
              opts.deliveryOptions
                .map(option => deliveryOption(state, session, option, selected.exists(_.id == option.id), lang))*
            ): UI
      },
      UI.when(session.selectedDeliv.mapDistinct(_.exists(!_.isPickup)))(
        div.style(
          Style.column.gap(10.px).padding(10.px, 0.px, 0.px, 0.px).borderTop(1.px, Palette.border)
        )(
          session.savedShipRef.render { saved =>
            if saved.isEmpty then
              div.style(Style.row.align(Alignment.center).gap(8.px))(
                checkbox.checked(session.sameShipRef),
                span(i18n.t("checkout-same-shipping")).style(Style.fontSize(13.px).color(inkSecondary))
              ): UI
            else savedShippingPicker(state, session, saved): UI
          },
          UI.when(session.sameShipRef.map(!_))(
            div.style(Style.column.gap(8.px))(
              span(i18n.t("checkout-shipping-title")).style(labelStyle),
              session.shipping.ui("shipping")
            )
          )
        )
      )
    )

  private def deliveryOption(
      state: StorefrontState,
      session: CheckoutSession,
      option: DeliveryOptionQuote,
      selected: Boolean,
      lang: Language
  ): UI =
    button
      .cssClass(if selected then "mp-option-card-active" else "mp-option-card")
      .disabled(!option.available)
      .onClick(session.selectedDeliv.set(Some(option)).andThen(state.loaders.spawn(session.refreshPreview(state))))(
        div.style(rowBetween)(
          span(option.name(lang)).style(Style.fontWeight(FontWeight.w700).fontSize(14.px).color(ink)),
          if option.freeShippingApplied || option.feeGross.value == BigDecimal(0) then
            reactiveBadge(state.i18n.t("checkout-free-badge"), BadgeTone.Emerald)
          else badge(formatMoney(option.feeGross, option.currency, lang), BadgeTone.Neutral)
        ),
        div.style(smallText)(option.description(lang)),
        option.unavailableReason
          .map(r => div.style(Style.fontSize(12.px).color(roseInk))(r))
          .getOrElse(UI.empty)
      )

  /** One-click picker over the account's saved delivery addresses, plus "same as billing" and "different address". */
  private def savedShippingPicker(
      state: StorefrontState,
      session: CheckoutSession,
      saved: List[SavedShippingAddress]
  ): UI =
    val ship   = session.shipping
    val choice =
      session.sameShipRef
        .combineLatest(ship.street.raw)
        .combineLatest(ship.city.raw)
        .combineLatest(ship.postalCode.raw)
        .combineLatest(ship.country.raw)
        .mapDistinct { case ((((same, street), city), postal), country) =>
          ShippingChoice.of(same, saved, street, city, postal, country)
        }
        .prompt
    div.style(Style.column.gap(8.px))(
      span(state.i18n.t("checkout-ship-to")).style(labelStyle),
      choice.render { current =>
        val titleStyle = Style.fontWeight(FontWeight.w700).fontSize(14.px).color(ink)
        def card(active: Boolean, onPick: Unit < Async, title: UI, desc: UI) =
          button
            .cssClass(if active then "mp-option-card-active mp-ship-choice" else "mp-option-card mp-ship-choice")
            .onClick(onPick.andThen(state.loaders.spawn(session.refreshPreview(state))))(title, desc)
        val billingCard = card(
          current == ShippingChoice.SameAsBilling,
          session.sameShipRef.set(true),
          span(state.i18n.t("checkout-ship-same-billing")).style(titleStyle),
          div.style(smallText)(state.i18n.t("checkout-ship-same-billing-desc"))
        )
        val savedCards = saved.zipWithIndex.map { case (s, idx) =>
          card(
            current == ShippingChoice.Saved(idx),
            session.selectSavedShipping(s.address),
            div.style(rowBetween)(
              span(s.address.street.value).style(titleStyle),
              if s.isDefault then reactiveBadge(state.i18n.t("account-default-badge"), BadgeTone.Emerald) else UI.empty
            ),
            div.style(smallText)(
              s"${s.address.postalCode.value} ${s.address.city.value}, ${s.address.countryCode.value}"
            )
          )
        }
        val newCard = card(
          current == ShippingChoice.Other,
          session.selectNewShipping,
          span(state.i18n.t("checkout-ship-new")).style(titleStyle),
          div.style(smallText)(state.i18n.t("checkout-ship-new-desc"))
        )
        val cards: Seq[UI.Ast.HtmlChildVal] =
          (billingCard :: savedCards ::: List(newCard)).map(c => c: UI.Ast.HtmlChildVal)
        div.cssClass("mp-option-grid")(cards*)
      }
    )

  // ── Step 3: Payment ────────────────────────────────────────────────────────

  private def paymentCard(session: CheckoutSession)(using i18n: AppI18n[Language]): UI =
    div.cssClass("mp-card")(
      h2(i18n.t("checkout-step-payment")).style(sectionTitle.margin(0.px)),
      session.optionsRef.combineLatest(session.selectedPay).prompt.render {
        case (None, _)              => span(i18n.t("checkout-options-loading")).style(mutedText): UI
        case (Some(opts), selected) =>
          div.cssClass("mp-option-grid")(
            opts.paymentOptions.map { option =>
              val (titleKey, descKey) = option.method match
                case PaymentMethod.BankTransferQR   => ("checkout-pay-qr", "checkout-pay-qr-desc")
                case PaymentMethod.Card             => ("checkout-pay-card", "checkout-pay-card-desc")
                case PaymentMethod.InvoiceOnAccount => ("checkout-pay-invoice", "checkout-pay-invoice-desc")
              button
                .cssClass(if selected == option.method then "mp-option-card-active" else "mp-option-card")
                .disabled(!option.available)
                .onClick(session.selectedPay.set(option.method))(
                  div.style(rowBetween)(
                    span(i18n.t(titleKey)).style(Style.fontWeight(FontWeight.w700).fontSize(14.px).color(ink)),
                    if option.method == PaymentMethod.InvoiceOnAccount && option.available then
                      opts.prefill.invoiceDueDays
                        .map(d => badge(s"Net $d", BadgeTone.Emerald))
                        .getOrElse(UI.empty)
                    else UI.empty
                  ),
                  div.style(smallText)(i18n.t(descKey)),
                  option.unavailableReason
                    .map(r => div.style(Style.fontSize(12.px).color(roseInk))(r))
                    .getOrElse(UI.empty)
                )
            }*
          ): UI
      }
    )

  // ── Step 4: Promo Code & Order Note ────────────────────────────────────────

  private def noteCard(state: StorefrontState, session: CheckoutSession)(using i18n: AppI18n[Language]): UI =
    val applyPromo = state.loaders.spawn(session.applyPromo(state))
    div.cssClass("mp-card")(
      h2(i18n.t("checkout-step-note")).style(sectionTitle.margin(0.px)),
      TextField(session.promo, i18n.t("cart-promo-label"))
        .placeholder(i18n.t("cart-promo-placeholder"))
        .onEnter(applyPromo)
        .action(
          Button(i18n.t("cart-promo-apply")).ghost.extraSmall.busy(session.promoBusy).onClick(applyPromo).ui
        )
        .ui,
      TextArea(session.note, i18n.t("checkout-note-label")).placeholder(i18n.t("checkout-note-placeholder")).ui
    )

  // ── Order Summary ──────────────────────────────────────────────────────────

  private def renderOrderSummary(
      state: StorefrontState,
      session: CheckoutSession,
      prevOpt: Option[CheckoutPreview],
      lang: Language
  ): UI =
    prevOpt match
      case None =>
        span(state.i18n.t("cfg-quote-calculating")).style(mutedText)
      case Some(prev) =>
        val pCur = prev.currency
        div.style(Style.column.gap(12.px))(
          div.style(Style.column.gap(8.px))(
            prev.lines.map { ln =>
              div.style(Style.column.gap(4.px))(
                div.style(rowBetween.fontSize(13.px))(
                  span(s"${ln.copies.value}× ${ln.product.categoryName(lang)} (${ln.runQuantity.value} pcs)")
                    .style(Style.color(inkSecondary)),
                  span(formatMoney(ln.lineNetTotal, pCur, lang)).style(Style.fontWeight(FontWeight.w600))
                ),
                div.style(Style.row.flexWrap(FlexWrap.wrap).align(Alignment.center).gap(4.px))(
                  // Cart lines re-open for editing; a quick order is still in the configurator's hands.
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
            }*
          ),
          div
            .cssClass("mp-num")
            .style(Style.column.gap(6.px).padding(12.px).rounded(12.px).bg(surfaceAlt).border(1.px, Palette.border))(
              div.style(rowBetween.fontSize(13.px))(
                span(state.i18n.t("cart-subtotal-net")).style(Style.color(inkSecondary)),
                span(formatMoney(prev.itemsNetTotal, pCur, lang))
              ),
              if prev.promoDiscountNet.value > BigDecimal(0) then
                div.style(rowBetween.fontSize(13.px))(
                  span(state.i18n.t("cart-promo-discount")).style(Style.color(emeraldInk)),
                  span(s"−${formatMoney(prev.promoDiscountNet, pCur, lang)}")
                    .style(Style.color(emeraldInk).fontWeight(FontWeight.w700))
                )
              else UI.empty,
              div.style(rowBetween.fontSize(13.px))(
                span(state.i18n.t("checkout-shipping")).style(Style.color(inkSecondary)),
                span(formatMoney(prev.shippingNet, pCur, lang))
              ),
              div.style(rowBetween.fontSize(13.px))(
                span(state.i18n.t("cart-tax")).style(Style.color(inkSecondary)),
                span(formatMoney(prev.taxTotal, pCur, lang))
              ),
              div.style(rowBetween.padding(8.px, 0.px, 0.px, 0.px).borderTop(1.px, Palette.border))(
                span(state.i18n.t("cart-total-gross")).style(Style.fontWeight(FontWeight.w700)),
                span(formatMoney(prev.grandTotalGross, pCur, lang))
                  .style(Style.fontSize(22.px).fontWeight(FontWeight.w800).color(ink))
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
    session.dockExpanded.combineLatest(i18n.t("checkout-summary-title")).prompt.render { (expanded, title) =>
      UI.fragment(
        if expanded then div.cssClass("mp-dock-backdrop").aria("hidden", "true").onClick(session.collapseDock)
        else UI.empty,
        div
          .cssClass(if expanded then "mp-dock mp-dock-open" else "mp-dock")
          .role("region")
          .aria("label", title)(
            if expanded then
              div.cssClass("mp-dock-sheet")(
                div.cssClass("mp-dock-grabber"),
                div.style(rowBetween.gap(10.px))(
                  h2(title).style(sectionTitle.margin(0.px).fontSize(16.px)),
                  IconButton(Icon.Close, i18n.t("action-close")).small.onClick(session.collapseDock).ui
                ),
                session.previewRef.combineLatest(i18n.language).prompt.render { (preview, lang) =>
                  renderOrderSummary(state, session, preview, lang)
                }
              )
            else UI.empty,
            dockError(session),
            div.cssClass("mp-dock-bar")(
              session.previewRef
                .combineLatest(i18n.language)
                .combineLatest(i18n.t("checkout-dock-toggle"))
                .prompt
                .render { case ((preview, lang), label) =>
                  button
                    .cssClass("mp-dock-toggle")
                    .aria("expanded", expanded.toString)
                    .aria("label", label)
                    .onClick(session.toggleDock)(
                      renderDockTotal(state, preview, lang),
                      span.cssClass("mp-dock-chevron")(Icons(if expanded then Icon.ChevronDown else Icon.ChevronUp, 18))
                    )
                },
              placeOrder(state, session).disabled(session.previewRef.mapDistinct(_.isEmpty)).layout("mp-dock-cta").ui
            )
          )
      )
    }

  /** The page's error, or that some fields need correcting. */
  private def dockError(session: CheckoutSession)(using AppI18n[Language]): UI =
    session.errorRef
      .combineLatest(session.form.refused)
      .combineLatest(session.form.issues)
      .mapDistinct { case ((error, refused), issues) =>
        error.orElse(Option.when(refused && issues.nonEmpty)(FieldIssue.App("checkout-validation-error")))
      }
      .prompt
      .render {
        case Some(issue) =>
          div
            .cssClass("mp-dock-error")
            .role("alert")(Icons(Icon.AlertTriangle, 15), span(FieldIssue.text(issue))): UI
        case None => UI.empty: UI
      }

  private def renderDockTotal(state: StorefrontState, prevOpt: Option[CheckoutPreview], lang: Language): UI =
    div
      .cssClass("mp-num")
      .style(Style.column.gap(1.px).minWidth(0.px).flexGrow(1.0).align(Alignment.start))(
        prevOpt match
          case None =>
            UI.fragment(
              span(state.i18n.t("cart-total-gross")).cssClass("mp-dock-label"),
              span(state.i18n.t("cfg-quote-calculating"))
                .cssClass("mp-dock-price")
                .style(Style.color(inkMuted).fontSize(15.px))
            )
          case Some(prev) =>
            val itemCount = prev.lines.map(_.copies.value).sum
            val itemsKey  = pluralKey("checkout-dock-items", itemCount, lang)
            UI.fragment(
              span(state.i18n.t("cart-total-gross")).cssClass("mp-dock-label"),
              span(formatMoney(prev.grandTotalGross, prev.currency, lang)).cssClass("mp-dock-price"),
              div
                .cssClass("mp-dock-sub")
                .style(Style.row.align(Alignment.center).gap(5.px))(
                  span(state.i18n.t(itemsKey, Dict("count" -> itemCount.toString))),
                  if prev.shippingNet.value == BigDecimal(0) then
                    UI.fragment(
                      span("·"),
                      span(state.i18n.t("checkout-dock-free-shipping")).style(Style.color(emeraldInk))
                    )
                  else UI.empty
                )
            )
      )

  private def renderConfirmation(
      state: StorefrontState,
      conf: CheckoutConfirmation,
      lang: Language
  ): UI =
    val order = conf.order
    div.style(Style.column.gap(20.px).maxWidth(820.px).margin(0.px, Length.Auto).width(100.pct))(
      div
        .cssClass("mp-card")
        .style(Style.gap(16.px))(
          div.style(Style.row.align(Alignment.center).gap(10.px))(
            reactiveBadge(state.i18n.t("confirm-badge"), BadgeTone.Emerald),
            span(order.orderNumber.value).style(Style.fontWeight(FontWeight.w800).fontSize(15.px).color(ink))
          ),
          h1(state.i18n.t("confirm-title"))
            .style(Style.margin(0.px).fontSize(26.px).fontWeight(FontWeight.w800).color(ink)),
          div.cssClass("mp-field-row")(
            div.cssClass("mp-field")(
              span(state.i18n.t("confirm-order-number")).style(smallText.fontWeight(FontWeight.w700)),
              span(order.orderNumber.value).style(Style.fontWeight(FontWeight.w700).fontSize(15.px))
            ),
            div.cssClass("mp-field")(
              span(state.i18n.t("confirm-status")).style(smallText.fontWeight(FontWeight.w700)),
              span(orderStatusLabel(order.status, lang)).style(Style.fontWeight(FontWeight.w700).fontSize(15.px))
            ),
            div.cssClass("mp-field")(
              span(state.i18n.t("confirm-amount")).style(smallText.fontWeight(FontWeight.w700)),
              span(formatMoney(order.totals.grandTotalGross, order.totals.currency, lang))
                .style(Style.fontWeight(FontWeight.w800).fontSize(18.px).color(brand))
            )
          )
        ),

      // Payment Instructions Card
      div.cssClass("mp-card")(
        h2(state.i18n.t("confirm-payment-title")).style(sectionTitle.margin(0.px)),
        conf.paymentInstructions match
          case PaymentInstructions.BankTransferQR(iban, bic, holder, vs, amount, cur, qrPayload) =>
            div.style(Style.row.flexWrap(FlexWrap.wrap).gap(24.px).align(Alignment.start))(
              div.style(Style.column.align(Alignment.center).gap(8.px))(
                QrCodeVisual(qrPayload, 168),
                span(state.i18n.t("confirm-qr-title")).style(smallText.fontWeight(FontWeight.w700))
              ),
              div.style(Style.column.gap(8.px).flexGrow(1.0).minWidth(240.px))(
                kvRow(state.i18n.t("confirm-iban"), iban.value),
                bic.map(b => kvRow(state.i18n.t("confirm-bic"), b.value)).getOrElse(UI.empty),
                kvRow(state.i18n.t("confirm-holder"), holder.value),
                kvRow(state.i18n.t("confirm-vs"), vs.value),
                kvRow(state.i18n.t("confirm-amount"), formatMoney(amount, cur, lang)),
                div.style(
                  Style.column.gap(4.px).padding(8.px).rounded(8.px).bg(surfaceAlt).border(1.px, Palette.border)
                )(
                  span(state.i18n.t("confirm-qr-payload")).style(smallText.fontWeight(FontWeight.w700)),
                  code(qrPayload).style(Style.fontSize(11.px).color(inkSecondary).fontFamily(FontFamily.Monospace))
                )
              )
            )

          case PaymentInstructions.InvoiceScheduled(dueDays, invoiceRef) =>
            div.style(
              Style.padding(14.px).rounded(12.px).bg(emeraldSoft).border(1.px, emeraldBorder).color(emeraldInk)
            )(
              div.style(Style.fontWeight(FontWeight.w700))(state.i18n.t("confirm-invoice-title")),
              p(state.i18n.t("confirm-invoice-desc", Dict("ref" -> invoiceRef.value, "days" -> dueDays.toString)))
                .style(Style.margin(4.px, 0.px, 0.px, 0.px).fontSize(14.px))
            )

          case PaymentInstructions.CardPending(_, message) =>
            div.style(Style.padding(14.px).rounded(12.px).bg(brandSoft).border(1.px, brandBorder).color(brandDark))(
              div.style(Style.fontWeight(FontWeight.w700))(state.i18n.t("confirm-card-title")),
              p(message).style(Style.margin(4.px, 0.px, 0.px, 0.px).fontSize(14.px))
            )
      ),

      // Ordered Items & Actions
      div.cssClass("mp-card")(
        h2(state.i18n.t("confirm-items-title")).style(sectionTitle.margin(0.px)),
        div.style(Style.column.gap(8.px))(
          order.lines.toList.map { ln =>
            div.style(rowBetween.fontSize(14.px))(
              span(
                s"${ln.copies.value}× ${ln.product.categoryName(lang)} · ${ln.runQuantity.value} pcs (${speedLabel(ln.speed, lang)})"
              ),
              span(formatMoney(ln.lineGrossTotal, ln.price.currency, lang)).style(Style.fontWeight(FontWeight.w700))
            )
          }*
        ),
        div.style(
          Style.row.flexWrap(FlexWrap.wrap).gap(10.px).padding(12.px, 0.px, 0.px, 0.px).borderTop(1.px, Palette.border)
        )(
          Button(state.i18n.t("confirm-btn-new")).primary.onClick(state.openBuilder()).ui,
          // A guest follows the order through its own page (the link e-mailed with it), customers in their account.
          conf.order.accessKey match
            case Some(key) =>
              Button(state.i18n.t("confirm-btn-order-link")).onClick(state.navigate(AppRoute.OrderLink(key))).ui
            case None =>
              Button(state.i18n.t("confirm-btn-orders")).onClick(state.openAccount).ui
        ),
        if conf.order.accessKey.isDefined then p(state.i18n.t("confirm-order-link-note")).style(mutedText.margin(0.px))
        else UI.empty
      ),
      conf.order.accessKey match
        case Some(key) => OrderLinkView.linkToAccountCard(state, key)
        case None      => UI.empty
    )

  private def kvRow(lbl: Signal[String], value: String): UI =
    div.style(rowBetween.fontSize(13.px))(
      span(lbl).style(Style.color(inkSecondary)),
      span(value).style(Style.fontWeight(FontWeight.w700).color(ink))
    )
end CheckoutView
