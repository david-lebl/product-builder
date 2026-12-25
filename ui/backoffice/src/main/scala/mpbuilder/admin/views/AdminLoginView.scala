package mpbuilder.admin.views

import com.raquo.laminar.api.L.{Button as _, *}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.admin.state.{BackofficeState, StaffIssue}
import mpbuilder.shared.Language
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.shared.i18n.Languages
import mpbuilder.ui.kit.components.{Button, Controls, FormLayout, Icons, TextField}
import mpbuilder.ui.kit.form.{Field, Form}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.shared.form.DomainRules
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Staff Backoffice login screen with quick-fill demo staff cards for Admin, Manager, and Prepress roles. */
object AdminLoginView:

  private final case class DemoStaff(
      label: String,
      email: String,
      roles: List[String],
      roleKey: String,
      tone: BadgeTone
  )

  private val DemoPassword = "staff1234"

  private val demoStaff: List[DemoStaff] = List(
    DemoStaff(
      "Admin Operator",
      "admin@printshop.cz",
      List("Admin", "Manager", "Operator"),
      "adm-login-role-admin",
      BadgeTone.Brand
    ),
    DemoStaff(
      "Operations Manager",
      "manager@printshop.cz",
      List("Manager", "Operator"),
      "adm-login-role-manager",
      BadgeTone.Emerald
    ),
    DemoStaff(
      "Prepress Specialist",
      "prepress@printshop.cz",
      List("Prepress"),
      "adm-login-role-prepress",
      BadgeTone.Amber
    )
  )

  def render(
      state: BackofficeState,
      onBackToStorefront: Option[() => UIO[Unit]] = None
  ): HtmlElement =
    given i18n: AppI18n[Language] = state.i18n
    // Prefilled with the first demo account.
    val email    = Field("staff-email", demoStaff.head.email, DomainRules.email)
    val password = Field("staff-password", DemoPassword, DomainRules.nonEmpty)
    val form     = Form(email, password)

    val signIn: UIO[Unit] =
      form.submit(
        for
          e <- email.result
          p <- password.result
        yield (e, p)
      )((e, p) => state.login(e, p).foldZIO(err => form.reject(StaffIssue.of(err)), _ => ZIO.unit))

    div(
      cls := "mp-admin-login-shell", // Top utility bar (Storefront link + EN/CS)
      div(
        flexDirection.row,
        width          := "500px",
        maxWidth       := "100%",
        justifyContent := "space-between",
        alignItems     := "center",
        margin         := "0 0 14px 0",
        onBackToStorefront.fold(div())(goBack =>
          Button(i18n.t("adm-back-to-storefront"), goBack()).small.icon(Icon.ArrowLeft).ui
        ),
        div(
          rowSm,
          Controls.languageSwitch(state.i18n, Languages.switchOptions, l => state.setLanguage(l)),
          Controls.themeToggle(state.theme, state.i18n, outlined = true)
        )
      ),

      div(
        cls := "mp-admin-login-card", // Header
        div(
          flexDirection.row,
          alignItems := "center",
          gap        := "14px",
          div(
            cls          := "mp-logo-mark",
            width        := "46px",
            height       := "46px",
            borderRadius := "14px",
            Icons(Icon.Printer, 24)
          ),
          div(
            flexDirection.column,
            gap := "2px",
            h1(
              margin        := "0",
              fontSize      := "21px",
              fontWeight    := "800",
              letterSpacing := "-0.3px",
              color         := ink,
              child.text <-- i18n.t("adm-login-title")
            ),
            span(smallText, child.text <-- i18n.t("brand-name"))
          )
        ),

        p(mutedText, margin := "0", child.text <-- i18n.t("adm-login-subtitle")),

        // Why the previous session ended, if it did not end by signing out
        FormLayout.issue(state.errorBanner),
        FormLayout.form(signIn)(
          TextField.email(email).label(i18n.t("adm-login-email")).required.ui,
          TextField.password(password).label(i18n.t("adm-login-password")).required.ui,
          FormLayout.issue(form.issue),
          Button
            .submit(
              form.busy.flatMapSwitch(busy => i18n.t(if busy then "adm-login-signing-in" else "adm-login-submit"))
            )
            .primary
            .large
            .fullWidth
            .icon(Icon.Lock)
            .loading(form.busy)
            .ui
        ),

        hr(dividerStyle),

        // Quick-fill Demo Staff
        div(
          stackSm,
          div(
            fontSize   := "13px",
            fontWeight := "700",
            color      := ink,
            child.text <-- i18n.t("adm-login-demo-title")
          ),
          div(smallText, child.text <-- i18n.t("adm-login-demo-hint")),
          div(
            stackSm,
            demoStaff.map { staff =>
              button(
                typ       := "button",
                cls       := "mp-option-card",
                flexBasis := "auto",
                width     := "100%",
                padding   := "10px 12px",
                onClick.run(form.reset *> email.set(staff.email) *> password.set(DemoPassword)),
                div(
                  flexDirection.row,
                  alignItems := "flex-start",
                  gap        := "12px",
                  width      := "100%",
                  Controls.avatar(staff.label),
                  div(
                    flexDirection.column,
                    gap      := "3px",
                    flexGrow := 1.0,
                    minWidth := "0",
                    div(
                      rowBetween,
                      width    := "100%",
                      flexWrap := "wrap",
                      gap      := "6px",
                      span(fontWeight := "700", fontSize := "13px", color := ink, staff.label),
                      div(
                        flexDirection.row,
                        gap      := "4px",
                        flexWrap := "wrap",
                        staff.roles.map(r => badge(r, staff.tone))
                      )
                    ),
                    span(smallText, staff.email),
                    span(fontSize := "12px", color := inkSecondary, child.text <-- i18n.t(staff.roleKey))
                  )
                )
              )
            }
          )
        )
      )
    )
