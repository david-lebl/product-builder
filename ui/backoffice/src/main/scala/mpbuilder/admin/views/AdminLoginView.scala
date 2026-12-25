package mpbuilder.admin.views

import kyo.*
import kyo.UI.*
import kyo.Style.*
import mpbuilder.admin.form.AdminRules
import mpbuilder.admin.state.BackofficeState
import mpbuilder.backoffice.BackofficeError
import mpbuilder.identity.IdentityError
import mpbuilder.shared.{EmailAddress, Language, NonEmptyString}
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

  final private[admin] class Session private[AdminLoginView] (
      state: BackofficeState,
      val email: FormField[String, EmailAddress],
      val password: FormField[String, NonEmptyString],
      val form: Form,
      /** Text key of what stopped the last sign-in. */
      val error: SignalRef[Option[String]]
  ):
    def submit: Unit < Async =
      error
        .set(None)
        .andThen(form.submit(for e <- email.valid; p <- password.valid yield (e, p)) { (e, p) =>
          state.login(e, p).map(result => error.set(errorKey(result)))
        })

  private[admin] object Session:
    def init(state: BackofficeState): Session < Sync =
      for
        email    <- FormField.text("adm-login-email", DomainRules.email, "admin@printshop.cz")
        password <- FormField.text("adm-login-password", AdminRules.text, "staff1234")
        form     <- Form.init(state.loaders)(email, password)
        error    <- Signal.initRef[Option[String]](None)
      yield Session(state, email, password, form, error)

  def render(
      state: BackofficeState,
      onBackToStorefront: Option[() => Unit < Async] = None
  ): UI < Sync = Session.init(state).map(view(state, _, onBackToStorefront))

  private[admin] def view(
      state: BackofficeState,
      session: Session,
      onBackToStorefront: Option[() => Unit < Async] = None
  ): UI =
    import session.{email, form, password}
    given AppI18n[Language] = state.i18n
    val t                   = state.i18n.t(_: String)

    div.cssClass("mp-admin-login-shell")(
      // Top utility bar (Storefront link + EN/CS)
      div.style(
        Style.row
          .width(500.px)
          .maxWidth(100.pct)
          .justify(Justification.spaceBetween)
          .align(Alignment.center)
          .margin(0.px, 0.px, 14.px, 0.px)
      )(
        onBackToStorefront match
          case Some(goBack) =>
            Button(t("adm-back-to-storefront")).small.icon(Icon.ArrowLeft).onClick(goBack()).ui
          case None => div(),
        div.style(rowSm)(
          Controls.languageSwitch(state.i18n, Languages.switchOptions, l => state.setLanguage(l)),
          Controls.themeToggle(state.theme, state.i18n, outlined = true)
        )
      ),

      div.cssClass("mp-admin-login-card")(
        // Header
        div.style(Style.row.align(Alignment.center).gap(14.px))(
          div
            .cssClass("mp-logo-mark")
            .style(Style.width(46.px).height(46.px).rounded(14.px))(Icons(Icon.Printer, 24)),
          div.style(Style.column.gap(2.px))(
            h1(state.i18n.t("adm-login-title")).style(
              Style.margin(0.px).fontSize(21.px).fontWeight(FontWeight.w800).letterSpacing((-0.3).px).color(ink)
            ),
            span(state.i18n.t("brand-name")).style(smallText)
          )
        ),

        p(state.i18n.t("adm-login-subtitle")).style(mutedText.margin(0.px)),

        // Error Banner
        session.error.render {
          case Some(key) =>
            div.role("alert")(
              state.i18n
                .t(key)
                .render(text => alertBanner(BadgeTone.Rose, span(t("adm-login-failed")), List(text)))
            ): UI
          case None => UI.empty: UI
        },

        FormLayout.form(session.submit)(
          TextField(email, t("adm-login-email")).email.required.autocomplete("username").ui,
          PasswordField(password, t("adm-login-password")).required.ui,
          Button(t("adm-login-submit")).primary.large.fullWidth.submit.icon(Icon.Lock).busy(form.busy).ui
        ),

        hr.style(dividerStyle),

        // Quick-fill Demo Staff
        div.style(stackSm)(
          div.style(Style.fontSize(13.px).fontWeight(FontWeight.w700).color(ink))(
            state.i18n.t("adm-login-demo-title")
          ),
          div.style(smallText)(state.i18n.t("adm-login-demo-hint")),
          div.style(stackSm)(
            demoStaff.map { staff =>
              button
                .cssClass("mp-option-card")
                .style(Style.flexBasis(Length.Auto).width(100.pct).padding(10.px, 12.px))
                .onClick(
                  email
                    .load(staff.email)
                    .andThen(password.load("staff1234"))
                    .andThen(session.error.set(None))
                )(
                  div.style(Style.row.align(Alignment.start).gap(12.px).width(100.pct))(
                    Controls.avatar(staff.label),
                    div.style(Style.column.gap(3.px).flexGrow(1.0).minWidth(0.px))(
                      div.style(rowBetween.width(100.pct).flexWrap(FlexWrap.wrap).gap(6.px))(
                        span(staff.label).style(Style.fontWeight(FontWeight.w700).fontSize(13.px).color(ink)),
                        div.style(Style.row.gap(4.px).flexWrap(FlexWrap.wrap))(
                          staff.roles.map(r => badge(r, staff.tone))*
                        )
                      ),
                      span(staff.email).style(smallText),
                      span(state.i18n.t(staff.roleKey)).style(Style.fontSize(12.px).color(inkSecondary))
                    )
                  )
                )
            }*
          )
        )
      )
    )

  private def errorKey(result: Result[BackofficeError, Any]): Option[String] = result match
    case Result.Success(_)                                      => None
    case Result.Failure(BackofficeError.IdentityFailure(error)) =>
      error match
        case IdentityError.InvalidCredentials | IdentityError.AccountNotFound(_) => Some("adm-login-error-credentials")
        case IdentityError.AccountNotActive(_)                                   => Some("adm-login-error-inactive")
        case _                                                                   => Some("adm-login-error-other")
    case Result.Failure(BackofficeError.NotAnEmployeeSession) => Some("adm-login-error-not-staff")
    case _                                                    => Some("adm-login-error-other")
