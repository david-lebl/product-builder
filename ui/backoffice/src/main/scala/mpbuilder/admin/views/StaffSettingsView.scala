package mpbuilder.admin.views

import com.raquo.laminar.api.L.{Button as _, Span as _, *, given}
import zio.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.admin.state.BackofficeState
import mpbuilder.backoffice.StoreDeliverySettingsView
import mpbuilder.identity.EmployeeRole
import mpbuilder.shared.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.components.{
  Alert,
  Badge,
  Button,
  ButtonTone,
  Card,
  CheckboxGroup,
  ConfirmDialog,
  EmptyState,
  Tabs,
  Tone
}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Staff Directory (Admin) & Store Delivery / Bank Transfer QR Settings (Manager | Admin).
  *
  * The forms are outside the regions that render the lists: a reload of the lists leaves what is being typed alone.
  */
object StaffSettingsView:

  private enum Tab derives CanEqual:
    case Staff, Delivery, Bank

    def key: String = s"adm-set-tab-${toString.toLowerCase}"

  private val tabsId = "adm-set-tab"

  def render(state: BackofficeState): UIO[UI] = ConfirmDialog.Handle.make.map { dialog =>
    val tabRef  = VarRef[Tab](Tab.Staff)
    val staff   = StaffForm(state)
    val pickup  = PickupForm(state)
    val courier = CourierForm(state)
    val bank    = BankForm(state)

    val t         = state.i18n.t(_: String)
    val isAdmin   = state.auth.mapDistinct(state.isAdmin)
    val canManage = state.auth.mapDistinct(state.canManage)
    val lang      = state.i18n.language
    val delivery  = state.deliverySettings

    def localized(en: String, cs: String): Signal[String] = lang.map(l => if l == Language.Cs then cs else en)

    def count(tab: Tab): Signal[Option[Int]] = tab match
      case Tab.Staff    => state.staffMembers.mapDistinct(all => Some(all.size))
      case Tab.Delivery => delivery.mapDistinct(_.map(_.pickupLocations.size))
      case Tab.Bank     => delivery.mapDistinct(_.map(_.bankAccounts.size))

    /** What `ui` shows once the settings are loaded; `loading` before. */
    def loaded(loading: Signal[String])(ui: => UI): UI =
      delivery
        .mapDistinct(_.isDefined)
        .render(if _ then ui else LoadingViews.list(loading))

    def settingsList(rows: (StoreDeliverySettingsView, Boolean, Language) => List[UI]): UI =
      delivery.combineLatest(canManage).combineLatest(lang).render { case ((settings, manage), l) =>
        div(cls := "mp-stack-sm", settings.toList.flatMap(rows(_, manage, l)))
      }

    val staffTab: UI =
      div(
        cls := "mp-stack-md",
        isAdmin.render {
          case true  => Card(_.title(t("adm-set-staff-add")))(staff.ui)
          case false =>
            lang.render(l =>
              Alert(Tone.Warning, "Admin Role Required")(
                _.text := (if l == Language.Cs then "Zakládání zaměstnanců a změna rolí vyžaduje roli Admin."
                           else "Staff creation and role management require the Admin role.")
              )(using state.i18n)
            )
        },
        Card()(staffList(state, dialog, isAdmin))
      )

    val deliveryTab: UI = loaded(t("adm-loading-settings"))(
      div(
        cls := "mp-stack-md",
        Card(_.title(localized("Shop Pickup Locations", "Odběrná místa")))(
          UI.when(canManage)(pickup.ui),
          settingsList((ds, manage, l) =>
            ds.pickupLocations.toList.map(loc =>
              listRow(
                div(
                  cls := "mp-row-sm",
                  span(fontWeight := "700", color := ink, loc.name(l)),
                  Badge(loc.id.value)()
                ),
                span(cls := "mp-small", loc.address(l))
              )(
                if manage then
                  deleteButton(
                    state,
                    dialog,
                    t("adm-set-pickup-delete-title"),
                    state.i18n.t("adm-set-pickup-delete-text", Map("name" -> loc.name(l))),
                    state.deletePickupLocation(loc.id)
                  )
                else UI.empty
              )
            )
          )
        ),
        Card(_.title(localized("Courier Services", "Kurýrní dopravci")))(
          UI.when(canManage)(courier.ui),
          settingsList((ds, manage, l) =>
            ds.couriersByCurrency.toList.sortBy(_._1.toString).flatMap { case (cur, opts) =>
              opts.toList.map(o =>
                listRow(
                  div(
                    cls      := "mp-row-sm",
                    flexWrap := "wrap",
                    span(fontWeight := "700", color := ink, o.name(l)),
                    Badge(cur.toString)(_.tone := Tone.Info),
                    Badge(formatMoney(o.feeNet, cur, l))(),
                    o.freeShippingThresholdNet
                      .map(f => Badge(s"Free > ${formatMoney(f, cur, l)}")(_.tone := Tone.Success))
                      .getOrElse(UI.empty)
                  ),
                  span(cls := "mp-small", s"${o.id.value} · ${o.estimatedDelivery(l)}")
                )(
                  if manage then
                    deleteButton(
                      state,
                      dialog,
                      t("adm-set-courier-delete-title"),
                      state.i18n.t("adm-set-courier-delete-text", Map("name" -> o.name(l), "currency" -> cur)),
                      state.deleteCourierOption(cur, o.id)
                    )
                  else UI.empty
                )
              )
            }
          )
        )
      )
    )

    val bankTab: UI = loaded(t("adm-loading-bank"))(
      div(
        cls := "mp-stack-md",
        UI.when(canManage)(Card(_.title(t("adm-set-bank-save")))(bank.ui)),
        Card()(
          settingsList((ds, manage, _) =>
            ds.bankAccounts.toList.sortBy(_._1.toString).map { case (cur, acc) =>
              listRow(
                div(
                  cls := "mp-row-sm",
                  Badge(cur.toString)(_.tone := Tone.Info),
                  span(fontWeight := "700", color := ink, acc.accountHolder.value)
                ),
                span(
                  cls := "mp-small",
                  s"IBAN: ${acc.iban.value}${acc.bic.map(b => s" · BIC: ${b.value}").getOrElse("")}"
                )
              )(
                if manage then Button(t("adm-cat-edit"))(_.small, onClick.run(bank.load(cur, acc)))
                else UI.empty
              )
            }
          )
        )
      )
    )

    div(
      cls   := "mp-stack-md",
      width := "100%",
      div(
        cls := "mp-stack-xs",
        h1(margin := "0px", fontSize    := "24px", fontWeight := "800", color := ink, t("adm-set-title")),
        p(cls     := "mp-muted", margin := "0px", t("adm-set-subtitle"))
      ),
      Tabs(FieldPort.over(tabsId, tabRef), t("adm-set-title"))(Tab.values.toSeq, tab => t(tab.key))(_.count(count)),
      // Not `_.panels`: the page is mounted again on each visit, and its parts are the same elements each time.
      div(
        Tabs.panel(tabsId),
        tabRef.render {
          case Tab.Staff    => staffTab
          case Tab.Delivery => deliveryTab
          case Tab.Bank     => bankTab
        }
      ),
      dialog.render(using state.i18n)
    )
  }

  private def listRow(content: UI*)(action: UI): UI =
    div(
      cls             := "mp-row-between",
      flexWrap        := "wrap",
      padding         := "12px",
      borderRadius    := "10px",
      backgroundColor := surfaceAlt,
      border          := s"1px solid ${Palette.edge}",
      div(cls := "mp-stack-xs", content),
      action
    )

  /** Asks before `run`, which takes something away from customers or staff. */
  private def confirm(
      state: BackofficeState,
      dialog: ConfirmDialog.Handle,
      title: Signal[String],
      message: Signal[String],
      action: Signal[String],
      run: UIO[Unit]
  ): UIO[Unit] =
    dialog.open(
      ConfirmDialog.Config(
        title = title,
        message = message,
        confirmLabel = action,
        cancelLabel = state.i18n.t("adm-cat-cancel"),
        tone = ButtonTone.Danger,
        onConfirm = _ => run
      )
    )

  private def deleteButton(
      state: BackofficeState,
      dialog: ConfirmDialog.Handle,
      title: Signal[String],
      message: Signal[String],
      delete: UIO[Unit]
  ): UI =
    val label = state.i18n.t("adm-cat-delete")
    Button(label)(_.danger, _.small, onClick.run(confirm(state, dialog, title, message, label, delete)))

  private def staffList(state: BackofficeState, dialog: ConfirmDialog.Handle, isAdminNow: Signal[Boolean]): UI =
    state.staffMembers.combineLatest(isAdminNow).combineLatest(state.i18n.language).render {
      case ((Nil, _), lang) =>
        EmptyState(
          Icon.Users,
          if lang == Language.Cs then "Seznam zaměstnanců je dostupný pro role Manager a Admin."
          else "Staff directory is visible to Manager and Admin roles."
        )(_.compact)
      case ((staff, isAdmin), _) =>
        div(
          cls := "mp-stack-sm",
          staff.sortBy(_.employeeId.value).map { emp =>
            listRow(
              div(
                cls      := "mp-row-sm",
                flexWrap := "wrap",
                span(fontWeight := "700", color := ink, emp.displayName.value),
                Badge(emp.employeeId.value)(),
                Badge(if emp.isActive then "Active" else "Inactive")(_.tone := (if emp.isActive then Tone.Success
                                                                                else Tone.Danger))
              ),
              span(cls := "mp-small", emp.email.value),
              if isAdmin then
                CheckboxGroup(
                  FieldPort.of(s"adm-staff-roles-${emp.employeeId.value}", Val(emp.roles))(
                    state.updateStaffRoles(emp.employeeId, _)
                  ),
                  state.i18n.t("adm-set-staff-roles").map(label => s"$label: ${emp.displayName.value}")
                )(EmployeeRole.values.toSeq, _.toString)(_.pills, _.small, _.hideLabel)(using state.i18n)
              else
                div(
                  cls := "mp-row-wrap",
                  EmployeeRole.values.toList.filter(emp.roles).map(r => Badge(r.toString)(_.tone := Tone.Info))
                )
            )(
              if isAdmin then
                if emp.isActive then
                  val label = state.i18n.t("adm-set-staff-deactivate")
                  Button(label)(
                    _.small,
                    _.danger,
                    onClick.run(
                      confirm(
                        state,
                        dialog,
                        state.i18n.t("adm-set-staff-deactivate-title"),
                        state.i18n.t("adm-set-staff-deactivate-text", Map("name" -> emp.displayName.value)),
                        label,
                        state.setStaffActive(emp.employeeId, false)
                      )
                    )
                  )
                else
                  Button(state.i18n.t("adm-set-staff-activate"))(
                    _.small,
                    _.primary,
                    onClick.run(state.setStaffActive(emp.employeeId, true))
                  )
              else UI.empty
            )
          }
        )
    }
end StaffSettingsView
