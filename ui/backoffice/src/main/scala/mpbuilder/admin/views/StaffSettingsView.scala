package mpbuilder.admin.views

import kyo.*
import kyo.UI.*
import kyo.Style.*
import mpbuilder.admin.state.BackofficeState
import mpbuilder.identity.EmployeeRole
import mpbuilder.shared.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.components.{Alert, Badge, Button, ButtonTone, Card, CheckboxGroup, TabItem, Tabs, Tone}
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Staff Directory (Admin) & Store Delivery / Bank Transfer QR Settings (Manager | Admin). */
object StaffSettingsView:

  private enum Tab:
    case Staff, Delivery, Bank

  def render(state: BackofficeState): UI < Sync =
    for
      tabRef  <- Signal.initRef[Tab](Tab.Staff)
      staff   <- StaffForm.init(state)
      pickup  <- PickupForm.init(state)
      courier <- CourierForm.init(state)
      bank    <- BankForm.init(state)
    yield
      val combined =
        tabRef
          .combineLatest(state.staffMembers)
          .combineLatest(state.deliverySettings)
          .combineLatest(state.auth)
          .combineLatest(state.i18n.language)

      combined.render { case ((((activeTab, staffList), delivOpt), authOpt), lang) =>
        val isCs      = lang == Language.Cs
        val canManage = state.canManage(authOpt)
        val isAdmin   = state.isAdmin(authOpt)

        val tabs = List(
          TabItem(Tab.Staff, if isCs then "Zaměstnanci" else "Staff Directory", Some(staffList.size)),
          TabItem(
            Tab.Delivery,
            if isCs then "Odběr a dopravci" else "Pickup & Couriers",
            delivOpt.map(_.pickupLocations.size)
          ),
          TabItem(
            Tab.Bank,
            if isCs then "Bankovní QR účty" else "Bank QR Accounts",
            delivOpt.map(_.bankAccounts.size)
          )
        )

        div.style(stackMd.width(100.pct))(
          div.style(stackXs)(
            h1(state.i18n.t("adm-set-title"))
              .style(Style.margin(0.px).fontSize(24.px).fontWeight(FontWeight.w800).color(ink)),
            p(state.i18n.t("adm-set-subtitle")).style(mutedText.margin(0.px))
          ),

          Tabs("adm-settings-tabs", state.i18n.t("adm-set-title"), activeTab, tabRef.set)(tabs)
            .panel(
              activeTab match
                case Tab.Staff =>
                  div.style(stackMd)(
                    if !isAdmin then
                      Alert(if lang == Language.Cs then "Je potřeba role Admin" else "Admin Role Required").warning
                        .line(if lang == Language.Cs then "Zakládání zaměstnanců a změna rolí vyžaduje roli Admin."
                        else "Staff creation and role management require the Admin role.")
                        .ui
                    else Card(state.i18n.t("adm-set-staff-add"))(staff.ui).ui,

                    Card
                      .plain(
                        if staffList.isEmpty then
                          span(if lang == Language.Cs then "Seznam zaměstnanců je dostupný pro role Manager a Admin."
                          else "Staff directory is visible to Manager and Admin roles.").style(mutedText)
                        else
                          div.style(stackSm)(
                            staffList.sortBy(_.employeeId.value).map { emp =>
                              div.style(
                                rowBetween
                                  .flexWrap(FlexWrap.wrap)
                                  .padding(12.px)
                                  .rounded(10.px)
                                  .bg(surfaceAlt)
                                  .border(1.px, Palette.border)
                              )(
                                div.style(stackXs)(
                                  div.style(rowSm.flexWrap(FlexWrap.wrap))(
                                    span(emp.displayName.value).style(Style.fontWeight(FontWeight.w700).color(ink)),
                                    Badge(emp.employeeId.value, Tone.Neutral),
                                    Badge(
                                      if emp.isActive then "Active" else "Inactive",
                                      if emp.isActive then Tone.Success else Tone.Danger
                                    )
                                  ),
                                  span(emp.email.value).style(smallText),
                                  if isAdmin then
                                    CheckboxGroup(
                                      FieldPort.of[Set[EmployeeRole]](
                                        s"staff-roles-${emp.employeeId.value}",
                                        Signal.initConst(emp.roles),
                                        state.updateStaffRoles(emp.employeeId, _)
                                      ),
                                      state.i18n.t("adm-set-staff-roles")
                                    )(EmployeeRole.values.toSeq)(_.toString).pills.small.hideLabel.ui(using state.i18n)
                                  else
                                    div.style(rowWrap)(
                                      EmployeeRole.values.toSeq
                                        .filter(emp.roles.contains)
                                        .map(r => Badge(r.toString, Tone.Brand))*
                                    )
                                ),
                                if isAdmin then
                                  Button(state.i18n.t(if emp.isActive then "adm-set-staff-deactivate"
                                  else "adm-set-staff-activate")).small
                                    .tone(if emp.isActive then ButtonTone.Danger else ButtonTone.Primary)
                                    .onClick(state.setStaffActive(emp.employeeId, !emp.isActive))
                                    .ui
                                else UI.empty
                              )
                            }*
                          )
                      )
                      .ui
                  )

                case Tab.Delivery =>
                  delivOpt match
                    case None     => Card.plain(span("Loading settings...").style(mutedText)).ui
                    case Some(ds) =>
                      div.style(stackMd)(
                        // Pickup Locations
                        Card(if lang == Language.Cs then "Odběrná místa" else "Shop Pickup Locations")(
                          if canManage then pickup.ui
                          else UI.empty,
                          div.style(stackSm)(
                            ds.pickupLocations.map { loc =>
                              div.style(
                                rowBetween
                                  .flexWrap(FlexWrap.wrap)
                                  .padding(12.px)
                                  .rounded(10.px)
                                  .bg(surfaceAlt)
                                  .border(1.px, Palette.border)
                              )(
                                div.style(stackXs)(
                                  div.style(rowSm)(
                                    span(loc.name(lang)).style(Style.fontWeight(FontWeight.w700).color(ink)),
                                    Badge(loc.id.value, Tone.Neutral)
                                  ),
                                  span(loc.address(lang)).style(smallText)
                                ),
                                if canManage then
                                  Button(state.i18n.t("adm-cat-delete")).danger.small
                                    .onClick(state.deletePickupLocation(loc.id))
                                    .ui
                                else UI.empty
                              )
                            }*
                          )
                        ).ui,

                        // Courier Options
                        Card(if lang == Language.Cs then "Kurýrní dopravci" else "Courier Services")(
                          if canManage then courier.ui
                          else UI.empty,
                          div.style(stackSm)(
                            ds.couriersByCurrency.toList.sortBy(_._1.toString).flatMap { case (cur, opts) =>
                              opts.map { o =>
                                div.style(
                                  rowBetween
                                    .flexWrap(FlexWrap.wrap)
                                    .padding(12.px)
                                    .rounded(10.px)
                                    .bg(surfaceAlt)
                                    .border(1.px, Palette.border)
                                )(
                                  div.style(stackXs)(
                                    div.style(rowSm.flexWrap(FlexWrap.wrap))(
                                      span(o.name(lang)).style(Style.fontWeight(FontWeight.w700).color(ink)),
                                      Badge(cur.toString, Tone.Brand),
                                      Badge(formatMoney(o.feeNet, cur, lang), Tone.Neutral),
                                      o.freeShippingThresholdNet
                                        .map(f => Badge(s"Free > ${formatMoney(f, cur, lang)}", Tone.Success))
                                        .getOrElse(UI.empty)
                                    ),
                                    span(s"${o.id.value} · ${o.estimatedDelivery(lang)}").style(smallText)
                                  ),
                                  if canManage then
                                    Button(state.i18n.t("adm-cat-delete")).danger.small
                                      .onClick(state.deleteCourierOption(cur, o.id))
                                      .ui
                                  else UI.empty
                                )
                              }
                            }*
                          )
                        ).ui
                      )

                case Tab.Bank =>
                  delivOpt match
                    case None     => Card.plain(span("Loading bank accounts...").style(mutedText)).ui
                    case Some(ds) =>
                      div.style(stackMd)(
                        if canManage then Card(state.i18n.t("adm-set-bank-save"))(bank.ui).ui
                        else UI.empty,

                        Card
                          .plain(
                            div.style(stackSm)(
                              ds.bankAccounts.toList.sortBy(_._1.toString).map { case (cur, acc) =>
                                div.style(
                                  rowBetween
                                    .flexWrap(FlexWrap.wrap)
                                    .padding(12.px)
                                    .rounded(10.px)
                                    .bg(surfaceAlt)
                                    .border(1.px, Palette.border)
                                )(
                                  div.style(stackXs)(
                                    div.style(rowSm)(
                                      Badge(cur.toString, Tone.Brand),
                                      span(acc.accountHolder.value).style(Style.fontWeight(FontWeight.w700).color(ink))
                                    ),
                                    span(
                                      s"IBAN: ${acc.iban.value}${acc.bic.map(b => s" · BIC: ${b.value}").getOrElse("")}"
                                    )
                                      .style(smallText)
                                  ),
                                  if canManage then
                                    Button(state.i18n.t("adm-cat-edit")).small
                                      .onClick(bank.load(cur, acc))
                                      .ui
                                  else UI.empty
                                )
                              }*
                            )
                          )
                          .ui
                      )
            )
            .ui
        )
      }
