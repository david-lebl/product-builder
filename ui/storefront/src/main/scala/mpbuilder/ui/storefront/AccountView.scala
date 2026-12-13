package mpbuilder.ui.storefront

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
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

  def render(state: StorefrontState): IO[UI] =
    for addrEditor <- Ref.init(AddressEditorState())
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
            div(
              cls        := "mp-card",
              alignItems := "center",
              textAlign  := "center",
              padding    := "48px 24px",
              h1(cls := "mp-section-title", margin := "0px", state.i18n.t("account-title")),
              p(cls  := "mp-muted", margin         := "0px", state.i18n.t("account-not-signed-in")),
              button(
                cls := "mp-btn mp-btn-primary",
                onClick.run(state.authModalOpen.set(true)),
                state.i18n.t("nav-sign-in")
              )
            )

          case Some(cust) =>
            div(
              flexDirection.column,
              gap   := "22px",
              width := "100%",
              div(
                cls := "mp-row-between",
                h1(
                  margin     := "0px",
                  fontSize   := "26px",
                  fontWeight := ("800"),
                  color      := ink,
                  state.i18n.t("account-title")
                ),
                button(
                  cls := "mp-btn mp-btn-secondary mp-btn-sm",
                  onClick.run(state.signOut),
                  state.i18n.t("nav-sign-out")
                )
              ), // 1. Organization & Billing Profile
              div(
                cls := "mp-card",
                div(
                  cls := "mp-row-between",
                  h2(cls := "mp-section-title", margin := "0px", state.i18n.t("account-profile-title")),
                  div(
                    flexDirection.row,
                    gap := "6px",
                    badge(cust.segment.toString, BadgeTone.Neutral),
                    tierBadge(cust.tier)
                  )
                ),
                div(
                  cls := "mp-field-row",
                  profileField(
                    if isCs then "Kontakt" else "Contact",
                    s"${cust.contact.firstName.value} ${cust.contact.lastName.value} · ${cust.contact.email.value}"
                  ),
                  (cust.company match
                    case Some(comp) =>
                      profileField(
                        if isCs then "Společnost" else "Company",
                        s"${comp.legalName.value} (IČO ${comp.registrationNumber.value}${comp.vatId.map(v => s", DIČ ${v.value}").getOrElse("")})"
                      )
                    case None => UI.empty
                  ),
                  div(
                    cls := "mp-field",
                    span(cls := "mp-small", fontWeight := ("700"), state.i18n.t("account-payment-terms")),
                    (cust.paymentTerms match
                      case PaymentTerms.PrepaidOnly =>
                        span(fontSize := "14px", fontWeight := ("600"), color := ink, state.i18n.t("account-prepaid"))
                      case PaymentTerms.NetInvoice(days, limit) =>
                        span(
                          fontSize   := "14px",
                          fontWeight := ("700"),
                          color      := emeraldInk,
                          state.i18n.t(
                            "account-net-invoice",
                            Map("days" -> days.toString, "limit" -> formatMoney(limit.amount, limit.currency, lang))
                          )
                        )
                    )
                  )
                )
              ), // 2. Billing & Multiple Delivery Addresses (Editable)
              renderAddressesCard(
                state,
                cust,
                editor,
                addrEditor,
                isCs
              ), // 3. Order History with Visual Stepper, Decoupled Payment & Artwork Preflight
              div(
                cls := "mp-card",
                div(
                  cls := "mp-row-between",
                  h2(cls := "mp-section-title", margin := "0px", state.i18n.t("account-orders-title")),
                  badge(orders.size.toString, BadgeTone.Neutral)
                ),
                if orders.isEmpty then
                  div(
                    flexDirection.column,
                    alignItems := "center",
                    gap        := "10px",
                    padding    := "24px 0px",
                    p(cls := "mp-muted", margin := "0px", state.i18n.t("account-orders-empty")),
                    button(
                      cls := "mp-btn mp-btn-primary mp-btn-sm",
                      onClick.run(state.openBuilder()),
                      state.i18n.t("account-orders-cta")
                    )
                  )
                else
                  div(
                    flexDirection.column,
                    gap := "14px",
                    orders.map { order =>
                      OrderCard.render(
                        state,
                        order,
                        OrderAccess.Mine(order.id),
                        artworksMap.getOrElse(order.id, Nil),
                        lang
                      )
                    }
                  )
              ),
              ( // 4. Payment Options Modal
                payModalOpt match
                  case Some((ord, instr)) => OrderCard.paymentModal(state, ord, instr, lang)
                  case None               => UI.empty
              )
            )
      }

  private def renderAddressesCard(
      state: StorefrontState,
      cust: CustomerView,
      editor: AddressEditorState,
      editorRef: Ref[AddressEditorState],
      isCs: Boolean
  ): UI =
    div(
      cls := "mp-card",
      div(
        cls := "mp-row-between",
        h2(cls := "mp-section-title", margin := "0px", state.i18n.t("account-addresses-title")),
        if !editor.editing then
          button(
            cls := "mp-btn mp-btn-secondary mp-btn-sm",
            onClick.run(
              editorRef.set(
                AddressEditorState(
                  editing = true,
                  billing = AddrDraft.from(cust.billingAddress),
                  deliveries = cust.shippingAddresses.map(AddrDraft.from),
                  defaultIndex = cust.defaultShippingIndex
                )
              )
            ),
            state.i18n.t("account-edit-addresses")
          )
        else
          div(
            cls := "mp-row-xs",
            button(
              cls := "mp-btn mp-btn-secondary mp-btn-sm",
              onClick.run(editorRef.set(AddressEditorState())),
              state.i18n.t("account-cancel-edit")
            ),
            button(
              cls := "mp-btn mp-btn-primary mp-btn-sm",
              onClick.run({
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
                      .void
              }),
              state.i18n.t("account-save-addresses")
            )
          )
      ),
      if !editor.editing then
        div(
          cls := "mp-stack-md",
          profileField(
            if isCs then "Fakturační adresa" else "Billing Address",
            formatAddress(cust.billingAddress)
          ),
          div(
            cls := "mp-stack-sm",
            span(cls := "mp-small", fontWeight := ("700"), state.i18n.t("account-delivery-addresses")),
            if cust.shippingAddresses.isEmpty then
              span(cls := "mp-muted", if isCs then "Stejná jako fakturační adresa" else "Same as billing address")
            else
              div(
                cls := "mp-stack-sm",
                cust.shippingAddresses.zipWithIndex.map { case (addr, idx) =>
                  val isDef = cust.defaultShippingIndex.contains(idx) || (cust.defaultShippingIndex.isEmpty && idx == 0)
                  div(
                    flexDirection.row,
                    justifyContent  := "space-between",
                    alignItems      := "center",
                    gap             := "8px",
                    padding         := "10px 12px",
                    borderRadius    := "10px",
                    backgroundColor := (if isDef then brandSoft else surfaceAlt),
                    border          := s"1px solid ${(if isDef then brandBorder else Palette.borderDefault)}",
                    span(fontSize := "13px", fontWeight := ("600"), color := ink, formatAddress(addr)),
                    if isDef then badge(if isCs then "Výchozí" else "Default", BadgeTone.Brand) else UI.empty
                  )
                }
              )
          )
        )
      else
        div(
          cls := "mp-stack-md",
          (editor.error match
            case Some(err) => alertBanner(BadgeTone.Rose, span(err), Nil)
            case None      => UI.empty
          ), // Billing editor
          div(
            cls             := "mp-stack-sm",
            padding         := "12px",
            borderRadius    := "10px",
            backgroundColor := surfaceAlt,
            border          := s"1px solid ${Palette.borderDefault}",
            span(cls := "mp-label", state.i18n.t("account-billing-address")),
            addressInputs(
              editor.billing,
              isCs,
              next => editorRef.updateAndGet(_.copy(billing = next, error = None)).void
            )
          ), // Multiple delivery addresses editor
          div(
            cls := "mp-stack-sm",
            div(
              cls := "mp-row-between",
              span(cls := "mp-label", state.i18n.t("account-delivery-addresses")),
              button(
                cls := "mp-btn mp-btn-secondary mp-btn-sm",
                onClick.run(
                  editorRef
                    .updateAndGet(cur =>
                      cur.copy(
                        deliveries = cur.deliveries :+ AddrDraft.empty,
                        defaultIndex = cur.defaultIndex.orElse(Some(0))
                      )
                    )
                    .void
                ),
                state.i18n.t("account-add-delivery")
              )
            ),
            if editor.deliveries.isEmpty then
              span(
                cls := "mp-muted",
                if isCs then "Žádné uložené doručovací adresy." else "No saved delivery addresses yet."
              )
            else
              div(
                cls := "mp-stack-sm",
                editor.deliveries.zipWithIndex.map { case (draft, idx) =>
                  val isDef = editor.defaultIndex.contains(idx)
                  div(
                    flexDirection.column,
                    gap             := "8px",
                    padding         := "12px",
                    borderRadius    := "10px",
                    backgroundColor := (if isDef then brandSoft else surfaceAlt),
                    border          := s"1px solid ${(if isDef then brandBorder else Palette.borderDefault)}",
                    div(
                      cls := "mp-row-between",
                      div(
                        cls := "mp-row-xs",
                        span(fontWeight := ("700"), fontSize := "13px", s"#${idx + 1}"),
                        if isDef then badge(if isCs then "Výchozí" else "Default", BadgeTone.Brand)
                        else
                          button(
                            cls := "mp-btn mp-btn-ghost mp-btn-sm",
                            onClick.run(editorRef.updateAndGet(_.copy(defaultIndex = Some(idx))).void),
                            state.i18n.t("account-set-default")
                          )
                      ),
                      button(
                        cls := "mp-btn mp-btn-danger mp-btn-sm",
                        onClick.run(editorRef.updateAndGet { cur =>
                          val remaining = cur.deliveries.patch(idx, Nil, 1)
                          val nextDef   = cur.defaultIndex match
                            case Some(d) if d == idx => Option.when(remaining.nonEmpty)(0)
                            case Some(d) if d > idx  => Some(d - 1)
                            case other               => other
                          cur.copy(deliveries = remaining, defaultIndex = nextDef)
                        }.void),
                        state.i18n.t("account-remove-address")
                      )
                    ),
                    addressInputs(
                      draft,
                      isCs,
                      next =>
                        editorRef
                          .updateAndGet(cur => cur.copy(deliveries = cur.deliveries.updated(idx, next), error = None))
                          .void
                    )
                  )
                }
              )
          )
        )
    )

  private def addressInputs(draft: AddrDraft, isCs: Boolean, onChange: AddrDraft => IO[Unit]): UI =
    div(
      cls := "mp-field-row",
      div(
        cls := "mp-field",
        label(cls := "mp-small", if isCs then "Ulice a č. p." else "Street"),
        input(
          cls := "mp-input",
          bindValue(draft.street),
          onInput.mapToValue.runWith(v => onChange(draft.copy(street = v)))
        )
      ),
      div(
        cls := "mp-field",
        label(cls := "mp-small", if isCs then "Město" else "City"),
        input(cls := "mp-input", bindValue(draft.city), onInput.mapToValue.runWith(v => onChange(draft.copy(city = v))))
      ),
      div(
        cls      := "mp-field",
        maxWidth := "140px",
        label(cls := "mp-small", if isCs then "PSČ" else "Postal Code"),
        input(
          cls := "mp-input",
          bindValue(draft.postalCode),
          onInput.mapToValue.runWith(v => onChange(draft.copy(postalCode = v)))
        )
      ),
      div(
        cls      := "mp-field",
        maxWidth := "96px",
        label(cls := "mp-small", if isCs then "Země" else "Country"),
        input(
          cls := "mp-input",
          bindValue(draft.countryCode),
          onInput.mapToValue.runWith(v => onChange(draft.copy(countryCode = v)))
        )
      )
    )

  private def formatAddress(a: Address): String = OrderCard.formatAddress(a)

  private def profileField(title: String, value: String): UI = OrderCard.profileField(title, value)
