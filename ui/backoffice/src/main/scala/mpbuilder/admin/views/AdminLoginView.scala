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
import mpbuilder.ui.shared.i18n.Languages
import mpbuilder.ui.kit.components.{
  Alert,
  Avatar,
  Badge,
  Button,
  Controls,
  FormLayout,
  Icons,
  PasswordField,
  RadioGroup,
  TextField,
  Tone
}
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.shared.form.DomainRules
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Staff Backoffice login screen with quick-fill demo staff cards for Admin, Manager, and Prepress roles. */
object AdminLoginView:

  private final case class DemoStaff(
      label: String,
      email: String,
      roles: List[String],
      roleKey: String,
      tone: Tone
  )

  private val demoStaff: List[DemoStaff] = List(
    DemoStaff(
      "Admin Operator",
      "admin@printshop.cz",
      List("Admin", "Manager", "Operator"),
      "adm-login-role-admin",
      Tone.Info
    ),
    DemoStaff(
      "Operations Manager",
      "manager@printshop.cz",
      List("Manager", "Operator"),
      "adm-login-role-manager",
      Tone.Success
    ),
    DemoStaff(
      "Prepress Specialist",
      "prepress@printshop.cz",
      List("Prepress"),
      "adm-login-role-prepress",
      Tone.Warning
    )
  )

  private val demoPassword = "staff1234"

  final private[admin] class Session(state: BackofficeState):
    val email    = FormField.text("adm-login-email", DomainRules.email, "admin@printshop.cz")
    val password = FormField.text("adm-login-password", DomainRules.nonEmpty, demoPassword)
    val form     = Form(email, password)

    /** Text key of what stopped the last sign-in. */
    val error: Ref[Option[String]] = Ref.make(None)

    def submit: IO[Unit] =
      error.set(None) *> form.submit((email.valid, password.valid).tupled)((e, p) =>
        state.login(e, p).value.attempt.flatMap(result => error.set(errorKey(result)))
      )

    def fill(staffEmail: String): IO[Unit] =
      email.load(staffEmail) *> password.load(demoPassword) *> error.set(None)

    /** The demo account the fields are filled with. */
    private[AdminLoginView] val demo: FieldPort[Option[DemoStaff]] = FieldPort.of(
      "adm-login-demo",
      email.raw
        .combineLatest(password.raw)
        .mapDistinct((e, p) => demoStaff.find(_.email == e && p == demoPassword))
    )(_.traverse_(staff => fill(staff.email)))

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
          Controls.languageSwitch("login-lang", state.i18n, Languages.switchOptions)(state.setLanguage),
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
              t(key).render(text => Alert(Tone.Danger, t("adm-login-failed"))(_.text := text))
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
        RadioGroup.optional(session.demo, t("adm-login-demo-title"))(demoStaff, _.label)(
          _.cards(1),
          _.help <-- t("adm-login-demo-hint"),
          _.leading(staff => Avatar(staff.label)()),
          _.describe(staff => t(staff.roleKey).map(role => s"${staff.email} · $role")),
          _.trailing(staff =>
            div(cls := "mp-login-roles", staff.roles.map(role => Badge(role)(_.small, _.tone := staff.tone)))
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
