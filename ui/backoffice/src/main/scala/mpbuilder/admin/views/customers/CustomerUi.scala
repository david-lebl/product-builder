package mpbuilder.admin.views.customers

import com.raquo.laminar.api.L.{Button as _, *}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.customers.*
import mpbuilder.ordering.{OrderStatus, OrderView, PaymentStatus}
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.{Button, Icons}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Shared formatting and card helpers for the Customer Manager screens. */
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

  // ── Cards ──────────────────────────────────────────────────────────────────

  /** Titled section card with an icon and a right-aligned slot for dedicated action buttons. */
  def sectionCard(
      icon: Icon,
      title: Text,
      actions: Mod[HtmlElement] = emptyMod,
      editing: Signal[Boolean] = Val(false)
  )(body: Mod[HtmlElement]*): HtmlElement =
    div(
      cls := "mp-cust-card",
      cls("mp-cust-card-editing") <-- editing,
      div(
        cls := "mp-cust-card-head",
        div(
          rowSm,
          minWidth := "0",
          span(cls := "mp-cust-card-icon", Icons(icon, 15)),
          h3(
            margin     := "0",
            fontSize   := "14px",
            fontWeight := "800",
            color      := ink,
            child.text <-- Live.signal(title)
          )
        ),
        div(rowXs, flexShrink := 0.0, flexWrap := "wrap", actions)
      ),
      body
    )

  /** Compact text button for in-card actions (Edit, Add, Remove...). */
  def cardAction(icon: Icon, text: Text, onClick: => UIO[Unit]): Button =
    Button(text, onClick).ghost.small.icon(icon).mods(cls := "mp-cust-card-btn")

  def emptyHint(text: Text): HtmlElement = span(cls := "mp-cust-empty", child.text <-- Live.signal(text))

end CustomerUi
