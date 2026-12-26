package mpbuilder.admin.views

import kyo.*
import kyo.UI.*
import kyo.Style.*
import mpbuilder.admin.state.{AdminRoute, BackofficeState}
import mpbuilder.ordering.OrderStatus
import mpbuilder.shared.Language
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.components.{Avatar, Badge, Button, Card, StatCard, Tone}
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
          Card
            .plain(
              span(if lang == Language.Cs then "Načítání přehledu..." else "Loading dashboard...").style(mutedText)
            )
            .ui

        case Some(d) =>
          div.style(stackLg.width(100.pct))(
            // Title header
            div.style(rowBetween.flexWrap(FlexWrap.wrap))(
              div.style(stackXs)(
                h1(state.i18n.t("adm-dash-title")).cssClass("mp-page-title"),
                p(state.i18n.t("adm-dash-subtitle")).style(mutedText.margin(0.px))
              ),
              Button(state.i18n.t("adm-dash-view-all-orders")).primary.small
                .icon(Icon.Inbox)
                .onClick(state.navigate(AdminRoute.Orders))
                .ui
            ),

            // KPI Stat Grids — order pipeline, then business health
            StatCard.grid(
              StatCard(state.i18n.t("adm-kpi-awaiting-intake"), d.ordersAwaitingIntake.toString)
                .icon(Icon.Inbox)
                .tone(Tone.Warning)
                .onClick(state.navigate(AdminRoute.Orders))
                .ui,
              StatCard(state.i18n.t("adm-kpi-awaiting-payment"), d.ordersAwaitingPayment.toString)
                .icon(Icon.CreditCard)
                .tone(Tone.Warning)
                .onClick(state.navigate(AdminRoute.Orders))
                .ui,
              StatCard(state.i18n.t("adm-kpi-accepted"), d.ordersAccepted.toString)
                .icon(Icon.CheckCircle)
                .tone(Tone.Success)
                .onClick(state.navigate(AdminRoute.Orders))
                .ui,
              StatCard(state.i18n.t("adm-kpi-in-production"), d.ordersInProduction.toString)
                .icon(Icon.Printer)
                .tone(Tone.Brand)
                .onClick(state.navigate(AdminRoute.Orders))
                .ui,
              StatCard(state.i18n.t("adm-kpi-ready-dispatch"), d.ordersReadyForDispatch.toString)
                .icon(Icon.Truck)
                .tone(Tone.Brand)
                .onClick(state.navigate(AdminRoute.Orders))
                .ui,
              StatCard(state.i18n.t("adm-kpi-on-hold"), d.ordersOnHold.toString)
                .icon(Icon.Pause)
                .tone(if d.ordersOnHold > 0 then Tone.Danger else Tone.Neutral)
                .onClick(state.navigate(AdminRoute.Orders))
                .ui
            ),
            StatCard.grid(
              StatCard(state.i18n.t("adm-kpi-pending-b2b"), d.pendingB2BCustomers.toString)
                .icon(Icon.Building)
                .tone(if d.pendingB2BCustomers > 0 then Tone.Warning else Tone.Success)
                .onClick(state.navigate(AdminRoute.Customers))
                .ui,
              StatCard(state.i18n.t("adm-kpi-active-promos"), d.activePromoCodes.toString)
                .icon(Icon.Percent)
                .tone(Tone.Brand)
                .onClick(state.navigate(AdminRoute.Pricing))
                .ui,
              StatCard(state.i18n.t("adm-kpi-catalog"), s"${d.catalogCategoryCount} / ${d.catalogMaterialCount}")
                .icon(Icon.Layers)
                .tone(Tone.Neutral)
                .onClick(state.navigate(AdminRoute.Catalog))
                .ui
            ),

            // Two-column operational lists
            div.cssClass("mp-admin-split")(
              // Left: Recent & Awaiting Intake Orders
              div.cssClass("mp-admin-split-right")(
                Card(state.i18n.t("adm-dash-urgent-orders"))(if d.recentOrders.isEmpty then
                  p(state.i18n.t("adm-dash-no-orders")).style(mutedText.margin(0.px))
                else
                  div.style(stackSm)(
                    d.recentOrders.map { ord =>
                      val needsAccept = ord.status match
                        case OrderStatus.Placed | OrderStatus.Confirmed => true
                        case _                                          => false
                      val custName = ord.customer.companyName.map(_.value).getOrElse(ord.customer.fullName.value)
                      val linesLbl =
                        if lang == Language.Cs then s"${ord.lines.size} pol."
                        else if ord.lines.size == 1 then "1 line"
                        else s"${ord.lines.size} lines"
                      div.cssClass("mp-list-row")(
                        div.style(
                          Style.row.align(Alignment.center).gap(12.px).minWidth(0.px).flexGrow(1.0).flexBasis(280.px)
                        )(
                          Avatar(custName),
                          div.style(stackXs.minWidth(0.px))(
                            div.style(rowSm.flexWrap(FlexWrap.wrap))(
                              span(ord.orderNumber.value)
                                .style(Style.fontWeight(FontWeight.w800).fontSize(14.px).color(ink)),
                              Badge(orderStatusLabel(ord.status, lang), orderStatusTone(ord.status)),
                              paymentStatusBadge(ord.payment.status, lang)
                            ),
                            div.style(smallText)(s"$custName · $linesLbl · ${formatInstant(ord.placedAt)}")
                          )
                        ),
                        div.style(rowSm.flexShrink(0.0).margin(0.px, 0.px, 0.px, Length.Auto))(
                          span(formatMoney(ord.totals.grandTotalGross, ord.totals.currency, lang))
                            .style(
                              Style
                                .fontWeight(FontWeight.w700)
                                .fontSize(14.px)
                                .color(ink)
                                .whiteSpace(WhiteSpace.noWrap)
                            ),
                          if canIntake && needsAccept then
                            Button(state.i18n.t("adm-od-accept")).primary.small
                              .icon(Icon.Check)
                              .onClick(state.acceptOrder(ord.id))
                              .ui
                          else UI.empty,
                          Button(state.i18n.t("adm-orders-open")).small
                            .iconEnd(Icon.ChevronRight)
                            .onClick(state.navigate(AdminRoute.OrderDetail(ord.id)))
                            .ui
                        )
                      )
                    }*
                  )).actions(Badge(d.totalOrders.toString, Tone.Brand)).ui
              ),

              // Right: Pending B2B Approvals
              div.cssClass("mp-admin-split-left")(
                Card(state.i18n.t("adm-dash-pending-customers"))(if d.pendingCustomers.isEmpty then
                  p(state.i18n.t("adm-dash-no-pending-customers")).style(mutedText.margin(0.px))
                else
                  div.style(stackSm)(
                    d.pendingCustomers.map { cust =>
                      div.style(
                        Style.column
                          .gap(8.px)
                          .padding(12.px, 14.px)
                          .rounded(12.px)
                          .bg(amberSoft)
                          .border(1.px, amberBorder)
                      )(
                        div.style(rowBetween)(
                          span(
                            cust.company
                              .map(_.legalName.value)
                              .getOrElse(s"${cust.contact.firstName.value} ${cust.contact.lastName.value}")
                          )
                            .style(Style.fontWeight(FontWeight.w700).fontSize(14.px).color(ink)),
                          Badge(cust.segment.toString, Tone.Warning)
                        ),
                        div.style(smallText)(
                          s"${cust.contact.email.value}${cust.company.map(c => s" · IČO ${c.registrationNumber.value}").getOrElse("")}"
                        ),
                        div.style(rowSm)(
                          if canManage then
                            Button(state.i18n.t("adm-cust-approve")).primary.small
                              .icon(Icon.Check)
                              .onClick(state.approveCustomer(cust.id))
                              .ui
                          else UI.empty,
                          Button(state.i18n.t("adm-orders-open")).small
                            .iconEnd(Icon.ChevronRight)
                            .onClick(state.openCustomer(cust.id))
                            .ui
                        )
                      )
                    }*
                  ))
                  .actions(
                    Badge(
                      d.pendingB2BCustomers.toString,
                      if d.pendingB2BCustomers > 0 then Tone.Warning else Tone.Success
                    )
                  )
                  .ui
              )
            )
          )
    }
