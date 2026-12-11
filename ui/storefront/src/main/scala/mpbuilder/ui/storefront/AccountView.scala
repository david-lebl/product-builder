package mpbuilder.ui.storefront

import kyo.*
import mpbuilder.ui.shared.KyoOps.*
import kyo.UI.*
import kyo.Style.*
import mpbuilder.artwork.*
import mpbuilder.customers.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.storefront.OrderAccess
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.Icons
import mpbuilder.ui.shared.components.LineSpecFormat
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Customer Account & Order History page displaying:
  *   - Organization & Billing Profile with color-coded tier badge
  *   - Editable Billing Address & Multiple Delivery Addresses (with default selection)
  *   - Order History with 5-step visual progress bar, separate Payment Status badge,
  *     "View Payment Options" modal for unpaid orders, and Artwork Preflight status + Re-upload
  */
object AccountView:

  private final case class AddrDraft(
      street: String,
      city: String,
      postalCode: String,
      countryCode: String
  ):
    def toAddress: Option[Address] =
      for
        s <- Option.when(street.trim.nonEmpty)(NonEmptyString.unsafe(street.trim))
        c <- Option.when(city.trim.nonEmpty)(NonEmptyString.unsafe(city.trim))
        p <- Option.when(postalCode.trim.nonEmpty)(NonEmptyString.unsafe(postalCode.trim))
        k <- Option.when(countryCode.trim.nonEmpty)(NonEmptyString.unsafe(countryCode.trim))
      yield Address(s, c, p, k)

  private object AddrDraft:
    def from(a: Address): AddrDraft =
      AddrDraft(a.street.value, a.city.value, a.postalCode.value, a.countryCode.value)
    val empty: AddrDraft = AddrDraft("", "", "", "CZ")

  private final case class AddressEditorState(
      editing: Boolean = false,
      billing: AddrDraft = AddrDraft.empty,
      deliveries: List[AddrDraft] = Nil,
      defaultIndex: Option[Int] = None,
      error: Option[String] = None
  )

  def render(state: StorefrontState): UI < Sync =
    for addrEditor <- Signal.initRef(AddressEditorState())
    yield
      val combined =
        state.currentCustomer
          .combineLatest(state.orders)
          .combineLatest(state.orderArtworks)
          .combineLatest(state.paymentModal)
          .combineLatest(addrEditor)
          .combineLatest(state.i18n.language)

      combined.render { case (((((custOpt, orders), artworksMap), payModalOpt), editor), lang) =>
        val isCs = lang == Language.Cs
        custOpt match
          case None =>
            div
              .cssClass("mp-card")
              .style(Style.align(Alignment.center).textAlign(TextAlign.center).padding(48.px, 24.px))(
                h1(state.i18n.t("account-title")).style(sectionTitle.margin(0.px)),
                p(state.i18n.t("account-not-signed-in")).style(mutedText.margin(0.px)),
                button
                  .cssClass("mp-btn mp-btn-primary")
                  .onClick(state.authModalOpen.set(true))(state.i18n.t("nav-sign-in"))
              )

          case Some(cust) =>
            div.style(Style.column.gap(22.px).width(100.pct))(
              div.style(rowBetween)(
                h1(state.i18n.t("account-title"))
                  .style(Style.margin(0.px).fontSize(26.px).fontWeight(FontWeight.w800).color(ink)),
                button
                  .cssClass("mp-btn mp-btn-secondary mp-btn-sm")
                  .onClick(state.signOut)(state.i18n.t("nav-sign-out"))
              ),

              // 1. Organization & Billing Profile
              div.cssClass("mp-card")(
                div.style(rowBetween)(
                  h2(state.i18n.t("account-profile-title")).style(sectionTitle.margin(0.px)),
                  div.style(Style.row.gap(6.px))(
                    badge(cust.segment.toString, BadgeTone.Neutral),
                    tierBadge(cust.tier)
                  )
                ),
                div.cssClass("mp-field-row")(
                  profileField(
                    if isCs then "Kontakt" else "Contact",
                    s"${cust.contact.firstName.value} ${cust.contact.lastName.value} · ${cust.contact.email.value}"
                  ),
                  cust.company match
                    case Some(comp) =>
                      profileField(
                        if isCs then "Společnost" else "Company",
                        s"${comp.legalName.value} (IČO ${comp.registrationNumber.value}${comp.vatId.map(v => s", DIČ ${v.value}").getOrElse("")})"
                      )
                    case None => UI.empty,
                  div.cssClass("mp-field")(
                    span(state.i18n.t("account-payment-terms")).style(smallText.fontWeight(FontWeight.w700)),
                    cust.paymentTerms match
                      case PaymentTerms.PrepaidOnly =>
                        span(state.i18n.t("account-prepaid"))
                          .style(Style.fontSize(14.px).fontWeight(FontWeight.w600).color(ink))
                      case PaymentTerms.NetInvoice(days, limit) =>
                        span(
                          state.i18n.t(
                            "account-net-invoice",
                            Dict("days" -> days.toString, "limit" -> formatMoney(limit.amount, limit.currency, lang))
                          )
                        ).style(Style.fontSize(14.px).fontWeight(FontWeight.w700).color(emeraldInk))
                  )
                )
              ),

              // 2. Billing & Multiple Delivery Addresses (Editable)
              renderAddressesCard(state, cust, editor, addrEditor, isCs),

              // 3. Order History with Visual Stepper, Decoupled Payment & Artwork Preflight
              div.cssClass("mp-card")(
                div.style(rowBetween)(
                  h2(state.i18n.t("account-orders-title")).style(sectionTitle.margin(0.px)),
                  badge(orders.size.toString, BadgeTone.Neutral)
                ),
                if orders.isEmpty then
                  div.style(Style.column.align(Alignment.center).gap(10.px).padding(24.px, 0.px))(
                    p(state.i18n.t("account-orders-empty")).style(mutedText.margin(0.px)),
                    button
                      .cssClass("mp-btn mp-btn-primary mp-btn-sm")
                      .onClick(state.openBuilder())(state.i18n.t("account-orders-cta"))
                  )
                else
                  div.style(Style.column.gap(14.px))(
                    orders.map { order =>
                      OrderCard.render(
                        state,
                        order,
                        OrderAccess.Mine(order.id),
                        artworksMap.getOrElse(order.id, Nil),
                        lang
                      )
                    }*
                  )
              ),

              // 4. Payment Options Modal
              payModalOpt match
                case Some((ord, instr)) => OrderCard.paymentModal(state, ord, instr, lang)
                case None               => UI.empty
            )
      }

  private def renderAddressesCard(
      state: StorefrontState,
      cust: CustomerView,
      editor: AddressEditorState,
      editorRef: SignalRef[AddressEditorState],
      isCs: Boolean
  ): UI =
    div.cssClass("mp-card")(
      div.style(rowBetween)(
        h2(state.i18n.t("account-addresses-title")).style(sectionTitle.margin(0.px)),
        if !editor.editing then
          button
            .cssClass("mp-btn mp-btn-secondary mp-btn-sm")
            .onClick(
              editorRef.set(
                AddressEditorState(
                  editing = true,
                  billing = AddrDraft.from(cust.billingAddress),
                  deliveries = cust.shippingAddresses.map(AddrDraft.from),
                  defaultIndex = cust.defaultShippingIndex
                )
              )
            )(state.i18n.t("account-edit-addresses"))
        else
          div.style(rowXs)(
            button
              .cssClass("mp-btn mp-btn-secondary mp-btn-sm")
              .onClick(editorRef.set(AddressEditorState()))(state.i18n.t("account-cancel-edit")),
            button
              .cssClass("mp-btn mp-btn-primary mp-btn-sm")
              .onClick {
                (editor.billing.toAddress, editor.deliveries.map(_.toAddress)) match
                  case (Some(bill), delivOpts) if delivOpts.forall(_.isDefined) =>
                    val delivs = delivOpts.flatten
                    val defIdx =
                      editor.defaultIndex.filter(i => i >= 0 && i < delivs.size).orElse(Option.when(delivs.nonEmpty)(0))
                    for
                      _ <- state.updateMyAddresses(bill, delivs, defIdx)
                      _ <- editorRef.set(AddressEditorState())
                    yield ()
                  case _ =>
                    editorRef
                      .updateAndGet(_.copy(error = Some(if isCs then "Vyplňte všechna pole adresy."
                      else "Please fill in all address fields.")))
                      .unit
              }(state.i18n.t("account-save-addresses"))
          )
      ),
      if !editor.editing then
        div.style(stackMd)(
          profileField(
            if isCs then "Fakturační adresa" else "Billing Address",
            formatAddress(cust.billingAddress)
          ),
          div.style(stackSm)(
            span(state.i18n.t("account-delivery-addresses")).style(smallText.fontWeight(FontWeight.w700)),
            if cust.shippingAddresses.isEmpty then
              span(if isCs then "Stejná jako fakturační adresa" else "Same as billing address").style(mutedText)
            else
              div.style(stackSm)(
                cust.shippingAddresses.zipWithIndex.map { case (addr, idx) =>
                  val isDef = cust.defaultShippingIndex.contains(idx) || (cust.defaultShippingIndex.isEmpty && idx == 0)
                  div.style(
                    Style.row
                      .justify(Justification.spaceBetween)
                      .align(Alignment.center)
                      .gap(8.px)
                      .padding(10.px, 12.px)
                      .rounded(10.px)
                      .bg(if isDef then brandSoft else surfaceAlt)
                      .border(1.px, if isDef then brandBorder else Palette.border)
                  )(
                    span(formatAddress(addr)).style(Style.fontSize(13.px).fontWeight(FontWeight.w600).color(ink)),
                    if isDef then badge(if isCs then "Výchozí" else "Default", BadgeTone.Brand) else UI.empty
                  )
                }*
              )
          )
        )
      else
        div.style(stackMd)(
          editor.error match
            case Some(err) => alertBanner(BadgeTone.Rose, span(err), Nil)
            case None      => UI.empty,
          // Billing editor
          div.style(stackSm.padding(12.px).rounded(10.px).bg(surfaceAlt).border(1.px, Palette.border))(
            span(state.i18n.t("account-billing-address")).style(labelStyle),
            addressInputs(
              editor.billing,
              isCs,
              next => editorRef.updateAndGet(_.copy(billing = next, error = None)).unit
            )
          ),
          // Multiple delivery addresses editor
          div.style(stackSm)(
            div.style(rowBetween)(
              span(state.i18n.t("account-delivery-addresses")).style(labelStyle),
              button
                .cssClass("mp-btn mp-btn-secondary mp-btn-sm")
                .onClick(
                  editorRef
                    .updateAndGet(cur =>
                      cur.copy(
                        deliveries = cur.deliveries :+ AddrDraft.empty,
                        defaultIndex = cur.defaultIndex.orElse(Some(0))
                      )
                    )
                    .unit
                )(state.i18n.t("account-add-delivery"))
            ),
            if editor.deliveries.isEmpty then
              span(if isCs then "Žádné uložené doručovací adresy." else "No saved delivery addresses yet.")
                .style(mutedText)
            else
              div.style(stackSm)(
                editor.deliveries.zipWithIndex.map { case (draft, idx) =>
                  val isDef = editor.defaultIndex.contains(idx)
                  div.style(
                    Style.column
                      .gap(8.px)
                      .padding(12.px)
                      .rounded(10.px)
                      .bg(if isDef then brandSoft else surfaceAlt)
                      .border(1.px, if isDef then brandBorder else Palette.border)
                  )(
                    div.style(rowBetween)(
                      div.style(rowXs)(
                        span(s"#${idx + 1}").style(Style.fontWeight(FontWeight.w700).fontSize(13.px)),
                        if isDef then badge(if isCs then "Výchozí" else "Default", BadgeTone.Brand)
                        else
                          button
                            .cssClass("mp-btn mp-btn-ghost mp-btn-sm")
                            .onClick(editorRef.updateAndGet(_.copy(defaultIndex = Some(idx))).unit)(
                              state.i18n.t("account-set-default")
                            )
                      ),
                      button
                        .cssClass("mp-btn mp-btn-danger mp-btn-sm")
                        .onClick(
                          editorRef.updateAndGet { cur =>
                            val remaining = cur.deliveries.patch(idx, Nil, 1)
                            val nextDef   = cur.defaultIndex match
                              case Some(d) if d == idx => Option.when(remaining.nonEmpty)(0)
                              case Some(d) if d > idx  => Some(d - 1)
                              case other               => other
                            cur.copy(deliveries = remaining, defaultIndex = nextDef)
                          }.unit
                        )(state.i18n.t("account-remove-address"))
                    ),
                    addressInputs(
                      draft,
                      isCs,
                      next =>
                        editorRef
                          .updateAndGet(cur => cur.copy(deliveries = cur.deliveries.updated(idx, next), error = None))
                          .unit
                    )
                  )
                }*
              )
          )
        )
    )

  private def addressInputs(draft: AddrDraft, isCs: Boolean, onChange: AddrDraft => Unit < Async): UI =
    div.cssClass("mp-field-row")(
      div.cssClass("mp-field")(
        label(if isCs then "Ulice a č. p." else "Street").style(smallText),
        input.cssClass("mp-input").value(draft.street).onInput(v => onChange(draft.copy(street = v)))
      ),
      div.cssClass("mp-field")(
        label(if isCs then "Město" else "City").style(smallText),
        input.cssClass("mp-input").value(draft.city).onInput(v => onChange(draft.copy(city = v)))
      ),
      div
        .cssClass("mp-field")
        .style(Style.maxWidth(140.px))(
          label(if isCs then "PSČ" else "Postal Code").style(smallText),
          input.cssClass("mp-input").value(draft.postalCode).onInput(v => onChange(draft.copy(postalCode = v)))
        ),
      div
        .cssClass("mp-field")
        .style(Style.maxWidth(96.px))(
          label(if isCs then "Země" else "Country").style(smallText),
          input.cssClass("mp-input").value(draft.countryCode).onInput(v => onChange(draft.copy(countryCode = v)))
        )
    )

  private def formatAddress(a: Address): String = OrderCard.formatAddress(a)

  private def profileField(title: String, value: String): UI = OrderCard.profileField(title, value)
