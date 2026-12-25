package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.{Button as _, TextArea as _, *, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.customers.*
import mpbuilder.shared.*
import mpbuilder.storefront.OrderAccess
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.form.{FieldIssue, Form}
import mpbuilder.ui.kit.i18n.AppI18n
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

  def render(state: StorefrontState): Node =
    div(
      display.contents,
      child <-- state.currentCustomer.splitOption(
        (_, customer) => accountPage(state, customer.distinct),
        ifEmpty = notSignedIn(state)
      )
    )

  private def notSignedIn(state: StorefrontState): HtmlElement =
    div(
      cls        := "mp-card",
      alignItems := "center",
      textAlign  := "center",
      padding    := "48px 24px",
      h1(sectionTitle, margin := "0", child.text <-- state.i18n.t("account-title")),
      p(mutedText, margin     := "0", child.text <-- state.i18n.t("account-not-signed-in")),
      Button(state.i18n.t("nav-sign-in"), state.authModalOpen.set(true)).primary.ui
    )

  private def accountPage(state: StorefrontState, customer: Signal[CustomerView]): HtmlElement =
    given AppI18n[Language] = state.i18n
    val lang                = state.i18n.language.signal
    val editor              = AddressEditor(state)
    div(
      flexDirection.column,
      gap   := "22px",
      width := "100%",
      div(
        rowBetween,
        h1(
          margin     := "0",
          fontSize   := "26px",
          fontWeight := "800",
          color      := ink,
          child.text <-- state.i18n.t("account-title")
        ),
        Button(state.i18n.t("nav-sign-out"), state.signOut).small.ui
      ),
      child <-- customer.combineWithFn(lang)(profileCard(state, _, _)),
      div(
        cls := "mp-card",
        child <-- editor.editing.map(
          if _ then editor.ui
          else
            div(
              display.contents,
              div(
                rowBetween,
                h2(sectionTitle, margin := "0", child.text <-- state.i18n.t("account-addresses-title")),
                Button(state.i18n.t("account-edit-addresses"), customer.current.flatMap(editor.open)).small.ui
              ),
              child <-- customer.combineWithFn(lang)(addresses(state, _, _))
            )
        )
      ),
      orderHistory(state),
      OrderCard.paymentModal(state)
    )

  /** Organization & Billing Profile */
  private def profileCard(state: StorefrontState, cust: CustomerView, lang: Language): HtmlElement =
    val isCs = lang == Language.Cs
    div(
      cls := "mp-card",
      div(
        rowBetween,
        h2(sectionTitle, margin := "0", child.text <-- state.i18n.t("account-profile-title")),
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
        cust.company match
          case Some(comp) =>
            profileField(
              if isCs then "Společnost" else "Company",
              s"${comp.legalName.value} (IČO ${comp.registrationNumber.value}${comp.vatId.map(v => s", DIČ ${v.value}").getOrElse("")})"
            )
          case None => emptyNode,
        div(
          cls := "mp-field",
          span(smallText, fontWeight := "700", child.text <-- state.i18n.t("account-payment-terms")),
          cust.paymentTerms match
            case PaymentTerms.PrepaidOnly =>
              span(
                fontSize   := "14px",
                fontWeight := "600",
                color      := ink,
                child.text <-- state.i18n.t("account-prepaid")
              )
            case PaymentTerms.NetInvoice(days, limit) =>
              span(
                fontSize   := "14px",
                fontWeight := "700",
                color      := emeraldInk,
                child.text <-- state.i18n.t(
                  "account-net-invoice",
                  Map("days" -> days.toString, "limit" -> formatMoney(limit.amount, limit.currency, lang))
                )
              )
        )
      )
    )

  private def addresses(state: StorefrontState, cust: CustomerView, lang: Language): HtmlElement =
    val isCs = lang == Language.Cs
    div(
      stackMd,
      profileField(
        if isCs then "Fakturační adresa" else "Billing Address",
        formatAddress(cust.billingAddress)
      ),
      div(
        stackSm,
        span(smallText, fontWeight := "700", child.text <-- state.i18n.t("account-delivery-addresses")),
        if cust.shippingAddresses.isEmpty then
          span(mutedText, if isCs then "Stejná jako fakturační adresa" else "Same as billing address")
        else
          div(
            stackSm,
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
                border          := s"1px solid ${(if isDef then brandBorder else Palette.edge)}",
                span(fontSize := "13px", fontWeight := "600", color := ink, formatAddress(addr)),
                if isDef then badge(if isCs then "Výchozí" else "Default", BadgeTone.Brand) else emptyNode
              )
            }
          )
      )
    )

  /** Order History with Visual Stepper, Decoupled Payment & Artwork Preflight */
  private def orderHistory(state: StorefrontState): HtmlElement =
    div(
      cls := "mp-card",
      div(
        rowBetween,
        h2(sectionTitle, margin := "0", child.text <-- state.i18n.t("account-orders-title")),
        child <-- state.orders.mapDistinct(_.size).map(n => badge(n.toString, BadgeTone.Neutral))
      ),
      child.maybe <-- state.orders
        .mapDistinct(_.isEmpty)
        .map(
          Option.when(_)(
            div(
              flexDirection.column,
              alignItems := "center",
              gap        := "10px",
              padding    := "24px 0",
              p(mutedText, margin := "0", child.text <-- state.i18n.t("account-orders-empty")),
              Button(state.i18n.t("account-orders-cta"), state.openBuilder()).primary.small.ui
            )
          )
        ),
      div(
        flexDirection.column,
        gap := "14px",
        children <-- state.orders.signal.split(_.id)((id, _, order) =>
          OrderCard.render(
            state,
            order,
            OrderAccess.Mine(id),
            state.orderArtworks.map(_.getOrElse(id, Nil))
          )
        )
      )
    )

  /** Edits a copy of the customer's addresses; nothing changes until it is saved. */
  private final class AddressEditor(state: StorefrontState)(using i18n: AppI18n[Language]):

    /** `number` identifies the row while editing; it is unique within the list, not its position. */
    private final class Row(val number: Int):
      val address: AddressFields = AddressFields(s"account-delivery-$number")

    private val opened: VarRef[Boolean]       = VarRef(false)
    private val billing: AddressFields        = AddressFields("account-billing")
    private val deliveries: VarRef[List[Row]] = VarRef(Nil)
    private val default: VarRef[Option[Int]]  = VarRef(None)
    private val form: Form                    =
      Form.dynamic(billing.fields ++ deliveries.now().flatMap(_.address.fields))

    val editing: Signal[Boolean] = opened.signal.distinct

    def open(customer: CustomerView): UIO[Unit] =
      val rows = customer.shippingAddresses.zipWithIndex.map((address, index) => address -> Row(index + 1))
      for
        _ <- form.reset
        _ <- billing.fill(customer.billingAddress)
        _ <- ZIO.foreachDiscard(rows)((address, row) => row.address.fill(address))
        _ <- deliveries.set(rows.map(_._2))
        _ <- default.set(customer.defaultShippingIndex.flatMap(rows.lift).map(_._2.number))
        _ <- opened.set(true)
      yield ()

    private def add: UIO[Unit] =
      val row = Row(deliveries.now().map(_.number).maxOption.getOrElse(0) + 1)
      deliveries.update(_ :+ row) *>
        default.update(_.orElse(deliveries.now().headOption.map(_.number))) *>
        row.address.street.focus

    private def remove(number: Int): UIO[Unit] =
      deliveries.update(_.filterNot(_.number == number)) *>
        default.update {
          case Some(`number`) => deliveries.now().headOption.map(_.number)
          case other          => other
        }

    private def save: UIO[Unit] = form.submit(
      for
        bill  <- billing.result
        saved <- deliveries
          .now()
          .foldRight[Either[FieldIssue, List[Address]]](Right(Nil))((row, rest) =>
            for
              address <- row.address.result
              others  <- rest
            yield address :: others
          )
      yield (bill, saved)
    ) { (bill, saved) =>
      val index = deliveries.now().indexWhere(row => default.now().contains(row.number))
      state
        .updateMyAddresses(bill, saved, Option.when(saved.nonEmpty)(index.max(0)))
        .flatMap(opened.set(false).when(_))
        .unit
    }

    def ui: HtmlElement =
      FormLayout.form(save)(
        div(
          rowBetween,
          h2(sectionTitle, margin := "0", child.text <-- i18n.t("account-addresses-title")),
          div(
            rowXs,
            Button(i18n.t("account-cancel-edit"), opened.set(false)).small.ui,
            Button.submit(i18n.t("account-save-addresses")).primary.small.loading(form.busy).ui
          )
        ),
        FormLayout.issue(form.issue),
        div(
          stackSm,
          padding         := "12px",
          borderRadius    := "10px",
          backgroundColor := surfaceAlt,
          border          := s"1px solid ${Palette.edge}",
          span(labelStyle, child.text <-- i18n.t("account-billing-address")),
          billing.ui("billing", ("Vodičkova 12", "Praha", "11000"))
        ),
        div(
          stackSm,
          div(
            rowBetween,
            span(labelStyle, child.text <-- i18n.t("account-delivery-addresses")),
            Button(i18n.t("account-add-delivery"), add).small.ui
          ),
          child.maybe <-- deliveries
            .mapDistinct(_.isEmpty)
            .map(Option.when(_)(span(mutedText, child.text <-- i18n.t("account-no-deliveries")))),
          div(stackSm, children <-- deliveries.signal.split(_.number)((_, row, _) => rowEditor(row)))
        )
      )

    private def rowEditor(row: Row): HtmlElement =
      val isDefault = default.mapDistinct(_.contains(row.number))
      div(
        flexDirection.column,
        gap          := "8px",
        padding      := "12px",
        borderRadius := "10px",
        backgroundColor <-- isDefault.map(if _ then brandSoft else surfaceAlt),
        border <-- isDefault.map(on => s"1px solid ${if on then brandBorder else Palette.edge}"),
        div(
          rowBetween,
          div(
            rowXs,
            span(
              fontWeight := "700",
              fontSize   := "13px",
              child.text <-- deliveries.map(rows => s"#${rows.indexWhere(_.number == row.number) + 1}")
            ),
            child <-- isDefault.map(
              if _ then reactiveBadge(i18n.t("account-default-badge"), BadgeTone.Brand)
              else Button(i18n.t("account-set-default"), default.set(Some(row.number))).ghost.small.ui
            )
          ),
          Button(i18n.t("account-remove-address"), remove(row.number)).danger.small.ui
        ),
        row.address.ui("shipping", ("Doručovací 5", "Brno", "60200"))
      )

  private def formatAddress(a: Address): String = OrderCard.formatAddress(a)

  private def profileField(title: String, value: String): Node = OrderCard.profileField(title, value)
