package mpbuilder.admin.views

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.admin.state.{AdminRoute, BackofficeState}
import mpbuilder.ordering.OrderStatus
import mpbuilder.shared.Language
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.components.{Badge, Button, Controls, Icons, Tone}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Live Operations Dashboard with intake KPI cards, urgent order intake queue, and pending B2B customer approvals. */
object DashboardView:

  def render(state: BackofficeState): UI =
    val combined =
      state.dashboard
        .combineLatest(state.auth)
        .combineLatest(state.i18n.language)

    combined.render { case ((dashOpt, authOpt), lang) =>
      val canIntake = state.canIntake(authOpt)
      val canManage = state.canManage(authOpt)

      dashOpt match
        case None =>
          div(
            cls := "mp-card",
            span(cls := "mp-muted", if lang == Language.Cs then "Načítání přehledu..." else "Loading dashboard...")
          )

        case Some(d) =>
          div(
            cls   := "mp-stack-lg",
            width := "100%", // Title header
            div(
              cls      := "mp-row-between",
              flexWrap := "wrap",
              div(
                cls := "mp-stack-xs",
                h1(cls := "mp-page-title", state.i18n.t("adm-dash-title")),
                p(cls  := "mp-muted", margin := "0px", state.i18n.t("adm-dash-subtitle"))
              ),
              Button(state.i18n.t("adm-dash-view-all-orders"))(
                _.primary,
                _.small,
                _.icon := Icon.Inbox,
                onClick.run(state.navigate(AdminRoute.Orders))
              )
            ), // KPI Stat Grids — order pipeline, then business health
            div(
              cls := "mp-kpi-grid",
              kpiCard(
                state.i18n.t("adm-kpi-awaiting-intake"),
                d.ordersAwaitingIntake.toString,
                Icon.Inbox,
                Tone.Warning,
                () => state.navigate(AdminRoute.Orders)
              ),
              kpiCard(
                state.i18n.t("adm-kpi-awaiting-payment"),
                d.ordersAwaitingPayment.toString,
                Icon.CreditCard,
                Tone.Warning,
                () => state.navigate(AdminRoute.Orders)
              ),
              kpiCard(
                state.i18n.t("adm-kpi-accepted"),
                d.ordersAccepted.toString,
                Icon.CheckCircle,
                Tone.Success,
                () => state.navigate(AdminRoute.Orders)
              ),
              kpiCard(
                state.i18n.t("adm-kpi-in-production"),
                d.ordersInProduction.toString,
                Icon.Printer,
                Tone.Info,
                () => state.navigate(AdminRoute.Orders)
              ),
              kpiCard(
                state.i18n.t("adm-kpi-ready-dispatch"),
                d.ordersReadyForDispatch.toString,
                Icon.Truck,
                Tone.Info,
                () => state.navigate(AdminRoute.Orders)
              ),
              kpiCard(
                state.i18n.t("adm-kpi-on-hold"),
                d.ordersOnHold.toString,
                Icon.Pause,
                if d.ordersOnHold > 0 then Tone.Danger else Tone.Neutral,
                () => state.navigate(AdminRoute.Orders)
              )
            ),
            div(
              cls := "mp-kpi-grid",
              kpiCard(
                state.i18n.t("adm-kpi-pending-b2b"),
                d.pendingB2BCustomers.toString,
                Icon.Building,
                if d.pendingB2BCustomers > 0 then Tone.Warning else Tone.Success,
                () => state.navigate(AdminRoute.Customers)
              ),
              kpiCard(
                state.i18n.t("adm-kpi-active-promos"),
                d.activePromoCodes.toString,
                Icon.Percent,
                Tone.Info,
                () => state.navigate(AdminRoute.Pricing)
              ),
              kpiCard(
                state.i18n.t("adm-kpi-catalog"),
                s"${d.catalogCategoryCount} / ${d.catalogMaterialCount}",
                Icon.Layers,
                Tone.Neutral,
                () => state.navigate(AdminRoute.Catalog)
              )
            ), // Two-column operational lists
            div(
              cls := "mp-admin-split", // Left: Recent & Awaiting Intake Orders
              div(
                cls := "mp-admin-split-right",
                div(
                  cls := "mp-card",
                  div(
                    cls := "mp-row-between",
                    h2(cls := "mp-section-title", margin := "0px", state.i18n.t("adm-dash-urgent-orders")),
                    Badge(d.totalOrders.toString)(_.tone := Tone.Info)
                  ),
                  if d.recentOrders.isEmpty then
                    p(cls := "mp-muted", margin := "0px", state.i18n.t("adm-dash-no-orders"))
                  else
                    div(
                      cls := "mp-stack-sm",
                      d.recentOrders.map { ord =>
                        val needsAccept = ord.status match
                          case OrderStatus.Placed | OrderStatus.Confirmed => true
                          case _                                          => false
                        val custName = ord.customer.companyName.map(_.value).getOrElse(ord.customer.fullName.value)
                        val linesLbl =
                          if lang == Language.Cs then s"${ord.lines.size} pol."
                          else if ord.lines.size == 1 then "1 line"
                          else s"${ord.lines.size} lines"
                        div(
                          cls := "mp-list-row",
                          div(
                            flexDirection.row,
                            alignItems := "center",
                            gap        := "12px",
                            minWidth   := "0px",
                            flexGrow   := "1",
                            flexBasis  := "280px",
                            Controls.avatar(custName),
                            div(
                              cls      := "mp-stack-xs",
                              minWidth := "0px",
                              div(
                                cls      := "mp-row-sm",
                                flexWrap := "wrap",
                                span(fontWeight := ("800"), fontSize := "14px", color := ink, ord.orderNumber.value),
                                Badge(orderStatusLabel(ord.status, lang))(_.tone := orderStatusTone(ord.status)),
                                paymentStatusBadge(ord.payment.status, lang)
                              ),
                              div(cls := "mp-small", s"$custName · $linesLbl · ${formatInstant(ord.placedAt)}")
                            )
                          ),
                          div(
                            cls            := "mp-row-sm",
                            flexWrap       := "wrap",
                            justifyContent := "flex-end",
                            margin         := "0px 0px 0px auto",
                            span(
                              fontWeight := ("700"),
                              fontSize   := "14px",
                              color      := ink,
                              whiteSpace := "nowrap",
                              formatMoney(ord.totals.grandTotalGross, ord.totals.currency, lang)
                            ),
                            if canIntake && needsAccept then
                              Button(state.i18n.t("adm-od-accept"))(
                                _.primary,
                                _.small,
                                _.icon := Icon.Check,
                                onClick.run(state.acceptOrder(ord.id))
                              )
                            else UI.empty,
                            Button(state.i18n.t("adm-orders-open"))(
                              _.small,
                              _.iconEnd := Icon.ChevronRight,
                              onClick.run(state.navigate(AdminRoute.OrderDetail(ord.id)))
                            )
                          )
                        )
                      }
                    )
                )
              ), // Right: Pending B2B Approvals
              div(
                cls := "mp-admin-split-left",
                div(
                  cls := "mp-card",
                  div(
                    cls := "mp-row-between",
                    h2(cls := "mp-section-title", margin := "0px", state.i18n.t("adm-dash-pending-customers")),
                    Badge(d.pendingB2BCustomers.toString)(_.tone := (if d.pendingB2BCustomers > 0 then Tone.Warning
                                                                     else Tone.Success))
                  ),
                  if d.pendingCustomers.isEmpty then
                    p(cls := "mp-muted", margin := "0px", state.i18n.t("adm-dash-no-pending-customers"))
                  else
                    div(
                      cls := "mp-stack-sm",
                      d.pendingCustomers.map { cust =>
                        div(
                          flexDirection.column,
                          gap             := "8px",
                          padding         := "12px 14px",
                          borderRadius    := "12px",
                          backgroundColor := amberSoft,
                          border          := s"1px solid ${amberBorder}",
                          div(
                            cls := "mp-row-between",
                            span(
                              fontWeight := ("700"),
                              fontSize   := "14px",
                              color      := ink,
                              cust.company
                                .map(_.legalName.value)
                                .getOrElse(s"${cust.contact.firstName.value} ${cust.contact.lastName.value}")
                            ),
                            Badge(cust.segment.toString)(_.tone := Tone.Warning)
                          ),
                          div(
                            cls := "mp-small",
                            s"${cust.contact.email.value}${cust.company.map(c => s" · IČO ${c.registrationNumber.value}").getOrElse("")}"
                          ),
                          div(
                            cls := "mp-row-sm",
                            if canManage then
                              Button(state.i18n.t("adm-cust-approve"))(
                                _.primary,
                                _.small,
                                _.icon := Icon.Check,
                                onClick.run(state.approveCustomer(cust.id))
                              )
                            else UI.empty,
                            Button(state.i18n.t("adm-orders-open"))(
                              _.small,
                              _.iconEnd := Icon.ChevronRight,
                              onClick.run(state.openCustomer(cust.id))
                            )
                          )
                        )
                      }
                    )
                )
              )
            )
          )
    }

  private def kpiCard(
      labelNode: UI,
      value: String,
      icon: Icon,
      tone: Tone,
      onClickAction: () => IO[Unit]
  ): UI =
    val (accent, soft) = tone match
      case Tone.Info    => (brand, brandSoft)
      case Tone.Success => (emerald, emeraldSoft)
      case Tone.Warning => (amber, amberSoft)
      case Tone.Danger  => (rose, roseSoft)
      case Tone.Neutral => (inkSecondary, surfaceAlt)
    button(
      cls := "mp-kpi-card",
      onClick.run(onClickAction()),
      div(
        flexDirection.row,
        alignItems     := "flex-start",
        justifyContent := "space-between",
        gap            := "10px",
        span(cls := "mp-small", fontWeight         := ("600"), color := inkSecondary, lineHeight := "1.35", labelNode),
        div(cls  := "mp-kpi-icon", backgroundColor := soft, color    := accent, Icons(icon, 17))
      ),
      span(cls := "mp-kpi-value", color := (if tone == Tone.Danger then rose else ink), value)
    )
