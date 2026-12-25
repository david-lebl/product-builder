package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.{Button as _, *, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.identity.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.{Field, FieldIssue, Form, Rule}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.shared.form.DomainRules

/** Responsive Authentication Modal supporting Passwordless OTP (Email / IČO / DIČ + Demo Inbox) and Password login. */
object AuthModal:

  private enum AuthTab derives CanEqual:
    case Otp, Password

  private enum IdKind(val labelKey: String, val demoValue: String) derives CanEqual:
    case Email extends IdKind("auth-id-email", "jan@printshoppro.cz")
    case Ico   extends IdKind("auth-id-ico", "12345601")
    case Dic   extends IdKind("auth-id-dic", "CZ12345601")

  /** The screens of the modal. */
  private enum Step derives CanEqual:
    case Identify, EnterCode, Password

  private final case class DemoAccount(label: String, tier: String, email: String)

  private val demoAccounts: List[DemoAccount] = List(
    DemoAccount("Print Shop Pro", "Gold · Net-14", "jan@printshoppro.cz"),
    DemoAccount("MegaCorp", "Platinum · Custom", "petr@megacorp.cz"),
    DemoAccount("Graphic Design Co.", "Silver", "marie@graphicdesign.cz"),
    DemoAccount("Local Print", "Standard", "eva@localprint.cz")
  )

  private val DemoPassword = "demo1234"

  private final class SignInForm(state: StorefrontState):

    val tab: VarRef[AuthTab]                        = VarRef(AuthTab.Otp)
    val idKind: VarRef[IdKind]                      = VarRef(IdKind.Email)
    val challenge: VarRef[Option[OtpChallengeView]] = VarRef(None)

    /** Demo only: the code that was "sent". */
    val demoCode: VarRef[Option[OtpCode]] = VarRef(None)

    val step: Signal[Step] = tab.signal
      .combineWithFn(challenge.signal)((tab, sent) =>
        tab match
          case AuthTab.Password => Step.Password
          case AuthTab.Otp      => if sent.isDefined then Step.EnterCode else Step.Identify
      )
      .distinct

    val identifier: Field[String, LoginIdentifier] =
      Field.dynamic("auth-identifier", VarRef(IdKind.Email.demoValue), idKind.map(SignInForm.identifierRule))
    val code: Field[String, OtpCode] =
      Field(
        "auth-otp-code",
        "",
        Rule.required.andThen(Rule.fromValidation(OtpCode(_), FieldIssue.App("auth-err-code-format")))
      )
    val email: Field[String, EmailAddress]      = Field("auth-email", IdKind.Email.demoValue, DomainRules.email)
    val password: Field[String, NonEmptyString] = Field("auth-password", DemoPassword, DomainRules.nonEmpty)

    val identify: Form      = Form(identifier)
    val verify: Form        = Form(code)
    val passwordLogin: Form = Form(email, password)

    def close: UIO[Unit] = startOver *> state.authModalOpen.set(false)

    /** Back to the first step of either tab; what was typed stays, its issues don't. */
    def startOver: UIO[Unit] =
      challenge.set(None) *> demoCode.set(None) *> code.reset("") *>
        ZIO.foreachDiscard(Seq(identifier, email, password))(field => field.raw.get.flatMap(field.reset(_)))

    def openTab(next: AuthTab): UIO[Unit] = tab.set(next)

    def pickIdKind(kind: IdKind): UIO[Unit] = idKind.set(kind) *> identifier.reset(kind.demoValue)

    def useDemoAccount(account: DemoAccount): UIO[Unit] =
      startOver *> email.reset(account.email) *> password.reset(DemoPassword) *>
        idKind.set(IdKind.Email) *> identifier.reset(account.email)

    def requestCode: UIO[Unit] = identify.submit(identifier.result) { id =>
      state.i18n.currentLanguage.flatMap(state.client.requestCustomerOtp(id, _).either).flatMap {
        case Right(sent) =>
          state.demoOtpCode(sent.challengeId).flatMap(demoCode.set) *>
            code.reset("") *> challenge.set(Some(sent)) *> code.focus
        case Left(error) => identifier.reject(StorefrontIssues.of(error))
      }
    }

    def verifyCode: UIO[Unit] = verify.submit(code.result) { entered =>
      ZIO.foreachDiscard(challenge.now()) { sent =>
        state.sessionToken.flatMap(state.client.verifyOtp(_, sent.challengeId, entered).either).flatMap {
          case Right(signedIn) => startOver *> state.completeAuth(signedIn)
          case Left(error)     => code.reject(StorefrontIssues.of(error)) *> code.focus
        }
      }
    }

    def signIn: UIO[Unit] = passwordLogin.submit(
      for
        mail   <- email.result
        secret <- password.result
      yield (mail, secret)
    ) { (mail, secret) =>
      state.sessionToken.flatMap(state.client.loginWithPassword(_, mail, secret).either).flatMap {
        case Right(signedIn) => state.completeAuth(signedIn)
        case Left(error)     => passwordLogin.reject(StorefrontIssues.of(error))
      }
    }

  private object SignInForm:
    def identifierRule(kind: IdKind): Rule[String, LoginIdentifier] = kind match
      case IdKind.Email => DomainRules.email.map(LoginIdentifier.Email.apply)
      case IdKind.Ico   => DomainRules.nonEmpty.map(LoginIdentifier.CompanyRegNo.apply)
      case IdKind.Dic   => DomainRules.nonEmpty.map(LoginIdentifier.VatId.apply)

  def render(state: StorefrontState): Node =
    given AppI18n[Language] = state.i18n
    val form                = SignInForm(state)
    div(
      display.contents,
      child.maybe <-- state.authModalOpen.map(Option.when(_)(modal(state, form)))
    )

  private def modal(state: StorefrontState, form: SignInForm)(using AppI18n[Language]): HtmlElement =
    div(
      cls := "mp-modal-backdrop",
      div(
        cls                := "mp-modal",
        role               := "dialog",
        attr("aria-modal") := "true",
        aria.label <-- state.i18n.t("auth-title"),
        div(
          rowBetween,
          div(
            flexDirection.column,
            gap := "2px",
            h2(sectionTitle, margin := "0", child.text <-- state.i18n.t("auth-title")),
            p(smallText, margin     := "0", child.text <-- state.i18n.t("auth-subtitle"))
          ),
          Button.close(form.close).small.ui
        ),
        div(
          flexDirection.row,
          gap := "8px",
          tabPill(state, form, AuthTab.Otp, "auth-tab-otp"),
          tabPill(state, form, AuthTab.Password, "auth-tab-password")
        ),
        child <-- form.step.map({
          case Step.Identify  => identifyStep(state, form)
          case Step.EnterCode => codeStep(state, form)
          case Step.Password  => passwordStep(state, form)
        }),
        demoAccountPicker(state, form)
      )
    )

  private def pill(active: Signal[Boolean], onPick: => UIO[Unit])(content: Mod[HtmlElement]*): HtmlElement =
    button(
      typ := "button",
      cls <-- active.map(if _ then "mp-pill-active" else "mp-pill"),
      attr("aria-pressed") <-- active.map(_.toString),
      onClick.run(onPick),
      content
    )

  private def tabPill(state: StorefrontState, form: SignInForm, tab: AuthTab, labelKey: String): HtmlElement =
    pill(form.tab.map(_ == tab), form.openTab(tab))(
      flexGrow       := 1.0,
      justifyContent := "center",
      child.text <-- state.i18n.t(labelKey)
    )

  private def identifyStep(state: StorefrontState, form: SignInForm)(using AppI18n[Language]): HtmlElement =
    FormLayout.form(form.requestCode)(
      FormLayout.issue(form.identify.issue),
      div(
        flexDirection.column,
        gap := "6px",
        span(labelStyle, child.text <-- state.i18n.t("auth-id-type")),
        div(
          flexDirection.row,
          flexWrap := "wrap",
          gap      := "6px",
          role     := "group",
          aria.label <-- state.i18n.t("auth-id-type"),
          IdKind.values.toSeq.map(kind =>
            pill(form.idKind.map(_ == kind), form.pickIdKind(kind))(child.text <-- state.i18n.t(kind.labelKey))
          )
        )
      ),
      TextField(form.identifier)
        .ariaLabel(form.idKind.signal.flatMapSwitch(kind => state.i18n.t(kind.labelKey)))
        .placeholder(state.i18n.t("auth-id-placeholder"))
        .autoComplete("username")
        .ui,
      Button.submit(state.i18n.t("auth-send-otp")).primary.large.fullWidth.loading(form.identify.busy).ui
    )

  private def codeStep(state: StorefrontState, form: SignInForm)(using AppI18n[Language]): HtmlElement =
    FormLayout.form(form.verifyCode)(
      FormLayout.issue(form.verify.issue),
      div(
        padding         := "12px",
        borderRadius    := "10px",
        backgroundColor := brandSoft,
        color           := brandDark,
        fontSize        := "13px",
        child.text <-- state.i18n
          .t("auth-otp-sent", Map("dest" -> form.challenge.map(_.fold("")(_.maskedDestination))))
      ),
      child.maybe <-- form.demoCode.map(_.map(demoInbox(state, form, _))),
      TextField(form.code)
        .label(state.i18n.t("auth-otp-code"))
        .required
        .placeholder("123456")
        .inputFilter(InputFilter.Digits)
        .autoComplete("one-time-code")
        .ui,
      div(
        flexDirection.row,
        gap := "8px",
        Button(state.i18n.t("auth-otp-back"), form.startOver).ui,
        Button
          .submit(state.i18n.t("auth-otp-verify"))
          .primary
          .loading(form.verify.busy)
          .mods(flexGrow := 1.0)
          .ui
      )
    )

  private def demoInbox(state: StorefrontState, form: SignInForm, code: OtpCode): HtmlElement =
    div(
      flexDirection.row,
      justifyContent  := "space-between",
      alignItems      := "center",
      gap             := "10px",
      padding         := "10px 12px",
      borderRadius    := "10px",
      backgroundColor := emeraldSoft,
      border          := s"1px solid ${emeraldBorder}",
      div(
        flexDirection.column,
        gap := "2px",
        span(
          fontSize   := "11px",
          fontWeight := "700",
          color      := emeraldInk,
          child.text <-- state.i18n.t("auth-otp-demo-title")
        ),
        span(
          fontSize   := "14px",
          fontWeight := "800",
          color      := ink,
          child.text <-- state.i18n.t("auth-otp-demo-hint", Map("code" -> code.value))
        )
      ),
      Button(state.i18n.t("auth-otp-demo-fill"), form.code.set(code.value)).small.ui
    )

  private def passwordStep(state: StorefrontState, form: SignInForm)(using AppI18n[Language]): HtmlElement =
    FormLayout.form(form.signIn)(
      FormLayout.issue(form.passwordLogin.issue),
      TextField
        .email(form.email)
        .label(state.i18n.t("auth-email-label"))
        .required
        .placeholder("jan@printshoppro.cz")
        .autoComplete("username")
        .ui,
      TextField.password(form.password).label(state.i18n.t("auth-password-label")).required.placeholder("••••••••").ui,
      Button.submit(state.i18n.t("auth-submit-password")).primary.large.fullWidth.loading(form.passwordLogin.busy).ui
    )

  private def demoAccountPicker(state: StorefrontState, form: SignInForm): HtmlElement =
    div(
      flexDirection.column,
      gap       := "8px",
      padding   := "12px 0 0 0",
      borderTop := s"1px solid ${Palette.edge}",
      span(smallText, fontWeight := "700", child.text <-- state.i18n.t("auth-demo-accounts")),
      div(
        cls := "mp-option-grid",
        demoAccounts.map { account =>
          button(
            typ       := "button",
            cls       := "mp-option-card",
            padding   := "8px 10px",
            flexBasis := "200px",
            onClick.run(form.useDemoAccount(account)),
            div(
              rowBetween,
              span(fontWeight := "700", fontSize := "12px", color := ink, account.label),
              badge(account.tier, BadgeTone.Brand)
            ),
            span(smallText, account.email)
          )
        }
      )
    )
