package mpbuilder.admin.views.customers

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.customers.*
import mpbuilder.ordering.{OrderStatus, OrderView, PaymentStatus}
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.Icons
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Shared formatting, form-field and card helpers for the Customer Manager screens. */
private[views] object CustomerUi:

  def personName(cp: ContactPerson): String = s"${cp.firstName.value} ${cp.lastName.value}"

  def displayName(c: CustomerView): String = c.company.map(_.legalName.value).getOrElse(personName(c.contact))

  def formatAddress(a: Address): String =
    s"${a.street.value}, ${a.postalCode.value} ${a.city.value}, ${a.countryCode.value}"

  def statusTone(s: CustomerStatus): BadgeTone = s match
    case CustomerStatus.Active          => BadgeTone.Emerald
    case CustomerStatus.PendingApproval => BadgeTone.Amber
    case CustomerStatus.Suspended       => BadgeTone.Rose
    case CustomerStatus.Deactivated     => BadgeTone.Neutral

  def statusLabel(s: CustomerStatus, lang: Language): String = (s, lang) match
    case (CustomerStatus.Active, Language.Cs)          => "Aktivní"
    case (CustomerStatus.Active, _)                    => "Active"
    case (CustomerStatus.PendingApproval, Language.Cs) => "Čeká na schválení"
    case (CustomerStatus.PendingApproval, _)           => "Pending approval"
    case (CustomerStatus.Suspended, Language.Cs)       => "Pozastaven"
    case (CustomerStatus.Suspended, _)                 => "Suspended"
    case (CustomerStatus.Deactivated, Language.Cs)     => "Deaktivován"
    case (CustomerStatus.Deactivated, _)               => "Deactivated"

  def segmentLabel(s: CustomerSegment, lang: Language): String = (s, lang) match
    case (CustomerSegment.Business, Language.Cs)   => "Firma"
    case (CustomerSegment.Business, _)             => "Business"
    case (CustomerSegment.Agency, Language.Cs)     => "Agentura"
    case (CustomerSegment.Agency, _)               => "Agency"
    case (CustomerSegment.Individual, Language.Cs) => "Jednotlivec"
    case (CustomerSegment.Individual, _)           => "Individual"

  def termsSummary(t: PaymentTerms, lang: Language): String = t match
    case PaymentTerms.PrepaidOnly        => if lang == Language.Cs then "Platba předem" else "Prepaid only"
    case PaymentTerms.NetInvoice(d, lim) =>
      val due = if lang == Language.Cs then s"Faktura $d dní" else s"Net $d days"
      s"$due · ${formatMoney(lim.amount, lim.currency, lang)}"

  /** Latest audit summary for an action (e.g. the reason recorded with the last suspension). */
  def latestAudit(c: CustomerView, action: String): Option[CustomerAuditEntry] =
    c.auditLog.filter(_.action == action).maxByOption(_.occurredAt)

  // ── Order statistics ───────────────────────────────────────────────────────

  final case class OrderStats(
      count: Int,
      openCount: Int,
      lifetime: List[(Currency, Money)],
      unpaid: List[(Currency, Money)],
      lastOrder: Option[OrderView]
  )

  private def isCancelled(o: OrderView): Boolean = o.status match
    case OrderStatus.Cancelled(_) => true
    case _                        => false

  private def sumByCurrency(orders: List[OrderView]): List[(Currency, Money)] =
    orders
      .groupMapReduce(_.totals.currency)(_.totals.grandTotalGross)(_ + _)
      .toList
      .sortBy(_._1.ordinal)

  def orderStats(orders: List[OrderView]): OrderStats =
    val live = orders.filterNot(isCancelled)
    OrderStats(
      count = orders.size,
      openCount = live.count(o => !o.status.isTerminal),
      lifetime = sumByCurrency(live),
      unpaid = sumByCurrency(
        live.filter(o => o.payment.status != PaymentStatus.Confirmed && o.payment.status != PaymentStatus.Refunded)
      ),
      lastOrder = orders.maxByOption(_.placedAt)
    )

  def formatAmounts(amounts: List[(Currency, Money)], lang: Language): String =
    if amounts.isEmpty then "—"
    else amounts.map { case (cur, m) => formatMoney(m, cur, lang) }.mkString(" · ")

  def formatDate(i: java.time.Instant): String = formatInstant(i).take(10)

  // ── Form fields ────────────────────────────────────────────────────────────

  enum FieldKind:
    case Text, Email, Phone, Number

  /** Labelled input with required marker, inline error message and optional hint. */
  def field(
      lbl: Node,
      value: String,
      onChange: String => UIO[Unit],
      error: Option[String] = None,
      required: Boolean = false,
      placeholder: String = "",
      kind: FieldKind = FieldKind.Text,
      hint: Option[String] = None
  ): Node =
    val classes       = if error.isDefined then "mp-input mp-input-invalid" else "mp-input"
    val invalid       = error.isDefined.toString
    val control: Node = kind match
      case FieldKind.Email =>
        input(
          typ           := "email",
          cls           := classes,
          L.value       := value,
          L.placeholder := placeholder,
          aria.invalid  := invalid,
          onInput.mapToValue.runWith(onChange)
        )
      case FieldKind.Phone =>
        input(
          typ           := "tel",
          cls           := classes,
          L.value       := value,
          L.placeholder := placeholder,
          aria.invalid  := invalid,
          onInput.mapToValue.runWith(onChange)
        )
      case FieldKind.Number =>
        input(
          typ           := "number",
          cls           := classes,
          L.value       := value,
          L.placeholder := placeholder,
          aria.invalid  := invalid,
          onInput.mapToValue.runWith(onChange)
        )
      case FieldKind.Text =>
        input(
          cls           := classes,
          L.value       := value,
          L.placeholder := placeholder,
          aria.invalid  := invalid,
          onInput.mapToValue.runWith(onChange)
        )
    div(
      cls := "mp-field",
      label(
        smallText,
        fontWeight := "600",
        color      := inkSecondary,
        lbl,
        if required then span(cls := "mp-field-required", " *") else emptyNode
      ),
      control,
      error match
        case Some(msg) => span(cls := "mp-field-error", msg)
        case None      => hint.map(h => span(smallText, h)).getOrElse(emptyNode)
    )

  /** Rose summary box listing validation problems after a failed save attempt. */
  def errorSummary(errors: Iterable[String], lang: Language): Node =
    if errors.isEmpty then emptyNode
    else
      div(
        cls  := "mp-cust-error-box",
        role := "alert",
        div(
          rowXs,
          Icons(Icon.AlertTriangle, 15),
          span(
            fontWeight := "700",
            if lang == Language.Cs then "Opravte prosím zvýrazněná pole:"
            else "Please fix the highlighted fields:"
          )
        ),
        ul(margin := "0", padding := "0 0 0 18px", errors.toList.distinct.map(e => li(e)))
      )

  // ── Cards ──────────────────────────────────────────────────────────────────

  /** Titled section card with an icon and a right-aligned slot for dedicated action buttons. */
  def sectionCard(icon: Icon, title: Node, actions: Node = emptyNode, editing: Boolean = false)(
      body: Mod[HtmlElement]*
  ): Node =
    div(
      cls := (if editing then "mp-cust-card mp-cust-card-editing" else "mp-cust-card"),
      div(
        cls := "mp-cust-card-head",
        div(
          rowSm,
          minWidth := "0",
          span(cls  := "mp-cust-card-icon", Icons(icon, 15)),
          h3(margin := "0", fontSize := "14px", fontWeight := "800", color := ink, title)
        ),
        div(rowXs, flexShrink := 0.0, flexWrap := "wrap", actions)
      ),
      body
    )

  /** Small ghost button with a leading icon, used for in-card actions (Edit, Add, Remove...). */
  def iconAction(icon: Icon, text: Node, onClick: => UIO[Unit], tone: String = "mp-btn-ghost"): Node =
    button(cls := s"mp-btn $tone mp-btn-sm mp-cust-card-btn", L.onClick.run(onClick), Icons(icon, 14), text)

  def formActions(saveLabel: Node, cancelLabel: Node, onSave: => UIO[Unit], onCancel: => UIO[Unit]): Node =
    div(
      cls := "mp-cust-form-actions",
      button(cls := "mp-btn mp-btn-primary mp-btn-sm", L.onClick.run(onSave), Icons(Icon.Check, 14), saveLabel),
      button(cls := "mp-btn mp-btn-ghost mp-btn-sm", L.onClick.run(onCancel), cancelLabel)
    )

  def emptyHint(text: String): Node = span(cls := "mp-cust-empty", text)

end CustomerUi
