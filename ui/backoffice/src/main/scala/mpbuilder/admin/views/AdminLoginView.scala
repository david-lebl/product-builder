package mpbuilder.admin.views

import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.IO
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.admin.state.BackofficeState
import mpbuilder.backoffice.BackofficeError
import mpbuilder.identity.IdentityError
import mpbuilder.shared.Language
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.shared.i18n.Languages
import mpbuilder.ui.kit.components.{Button, Controls, FormLayout, Icons, PasswordField, TextField}
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.shared.form.DomainRules
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.shared.components.CommonComponents.*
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

  final private[admin] class Session(state: BackofficeState):
    val email    = FormField.text("adm-login-email", DomainRules.email, "admin@printshop.cz")
    val password = FormField.text("adm-login-password", DomainRules.nonEmpty, "staff1234")
    val form     = Form(email, password)

    /** Text key of what stopped the last sign-in. */
    val error: Ref[Option[String]] = Ref.make(None)

    def submit: IO[Unit] =
      error.set(None) *> form.submit((email.valid, password.valid).tupled)((e, p) =>
        state.login(e, p).value.attempt.flatMap(result => error.set(errorKey(result)))
      )

    def fill(staffEmail: String): IO[Unit] =
      email.load(staffEmail) *> password.load("staff1234") *> error.set(None)

  def render(
      state: BackofficeState,
      onBackToStorefront: Option[() => IO[Unit]] = None
  ): IO[UI] = IO(view(state, Session(state), onBackToStorefront))

  private[admin] def view(
      state: BackofficeState,
      session: Session,
      onBackToStorefront: Option[() => IO[Unit]] = None
  ): UI =
    import session.{email, form, password}
    given AppI18n[Language] = state.i18n
    val t                   = state.i18n.t(_: String)

    div(
      cls := "mp-admin-login-shell", // Top utility bar (Storefront link + EN/CS)
      div(
        flexDirection.row,
        width          := "500px",
        maxWidth       := "100%",
        justifyContent := "space-between",
        alignItems     := "center",
        margin         := "0px 0px 14px 0px",
        (onBackToStorefront match
          case Some(goBack) =>
            Button(t("adm-back-to-storefront"))(_.small, _.icon := Icon.ArrowLeft, onClick.run(goBack()))
          case None => div()
        ),
        div(
          cls := "mp-row-sm",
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
              margin        := "0px",
              fontSize      := "21px",
              fontWeight    := ("800"),
              letterSpacing := "-0.3px",
              color         := ink,
              state.i18n.t("adm-login-title")
            ),
            span(cls := "mp-small", state.i18n.t("brand-name"))
          )
        ),
        p(cls := "mp-muted", margin := "0px", state.i18n.t("adm-login-subtitle")), // Error Banner
        session.error.render {
          case Some(key) =>
            div(
              role := "alert",
              t(key).render(text => alertBanner(BadgeTone.Rose, span(t("adm-login-failed")), List(text)))
            )
          case None => UI.empty
        },
        FormLayout.form(session.submit)(
          TextField(email, t("adm-login-email"))(_.email, _.required, autoComplete := "username"),
          PasswordField(password, t("adm-login-password"))(_.required),
          Button(t("adm-login-submit"))(
            _.primary,
            _.large,
            _.fullWidth,
            _.submit,
            _.icon := Icon.Lock,
            _.busy <-- form.busy
          )
        ),
        hr(cls := "mp-divider"), // Quick-fill Demo Staff
        div(
          cls := "mp-stack-sm",
          div(fontSize := "13px", fontWeight := ("700"), color := ink, state.i18n.t("adm-login-demo-title")),
          div(cls      := "mp-small", state.i18n.t("adm-login-demo-hint")),
          div(
            cls := "mp-stack-sm",
            demoStaff.map { staff =>
              button(
                cls       := "mp-option-card",
                flexBasis := "auto",
                width     := "100%",
                padding   := "10px 12px",
                onClick.run(session.fill(staff.email)),
                div(
                  flexDirection.row,
                  alignItems := "flex-start",
                  gap        := "12px",
                  width      := "100%",
                  Controls.avatar(staff.label),
                  div(
                    flexDirection.column,
                    gap      := "3px",
                    flexGrow := "1",
                    minWidth := "0px",
                    div(
                      cls      := "mp-row-between",
                      width    := "100%",
                      flexWrap := "wrap",
                      gap      := "6px",
                      span(fontWeight := ("700"), fontSize := "13px", color := ink, staff.label),
                      div(
                        flexDirection.row,
                        gap      := "4px",
                        flexWrap := "wrap",
                        staff.roles.map(r => badge(r, staff.tone))
                      )
                    ),
                    span(cls      := "mp-small", staff.email),
                    span(fontSize := "12px", color := inkSecondary, state.i18n.t(staff.roleKey))
                  )
                )
              )
            }
          )
        )
      )
    )

  private def errorKey(result: Either[Throwable, Either[BackofficeError, Any]]): Option[String] = result match
    case Right(Right(_))                                     => None
    case Right(Left(BackofficeError.IdentityFailure(error))) =>
      error match
        case IdentityError.InvalidCredentials | IdentityError.AccountNotFound(_) => Some("adm-login-error-credentials")
        case IdentityError.AccountNotActive(_)                                   => Some("adm-login-error-inactive")
        case _                                                                   => Some("adm-login-error-other")
    case Right(Left(BackofficeError.NotAnEmployeeSession)) => Some("adm-login-error-not-staff")
    case _                                                 => Some("adm-login-error-other")
end AdminLoginView
