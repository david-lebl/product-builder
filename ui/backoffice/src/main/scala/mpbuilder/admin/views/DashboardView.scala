package mpbuilder.admin.views

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import zio.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.admin.state.{AdminRoute, BackofficeState}
import mpbuilder.customers.CustomerStatus
import mpbuilder.ordering.{OrderStatus, OrderStatusKind}
import mpbuilder.shared.Language
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.components.{Avatar, Badge, Button, Card, CountBadge, EmptyState, Kpi, Tone}
import mpbuilder.ui.kit.components.Icons.Icon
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

      def kpi(key: String, value: Int | String, icon: Icon, tone: Tone)(open: => UIO[Unit]): UI =
        Kpi(state.i18n.t(key), value.toString)(_.icon := icon, _.tone := tone, _.action(open))

      dashOpt match
        case None =>
          LoadingViews.dashboard(state.i18n.t("adm-loading-dashboard"))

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
                onClick.run(state.openOrders())
              )
            ), // KPI Stat Grids — order pipeline, then business health; a click shows what the number counts
            Kpi.row(
              // The statuses of `BackofficeDashboardSummary.ordersAwaitingIntake`
              kpi("adm-kpi-awaiting-intake", d.ordersAwaitingIntake, Icon.Inbox, Tone.Warning)(
                state.openOrders(OrderStatusKind.Placed, OrderStatusKind.AwaitingPayment, OrderStatusKind.Confirmed)
              ),
              kpi("adm-kpi-awaiting-payment", d.ordersAwaitingPayment, Icon.CreditCard, Tone.Warning)(
                state.openOrders(OrderStatusKind.AwaitingPayment)
              ),
              kpi("adm-kpi-accepted", d.ordersAccepted, Icon.CheckCircle, Tone.Success)(
                state.openOrders(OrderStatusKind.Accepted)
              ),
              kpi("adm-kpi-in-production", d.ordersInProduction, Icon.Printer, Tone.Info)(
                state.openOrders(OrderStatusKind.InProduction)
              ),
              kpi("adm-kpi-ready-dispatch", d.ordersReadyForDispatch, Icon.Truck, Tone.Info)(
                state.openOrders(OrderStatusKind.ReadyForDispatch)
              ),
              kpi(
                "adm-kpi-on-hold",
                d.ordersOnHold,
                Icon.Pause,
                if d.ordersOnHold > 0 then Tone.Danger else Tone.Neutral
              )(state.openOrders(OrderStatusKind.OnHold)),
              kpi(
                "adm-kpi-pending-b2b",
                d.pendingB2BCustomers,
                Icon.Building,
                if d.pendingB2BCustomers > 0 then Tone.Warning else Tone.Success
              )(state.openCustomers(CustomerStatus.PendingApproval)),
              kpi("adm-kpi-active-promos", d.activePromoCodes, Icon.Percent, Tone.Info)(
                state.navigate(AdminRoute.Pricing)
              ),
              kpi(
                "adm-kpi-catalog",
                s"${d.catalogCategoryCount} / ${d.catalogMaterialCount}",
                Icon.Layers,
                Tone.Neutral
              )(state.navigate(AdminRoute.Catalog))
            ), // Two-column operational lists
            div(
              cls := "mp-admin-split", // Left: Recent & Awaiting Intake Orders
              div(
                cls := "mp-admin-split-right",
                Card(
                  _.title(state.i18n.t("adm-dash-urgent-orders")),
                  _.actions(CountBadge(d.totalOrders)(_.tone := Tone.Info, _.showZero))
                )(
                  if d.recentOrders.isEmpty then EmptyState(Icon.Inbox, state.i18n.t("adm-dash-no-orders"))(_.compact)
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
                            Avatar(custName)(),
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
                Card(
                  _.title(state.i18n.t("adm-dash-pending-customers")),
                  _.actions(
                    CountBadge(d.pendingB2BCustomers)(
                      _.tone := (if d.pendingB2BCustomers > 0 then Tone.Warning else Tone.Success),
                      _.showZero
                    )
                  )
                )(
                  if d.pendingCustomers.isEmpty then
                    EmptyState(Icon.CheckCircle, state.i18n.t("adm-dash-no-pending-customers"))(_.compact)
                  else
                    div(
                      cls := "mp-stack-sm",
                      d.pendingCustomers.map { cust =>
                        val company = cust.company.fold("")(c => s" · IČO ${c.registrationNumber.value}")
                        Card(
                          _.section,
                          _.title(
                            cust.company
                              .map(_.legalName.value)
                              .getOrElse(s"${cust.contact.firstName.value} ${cust.contact.lastName.value}")
                          ),
                          _.subtitle(s"${cust.contact.email.value}$company"),
                          _.actions(Badge(cust.segment.toString)(_.tone := Tone.Warning))
                        )(
                          div(
                            cls := "mp-row-sm",
                            if canManage then
                              Button(state.i18n.t("adm-cust-approve"))(
                                _.primary,
                                _.small,
                                _.icon := Icon.Check,
                                onClick.run(state.approveCustomer(cust.id).unit)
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
end DashboardView
