package mpbuilder.admin.views

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.dsl.{combineLatest, mapDistinct}
import mpbuilder.ui.kit.reactive.*

import mpbuilder.admin.state.{AdminRoute, BackofficeState}
import mpbuilder.ordering.OrderStatus
import mpbuilder.shared.Language
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.components.{Controls, Icons}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Live Operations Dashboard with intake KPI cards, urgent order intake queue, and pending B2B customer approvals. */
object DashboardView:

  def render(state: BackofficeState): Node =
    val combined =
      state.dashboard
        .combineLatest(state.auth)
        .combineLatest(state.i18n.language)

    div(
      display.contents,
      child <-- combined.map({ case ((dashOpt, authOpt), lang) =>
        val canIntake = state.canIntake(authOpt)
        val canManage = state.canManage(authOpt)

        dashOpt match
          case None =>
            div(
              cls := "mp-card",
              span(mutedText, if lang == Language.Cs then "Načítání přehledu..." else "Loading dashboard...")
            )

          case Some(d) =>
            div(
              stackLg,
              width := "100%", // Title header
              div(
                rowBetween,
                flexWrap := "wrap",
                div(
                  stackXs,
                  h1(cls              := "mp-page-title", child.text <-- state.i18n.t("adm-dash-title")),
                  p(mutedText, margin := "0", child.text <-- state.i18n.t("adm-dash-subtitle"))
                ),
                button(
                  cls := "mp-btn mp-btn-primary mp-btn-sm",
                  onClick.run(state.navigate(AdminRoute.Orders)),
                  Icons(Icon.Inbox, 15),
                  span(child.text <-- state.i18n.t("adm-dash-view-all-orders"))
                )
              ),

              // KPI Stat Grids — order pipeline, then business health
              div(
                cls := "mp-kpi-grid",
                kpiCard(
                  span(child.text <-- state.i18n.t("adm-kpi-awaiting-intake")),
                  d.ordersAwaitingIntake.toString,
                  Icon.Inbox,
                  BadgeTone.Amber,
                  () => state.navigate(AdminRoute.Orders)
                ),
                kpiCard(
                  span(child.text <-- state.i18n.t("adm-kpi-awaiting-payment")),
                  d.ordersAwaitingPayment.toString,
                  Icon.CreditCard,
                  BadgeTone.Amber,
                  () => state.navigate(AdminRoute.Orders)
                ),
                kpiCard(
                  span(child.text <-- state.i18n.t("adm-kpi-accepted")),
                  d.ordersAccepted.toString,
                  Icon.CheckCircle,
                  BadgeTone.Emerald,
                  () => state.navigate(AdminRoute.Orders)
                ),
                kpiCard(
                  span(child.text <-- state.i18n.t("adm-kpi-in-production")),
                  d.ordersInProduction.toString,
                  Icon.Printer,
                  BadgeTone.Brand,
                  () => state.navigate(AdminRoute.Orders)
                ),
                kpiCard(
                  span(child.text <-- state.i18n.t("adm-kpi-ready-dispatch")),
                  d.ordersReadyForDispatch.toString,
                  Icon.Truck,
                  BadgeTone.Brand,
                  () => state.navigate(AdminRoute.Orders)
                ),
                kpiCard(
                  span(child.text <-- state.i18n.t("adm-kpi-on-hold")),
                  d.ordersOnHold.toString,
                  Icon.Pause,
                  if d.ordersOnHold > 0 then BadgeTone.Rose else BadgeTone.Neutral,
                  () => state.navigate(AdminRoute.Orders)
                )
              ),
              div(
                cls := "mp-kpi-grid",
                kpiCard(
                  span(child.text <-- state.i18n.t("adm-kpi-pending-b2b")),
                  d.pendingB2BCustomers.toString,
                  Icon.Building,
                  if d.pendingB2BCustomers > 0 then BadgeTone.Amber else BadgeTone.Emerald,
                  () => state.navigate(AdminRoute.Customers)
                ),
                kpiCard(
                  span(child.text <-- state.i18n.t("adm-kpi-active-promos")),
                  d.activePromoCodes.toString,
                  Icon.Percent,
                  BadgeTone.Brand,
                  () => state.navigate(AdminRoute.Pricing)
                ),
                kpiCard(
                  span(child.text <-- state.i18n.t("adm-kpi-catalog")),
                  s"${d.catalogCategoryCount} / ${d.catalogMaterialCount}",
                  Icon.Layers,
                  BadgeTone.Neutral,
                  () => state.navigate(AdminRoute.Catalog)
                )
              ),

              // Two-column operational lists
              div(
                cls := "mp-admin-split", // Left: Recent & Awaiting Intake Orders
                div(
                  cls := "mp-admin-split-right",
                  div(
                    cls := "mp-card",
                    div(
                      rowBetween,
                      h2(sectionTitle, margin := "0", child.text <-- state.i18n.t("adm-dash-urgent-orders")),
                      badge(d.totalOrders.toString, BadgeTone.Brand)
                    ),
                    if d.recentOrders.isEmpty then
                      p(mutedText, margin := "0", child.text <-- state.i18n.t("adm-dash-no-orders"))
                    else
                      div(
                        stackSm,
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
                              minWidth   := "0",
                              flexGrow   := 1.0,
                              flexBasis  := "280px",
                              Controls.avatar(custName),
                              div(
                                stackXs,
                                minWidth := "0",
                                div(
                                  rowSm,
                                  flexWrap := "wrap",
                                  span(fontWeight := "800", fontSize := "14px", color := ink, ord.orderNumber.value),
                                  mpbuilder.ui.kit.components
                                    .Badge(orderStatusLabel(ord.status, lang))(_.tone := orderStatusTone(ord.status)),
                                  paymentStatusBadge(ord.payment.status, lang)
                                ),
                                div(smallText, s"$custName · $linesLbl · ${formatInstant(ord.placedAt)}")
                              )
                            ),
                            div(
                              rowSm,
                              flexShrink := 0.0,
                              margin     := "0 0 0 auto",
                              span(
                                fontWeight := "700",
                                fontSize   := "14px",
                                color      := ink,
                                whiteSpace := "nowrap",
                                formatMoney(ord.totals.grandTotalGross, ord.totals.currency, lang)
                              ),
                              if canIntake && needsAccept then
                                button(
                                  cls := "mp-btn mp-btn-primary mp-btn-sm",
                                  onClick.run(state.acceptOrder(ord.id)),
                                  Icons(Icon.Check, 15),
                                  span(child.text <-- state.i18n.t("adm-od-accept"))
                                )
                              else emptyNode,
                              button(
                                cls := "mp-btn mp-btn-secondary mp-btn-sm",
                                onClick.run(state.navigate(AdminRoute.OrderDetail(ord.id))),
                                span(child.text <-- state.i18n.t("adm-orders-open")),
                                Icons(Icon.ChevronRight, 15)
                              )
                            )
                          )
                        }
                      )
                  )
                ),

                // Right: Pending B2B Approvals
                div(
                  cls := "mp-admin-split-left",
                  div(
                    cls := "mp-card",
                    div(
                      rowBetween,
                      h2(sectionTitle, margin := "0", child.text <-- state.i18n.t("adm-dash-pending-customers")),
                      badge(
                        d.pendingB2BCustomers.toString,
                        if d.pendingB2BCustomers > 0 then BadgeTone.Amber else BadgeTone.Emerald
                      )
                    ),
                    if d.pendingCustomers.isEmpty then
                      p(mutedText, margin := "0", child.text <-- state.i18n.t("adm-dash-no-pending-customers"))
                    else
                      div(
                        stackSm,
                        d.pendingCustomers.map { cust =>
                          div(
                            flexDirection.column,
                            gap             := "8px",
                            padding         := "12px 14px",
                            borderRadius    := "12px",
                            backgroundColor := amberSoft,
                            border          := s"1px solid ${amberBorder}",
                            div(
                              rowBetween,
                              span(
                                fontWeight := "700",
                                fontSize   := "14px",
                                color      := ink,
                                cust.company
                                  .map(_.legalName.value)
                                  .getOrElse(s"${cust.contact.firstName.value} ${cust.contact.lastName.value}")
                              ),
                              badge(cust.segment.toString, BadgeTone.Amber)
                            ),
                            div(
                              smallText,
                              s"${cust.contact.email.value}${cust.company.map(c => s" · IČO ${c.registrationNumber.value}").getOrElse("")}"
                            ),
                            div(
                              rowSm,
                              if canManage then
                                button(
                                  cls := "mp-btn mp-btn-primary mp-btn-sm",
                                  onClick.run(state.approveCustomer(cust.id).unit),
                                  Icons(Icon.Check, 15),
                                  span(child.text <-- state.i18n.t("adm-cust-approve"))
                                )
                              else emptyNode,
                              button(
                                cls := "mp-btn mp-btn-secondary mp-btn-sm",
                                onClick.run(state.openCustomer(cust.id)),
                                span(child.text <-- state.i18n.t("adm-orders-open")),
                                Icons(Icon.ChevronRight, 15)
                              )
                            )
                          )
                        }
                      )
                  )
                )
              )
            )
      })
    )

  private def kpiCard(
      labelNode: Node,
      value: String,
      icon: Icon,
      tone: BadgeTone,
      onClickAction: () => UIO[Unit]
  ): Node =
    val (accent, soft) = tone match
      case BadgeTone.Brand   => (brand, brandSoft)
      case BadgeTone.Emerald => (emerald, emeraldSoft)
      case BadgeTone.Amber   => (amber, amberSoft)
      case BadgeTone.Rose    => (rose, roseSoft)
      case BadgeTone.Neutral => (inkSecondary, surfaceAlt)
    button(
      cls := "mp-kpi-card",
      onClick.run(onClickAction()),
      div(
        flexDirection.row,
        alignItems     := "flex-start",
        justifyContent := "space-between",
        gap            := "10px",
        span(smallText, fontWeight := "600", color := inkSecondary, lineHeight := "1.35", labelNode),
        div(cls := "mp-kpi-icon", backgroundColor := soft, color := accent, Icons(icon, 17))
      ),
      span(cls := "mp-kpi-value", if tone == BadgeTone.Rose then Seq(color := rose) else Seq(color := ink), value)
    )
