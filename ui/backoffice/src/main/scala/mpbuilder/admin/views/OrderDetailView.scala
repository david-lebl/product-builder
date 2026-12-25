package mpbuilder.admin.views

import com.raquo.laminar.api.L.{Button as _, *}
import mpbuilder.admin.state.{AdminRoute, BackofficeState}
import mpbuilder.admin.state.StaffIssue.refuse
import mpbuilder.admin.views.orders.{OrderActions, OrderArtwork, OrderLines}
import mpbuilder.admin.views.orders.OrderLines.totalRow
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.{ActionMenu, Button, ConfirmDialog, FormLayout, TabBar, TextField}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.{Field, Form}
import mpbuilder.ui.shared.form.DomainRules
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.shared.components.CommonComponents.*
import zio.*

/** Order Detail & Manual Intake Workspace of `state.selectedOrder`:
  *   - Header with the order number, the button proceeding to the next stage and the menu of the other actions; status,
  *     payment, priority & deadline underneath
  *   - Embedded mode (Master-Detail side pane): a single column with sub-tabs (Items & Summary | Artwork | Customer &
  *     Payment | Notes & History)
  *   - Full-screen mode (`AdminRoute.OrderDetail`): two columns with `← Back` navigation
  *
  * The workspace is created once per order; its refreshes only update what changed.
  */
object OrderDetailView:

  private enum DetailTab derives CanEqual:
    case Items, Artwork, CustomerPayment, NotesHistory

  def render(state: BackofficeState, embedded: Boolean = false): HtmlElement =
    val dialog     = ConfirmDialog.Handle("order-dialog")
    val actionMenu = ActionMenu.Handle()
    div(
      display.contents,
      loading(state, embedded),
      children <-- state.selectedOrder.signal
        .map(_.toList)
        .split(_.id)((_, _, order) => Workspace(state, order.distinct, embedded, dialog, actionMenu).ui),
      dialog.render(using state.i18n)
    )

  private def backButton(state: BackofficeState): Button =
    Button(state.i18n.t("adm-od-back"), state.navigate(AdminRoute.Orders)).small.icon(Icon.ArrowLeft)

  private def loading(state: BackofficeState, embedded: Boolean): HtmlElement =
    div(
      cls := "mp-card",
      hidden <-- state.selectedOrder.mapDistinct(_.isDefined),
      div(
        rowBetween,
        span(mutedText, child.text <-- state.i18n.t("adm-od-loading")),
        Option.when(!embedded)(backButton(state).ui)
      )
    )

  private final class Workspace(
      state: BackofficeState,
      order: Signal[OrderView],
      embedded: Boolean,
      dialog: ConfirmDialog.Handle,
      actionMenu: ActionMenu.Handle
  ):
    private given i18n: AppI18n[Language] = state.i18n

    private val canIntake = state.auth.mapDistinct(state.canIntake)
    private val canManage = state.auth.mapDistinct(state.canManage)
    private val actions   = OrderActions(state, dialog, actionMenu)

    /** A display-only section, following the order and the language as a whole. */
    private def section(view: (OrderView, Language) => HtmlElement): HtmlElement =
      div(display.contents, child <-- order.combineWithFn(i18n.language)(view))

    private val linesSection    = OrderLines(state, order, canIntake).ui
    private val artworkSection  = OrderArtwork(state, dialog, order, canIntake).ui
    private val customerSection = section(customer)
    private val totalsSection   = section(totals)
    private val timelineSection = section(timeline)
    private val notesSection    = notes
    private val paymentSection  =
      div(display.contents, child <-- order.combineWithFn(canManage, i18n.language)(payment))

    val ui: HtmlElement =
      div(
        stackMd,
        width := "100%",
        header,
        child.maybe <-- order.map(_.status).distinct.combineWithFn(i18n.language)(statusBanner),
        section(summaryStrip),
        if embedded then tabbed else columns
      )

    private def header: HtmlElement =
      div(
        cls := "mp-detail-head",
        div(
          cls := "mp-detail-head-row",
          div(
            rowSm,
            minWidth := "0",
            flexGrow := 1.0,
            Option.when(!embedded)(backButton(state).mods(flexShrink := 0.0).ui),
            h1(
              margin     := "0",
              fontSize   := (if embedded then "19px" else "24px"),
              fontWeight := "800",
              color      := ink,
              child.text <-- order.map(_.orderNumber.value)
            )
          ),
          child <-- order.combineWithFn(canIntake, canManage, i18n.language)((ord, intake, manages, lang) =>
            if intake || manages then actions.bar(ord, intake, manages, lang)
            else
              badge(
                if lang == Language.Cs then "Pouze čtení (Prepress)" else "Read-only Intake (Prepress)",
                BadgeTone.Neutral
              )
          )
        ),
        child <-- order.combineWithFn(i18n.language)((ord, lang) =>
          div(
            cls := "mp-detail-tags-row",
            badge(orderStatusLabel(ord.status, lang), orderStatusTone(ord.status)),
            paymentStatusBadge(ord.payment.status, lang),
            priorityBadge(ord.priority, lang),
            span(smallText, s"· ${ord.customer.companyName.map(_.value).getOrElse(ord.customer.fullName.value)}")
          )
        )
      )

    /** Side pane: one column with compact sub-tabs. */
    private def tabbed: HtmlElement =
      def under(content: HtmlElement): HtmlElement =
        div(padding := "12px 0 0 0", borderTop := s"1px solid ${Palette.edge}", content)

      val tab      = VarRef(DetailTab.Items)
      val items    = div(stackMd, linesSection, under(totalsSection))
      val customer = div(stackMd, paymentSection, under(customerSection))
      val history  = div(stackMd, notesSection, under(timelineSection))
      div(
        stackMd,
        child <-- tab.signal.combineWithFn(order, state.selectedOrderArtwork.signal, i18n.language) {
          (active, ord, artworks, lang) =>
            val isCs = lang == Language.Cs
            TabBar.render[DetailTab](
              items = List(
                TabBar.TabItem(DetailTab.Items, if isCs then "Položky" else "Items", Some(ord.lines.size)),
                TabBar.TabItem(DetailTab.Artwork, if isCs then "Tisková data" else "Artwork", Some(artworks.size)),
                TabBar.TabItem(DetailTab.CustomerPayment, if isCs then "Zákazník a platba" else "Customer & Pay", None),
                TabBar.TabItem(
                  DetailTab.NotesHistory,
                  if isCs then "Poznámky a historie" else "Notes & History",
                  Some(ord.internalNotes.size + ord.statusHistory.size)
                )
              ),
              active = active,
              onSelect = tab.set,
              compact = true
            )
        },
        child <-- tab.signal.map {
          case DetailTab.Items           => items
          case DetailTab.Artwork         => artworkSection
          case DetailTab.CustomerPayment => customer
          case DetailTab.NotesHistory    => history
        }
      )

    /** Full screen: two columns with every card visible. */
    private def columns: HtmlElement =
      def card(content: HtmlElement): HtmlElement = div(cls := "mp-card", content)
      div(
        cls := "mp-admin-split",
        div(cls := "mp-admin-split-right", card(linesSection), card(artworkSection)),
        div(
          cls := "mp-admin-split-left",
          card(paymentSection),
          card(customerSection),
          card(totalsSection),
          card(notesSection),
          card(timelineSection)
        )
      )

    private def statusBanner(status: OrderStatus, lang: Language): Option[Node] = status match
      case OrderStatus.OnHold(reason) =>
        Some(alertBanner(BadgeTone.Amber, span(orderStatusLabel(status, lang)), List(reason.value)))
      case OrderStatus.Cancelled(reason) =>
        Some(alertBanner(BadgeTone.Rose, span(orderStatusLabel(status, lang)), List(reason.value)))
      case _ => None

    private def summaryStrip(ord: OrderView, lang: Language): HtmlElement =
      div(
        flexDirection.column,
        gap             := "6px",
        padding         := "12px 14px",
        borderRadius    := "12px",
        backgroundColor := surfaceAlt,
        border          := s"1px solid ${Palette.edge}",
        div(
          rowBetween,
          flexWrap := "wrap",
          div(
            rowSm,
            flexWrap := "wrap",
            span(
              fontWeight := "700",
              fontSize   := "13px",
              color      := inkSecondary,
              child.text <-- i18n.t("adm-od-priority-deadline")
            ),
            span(
              fontWeight := "800",
              fontSize   := "13px",
              color      := brand,
              s"⏱ ${formatInstant(ord.calculatedDeadline)}"
            )
          ),
          span(
            fontSize   := "18px",
            fontWeight := "800",
            color      := ink,
            formatMoney(ord.totals.grandTotalGross, ord.totals.currency, lang)
          )
        ),
        if ord.hasMixedSpeeds then
          span(
            fontSize   := "12px",
            fontWeight := "600",
            color      := amberInk,
            child.text <-- i18n.t("adm-od-mixed-speeds")
          )
        else emptyNode
      )

    private def payment(ord: OrderView, canManage: Boolean, lang: Language): HtmlElement =
      val isCs = lang == Language.Cs
      div(
        stackSm,
        div(
          rowBetween,
          flexWrap := "wrap",
          h2(sectionTitle, margin := "0", child.text <-- i18n.t("adm-od-payment-card")),
          paymentStatusBadge(ord.payment.status, lang)
        ),
        span(smallText, child.text <-- i18n.t("adm-od-payment-b2b-hint")),
        infoRow(
          if isCs then "Platební metoda" else "Payment Method",
          paymentMethodLabel(ord.payment.method, lang)
        ),
        ord.payment.externalReference
          .map(r => infoRow(if isCs then "Reference" else "Reference", r))
          .getOrElse(emptyNode),
        ord.payment.confirmedAt
          .map(t => infoRow(if isCs then "Potvrzeno dne" else "Confirmed At", formatInstant(t)))
          .getOrElse(emptyNode),
        Option.when(canManage)(
          div(
            rowWrap,
            if ord.isPaid then Button(i18n.t("adm-od-mark-unpaid"), actions.confirmUnpaid(ord, lang)).small.ui
            else Button(i18n.t("adm-od-confirm-payment"), actions.confirmPaid(ord, lang)).primary.small.ui
          )
        )
      )

    private def customer(ord: OrderView, lang: Language): HtmlElement =
      val isCs = lang == Language.Cs
      div(
        stackSm,
        h2(sectionTitle, margin := "0", child.text <-- i18n.t("adm-od-customer-card")),
        infoRow(
          if isCs then "Zákazník" else "Customer",
          s"${ord.customer.fullName.value} (${ord.customer.segment})"
        ),
        ord.customer.companyName
          .map(cn =>
            infoRow(
              if isCs then "Firma" else "Company",
              s"${cn.value}${ord.customer.companyRegNo.map(r => s" · IČO ${r.value}").getOrElse("")}${ord.customer.vatId.map(v => s" · DIČ ${v.value}").getOrElse("")}"
            )
          )
          .getOrElse(emptyNode),
        infoRow(if isCs then "E-mail" else "Email", ord.customer.email.value),
        infoRow(
          if isCs then "Fakturační adresa" else "Billing Address",
          s"${ord.billingAddress.street.value}, ${ord.billingAddress.postalCode.value} ${ord.billingAddress.city.value}, ${ord.billingAddress.countryCode.value}"
        ),
        infoRow(
          if isCs then "Doručení" else "Delivery",
          ord.delivery match
            case DeliverySelection.ShopPickup(locId) =>
              s"${if isCs then "Osobní odběr" else "Shop Pickup"} (${locId.value})"
            case DeliverySelection.Courier(svcId, addr, _, _) =>
              s"${if isCs then "Kurýr" else "Courier"} (${svcId.value}) → ${addr.street.value}, ${addr.city.value}"
        ),
        ord.customerNote
          .map(cn => alertBanner(BadgeTone.Brand, span(child.text <-- i18n.t("adm-od-customer-note")), List(cn)))
          .getOrElse(emptyNode)
      )

    private def totals(ord: OrderView, lang: Language): HtmlElement =
      div(
        stackSm,
        h2(sectionTitle, margin := "0", child.text <-- i18n.t("adm-od-totals-card")),
        totalRow(
          span(child.text <-- i18n.t("adm-od-subtotal")),
          formatMoney(ord.totals.linesNetTotal, ord.totals.currency, lang)
        ),
        if ord.totals.promoDiscountNet.isPositive then
          totalRow(
            span(s"${ord.appliedPromo.map(_.code.value).getOrElse("Promo")}"),
            s"−${formatMoney(ord.totals.promoDiscountNet, ord.totals.currency, lang)}",
            emeraldInk
          )
        else emptyNode,
        totalRow(
          span(child.text <-- i18n.t("adm-od-shipping")),
          formatMoney(ord.totals.shippingNet, ord.totals.currency, lang)
        ),
        totalRow(
          span(child.text <-- i18n.t("adm-od-vat")),
          formatMoney(ord.totals.taxTotal, ord.totals.currency, lang)
        ),
        hr(dividerStyle),
        div(
          rowBetween,
          span(
            fontWeight := "800",
            fontSize   := "15px",
            color      := ink,
            child.text <-- i18n.t("adm-od-grand-total")
          ),
          span(
            fontWeight := "800",
            fontSize   := "18px",
            color      := brand,
            formatMoney(ord.totals.grandTotalGross, ord.totals.currency, lang)
          )
        )
      )

    private def timeline(ord: OrderView, lang: Language): HtmlElement =
      val isCs = lang == Language.Cs
      div(
        stackSm,
        h2(sectionTitle, margin := "0", child.text <-- i18n.t("adm-od-timeline-card")),
        div(
          cls := "mp-timeline",
          ord.statusHistory.map { ev =>
            val actorText = ev.actor match
              case OrderActor.System                => if isCs then "Systém" else "System"
              case OrderActor.Customer(_, name)     => s"${if isCs then "Zákazník" else "Customer"}: ${name.value}"
              case OrderActor.Employee(id, nameOpt) =>
                s"${if isCs then "Zaměstnanec" else "Staff"}: ${nameOpt.map(_.value).getOrElse(id.value)}"
            div(
              stackXs,
              div(
                rowSm,
                flexWrap := "wrap",
                ev.from
                  .map(f => span(smallText, s"${orderStatusLabel(f, lang)} → "))
                  .getOrElse(emptyNode),
                badge(orderStatusLabel(ev.to, lang), orderStatusTone(ev.to))
              ),
              div(smallText, s"$actorText · ${formatInstant(ev.occurredAt)}"),
              ev.note
                .map(n => div(fontSize := "12px", color := inkSecondary, s"“$n”"))
                .getOrElse(emptyNode)
            )
          }
        )
      )

    private def notes: HtmlElement =
      val note = Field("order-note", "", DomainRules.nonEmpty)
      val form = Form(note)
      val add  = form.submit(note.result)(text =>
        order.current.flatMap(ord => state.addOrderNote(ord.id, text)).foldZIO(form.refuse, _ => form.reset)
      )
      div(
        stackSm,
        div(
          rowBetween,
          h2(sectionTitle, margin := "0", child.text <-- i18n.t("adm-od-notes-card")),
          child <-- order.map(_.internalNotes.size).distinct.map(count => badge(count.toString, BadgeTone.Neutral))
        ),
        p(
          smallText,
          margin := "0",
          hidden <-- order.map(_.internalNotes.nonEmpty),
          child.text <-- i18n.t("adm-od-notes-empty")
        ),
        child <-- order.map(_.internalNotes).distinct.map(noteList),
        FormLayout.form(add)(
          div(
            rowSm,
            alignItems := "flex-start",
            div(
              flexGrow := 1.0,
              TextField(note)
                .ariaLabel(i18n.t("adm-od-notes-card"))
                .placeholder(i18n.t("adm-od-notes-placeholder"))
                .ui
            ),
            Button.submit(i18n.t("adm-od-notes-add")).mods(flexShrink := 0.0).loading(form.busy).ui
          ),
          FormLayout.issue(form.issue)
        )
      )

    private def noteList(notes: List[OrderInternalNote]): HtmlElement =
      div(
        stackSm,
        notes.map { n =>
          div(
            flexDirection.column,
            gap             := "3px",
            padding         := "10px 12px",
            borderRadius    := "10px",
            backgroundColor := surfaceAlt,
            border          := s"1px solid ${Palette.edge}",
            div(
              rowBetween,
              span(
                fontWeight := "700",
                fontSize   := "12px",
                color      := ink,
                n.authorName.map(_.value).getOrElse(n.authorId.value)
              ),
              span(smallText, formatInstant(n.createdAt))
            ),
            span(fontSize := "13px", color := inkSecondary, n.text.value)
          )
        }
      )

  private def infoRow(labelText: String, valueText: String): Node =
    div(
      flexDirection.column,
      gap := "2px",
      span(smallText, fontWeight := "700", labelText),
      span(fontSize              := "13px", color := ink, valueText)
    )
