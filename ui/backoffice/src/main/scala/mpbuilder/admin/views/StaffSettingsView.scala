package mpbuilder.admin.views

import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.IO
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.admin.state.BackofficeState
import mpbuilder.backoffice.StoreDeliverySettingsView
import mpbuilder.identity.EmployeeRole
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.components.{Button, ButtonTone, TabBar}
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Staff Directory (Admin) & Store Delivery / Bank Transfer QR Settings (Manager | Admin).
  *
  * The forms are outside the regions that render the lists: a reload of the lists leaves what is being typed alone.
  */
object StaffSettingsView:

  private enum Tab derives CanEqual:
    case Staff, Delivery, Bank

  def render(state: BackofficeState): IO[UI] = IO {
    val tabRef  = Ref.make[Tab](Tab.Staff)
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

    val tabBar: UI =
      tabRef.combineLatest(state.staffMembers).combineLatest(delivery).combineLatest(lang).render {
        case (((activeTab, staffList), delivOpt), l) =>
          val isCs = l == Language.Cs
          TabBar.render[Tab](
            items = List(
              TabBar.TabItem(Tab.Staff, if isCs then "Zaměstnanci" else "Staff Directory", Some(staffList.size)),
              TabBar.TabItem(
                Tab.Delivery,
                if isCs then "Odběr a dopravci" else "Pickup & Couriers",
                delivOpt.map(_.pickupLocations.size)
              ),
              TabBar.TabItem(
                Tab.Bank,
                if isCs then "Bankovní QR účty" else "Bank QR Accounts",
                delivOpt.map(_.bankAccounts.size)
              )
            ),
            active = activeTab,
            onSelect = tabRef.set(_)
          )
      }

    def sectionTitle(text: Signal[String]): UI = h2(cls := "mp-section-title", margin := "0px", text)

    /** What `ui` shows once the settings are loaded; `loading` before. */
    def loaded(loading: String)(ui: => UI): UI =
      delivery
        .mapDistinct(_.isDefined)
        .render(if _ then ui else div(cls := "mp-card", span(cls := "mp-muted", loading)))

    def settingsList(rows: (StoreDeliverySettingsView, Boolean, Language) => List[UI]): UI =
      delivery.combineLatest(canManage).combineLatest(lang).render { case ((settings, manage), l) =>
        div(cls := "mp-stack-sm", settings.toList.flatMap(rows(_, manage, l)))
      }

    val staffTab: UI =
      div(
        cls := "mp-stack-md",
        isAdmin.render {
          case true  => div(cls := "mp-card", sectionTitle(t("adm-set-staff-add")), staff.ui)
          case false =>
            lang.render(l =>
              alertBanner(
                BadgeTone.Amber,
                span("Admin Role Required"),
                List(
                  if l == Language.Cs then "Zakládání zaměstnanců a změna rolí vyžaduje roli Admin."
                  else "Staff creation and role management require the Admin role."
                )
              )
            )
        },
        div(cls := "mp-card", staffList(state, isAdmin))
      )

    val deliveryTab: UI = loaded("Loading settings...")(
      div(
        cls := "mp-stack-md",
        div(
          cls := "mp-card",
          sectionTitle(localized("Shop Pickup Locations", "Odběrná místa")),
          UI.when(canManage)(pickup.ui),
          settingsList((ds, manage, l) =>
            ds.pickupLocations.toList.map(loc =>
              listRow(
                div(
                  cls := "mp-row-sm",
                  span(fontWeight := "700", color := ink, loc.name(l)),
                  badge(loc.id.value, BadgeTone.Neutral)
                ),
                span(cls := "mp-small", loc.address(l))
              )(if manage then deleteButton(state, state.deletePickupLocation(loc.id)) else UI.empty)
            )
          )
        ),
        div(
          cls := "mp-card",
          sectionTitle(localized("Courier Services", "Kurýrní dopravci")),
          UI.when(canManage)(courier.ui),
          settingsList((ds, manage, l) =>
            ds.couriersByCurrency.toList.sortBy(_._1.toString).flatMap { case (cur, opts) =>
              opts.toList.map(o =>
                listRow(
                  div(
                    cls      := "mp-row-sm",
                    flexWrap := "wrap",
                    span(fontWeight := "700", color := ink, o.name(l)),
                    badge(cur.toString, BadgeTone.Brand),
                    badge(formatMoney(o.feeNet, cur, l), BadgeTone.Neutral),
                    o.freeShippingThresholdNet
                      .map(f => badge(s"Free > ${formatMoney(f, cur, l)}", BadgeTone.Emerald))
                      .getOrElse(UI.empty)
                  ),
                  span(cls := "mp-small", s"${o.id.value} · ${o.estimatedDelivery(l)}")
                )(if manage then deleteButton(state, state.deleteCourierOption(cur, o.id)) else UI.empty)
              )
            }
          )
        )
      )
    )

    val bankTab: UI = loaded("Loading bank accounts...")(
      div(
        cls := "mp-stack-md",
        UI.when(canManage)(div(cls := "mp-card", sectionTitle(t("adm-set-bank-save")), bank.ui)),
        div(
          cls := "mp-card",
          settingsList((ds, manage, _) =>
            ds.bankAccounts.toList.sortBy(_._1.toString).map { case (cur, acc) =>
              listRow(
                div(
                  cls := "mp-row-sm",
                  badge(cur.toString, BadgeTone.Brand),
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
      tabBar,
      tabRef.render {
        case Tab.Staff    => staffTab
        case Tab.Delivery => deliveryTab
        case Tab.Bank     => bankTab
      }
    )
  }

  private def listRow(content: UI*)(action: UI): UI =
    div(
      cls             := "mp-row-between",
      flexWrap        := "wrap",
      padding         := "12px",
      borderRadius    := "10px",
      backgroundColor := surfaceAlt,
      border          := s"1px solid ${Palette.borderDefault}",
      div(cls := "mp-stack-xs", content),
      action
    )

  private def deleteButton(state: BackofficeState, delete: IO[Unit]): UI =
    Button(state.i18n.t("adm-cat-delete"))(_.danger, _.small, onClick.run(delete))

  private def staffList(state: BackofficeState, isAdminNow: Signal[Boolean]): UI =
    state.staffMembers.combineLatest(isAdminNow).combineLatest(state.i18n.language).render {
      case ((Nil, _), lang) =>
        span(
          cls := "mp-muted",
          if lang == Language.Cs then "Seznam zaměstnanců je dostupný pro role Manager a Admin."
          else "Staff directory is visible to Manager and Admin roles."
        )
      case ((staff, isAdmin), _) =>
        div(
          cls := "mp-stack-sm",
          staff.sortBy(_.employeeId.value).map { emp =>
            listRow(
              div(
                cls      := "mp-row-sm",
                flexWrap := "wrap",
                span(fontWeight := "700", color := ink, emp.displayName.value),
                badge(emp.employeeId.value, BadgeTone.Neutral),
                badge(
                  if emp.isActive then "Active" else "Inactive",
                  if emp.isActive then BadgeTone.Emerald else BadgeTone.Rose
                )
              ),
              span(cls := "mp-small", emp.email.value),
              div(
                cls := "mp-row-wrap",
                EmployeeRole.values.toList.map { r =>
                  val has = emp.roles.contains(r)
                  if isAdmin then
                    button(
                      cls      := (if has then "mp-pill-active" else "mp-pill"),
                      padding  := "3px 10px",
                      fontSize := "11px",
                      onClick.run(
                        state.updateStaffRoles(emp.employeeId, if has then emp.roles - r else emp.roles + r)
                      ),
                      r.toString
                    )
                  else if has then badge(r.toString, BadgeTone.Brand)
                  else UI.empty
                }
              )
            )(
              if isAdmin then
                Button(state.i18n.t(if emp.isActive then "adm-set-staff-deactivate" else "adm-set-staff-activate"))(
                  _.small,
                  _.tone := (if emp.isActive then ButtonTone.Danger else ButtonTone.Primary),
                  onClick.run(state.setStaffActive(emp.employeeId, !emp.isActive))
                )
              else UI.empty
            )
          }
        )
    }
end StaffSettingsView
