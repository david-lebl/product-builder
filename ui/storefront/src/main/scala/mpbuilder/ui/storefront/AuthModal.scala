package mpbuilder.ui.storefront

import kyo.*
import kyo.UI.*
import kyo.Style.{Prop as _, *}
import mpbuilder.identity.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.SignalOps.prompt
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.shared.form.DomainRules

/** State of the sign-in dialog: by a one-time code (sent for an e-mail, IČO or DIČ) or by a password. */
final class SignInSession private (
    state: StorefrontState,
    val tab: SignalRef[SignInSession.Tab],
    val idKind: SignalRef[SignInSession.IdKind],
    val identifier: FormField[String, LoginIdentifier],
    /** Asks for a code. */
    val requestForm: Form,
    /** The code sent last; the dialog asks for it. */
    val challenge: SignalRef[Option[OtpChallengeView]],
    /** Demo only: the sent code, shown in the dialog. */
    val demoCode: SignalRef[Option[OtpCode]],
    val code: FormField[String, OtpCode],
    val verifyForm: Form,
    val email: FormField[String, EmailAddress],
    val password: FormField[String, NonEmptyString],
    val passwordForm: Form,
    /** An error no field explains. */
    val alert: SignalRef[Option[FieldIssue]]
):
  import SignInSession.*

  def showTab(next: Tab): Unit < Sync = tab.set(next).andThen(alert.set(None))

  def chooseIdKind(kind: IdKind): Unit < Sync =
    idKind.set(kind).andThen(identifier.load(kind.example)).andThen(alert.set(None))

  /** Back from the code to the identifier. */
  def changeIdentifier: Unit < Sync =
    for
      _ <- challenge.set(None)
      _ <- demoCode.set(None)
      _ <- verifyForm.reset
      _ <- alert.set(None)
    yield ()

  def close: Unit < Sync =
    for
      _ <- changeIdentifier
      _ <- requestForm.reset
      _ <- passwordForm.reset
      _ <- state.authModalOpen.set(false)
    yield ()

  def fillDemoAccount(account: DemoAccount): Unit < Sync =
    for
      _ <- email.load(account.email)
      _ <- password.load(DemoPassword)
      _ <- idKind.set(IdKind.Email)
      _ <- identifier.load(account.email)
      _ <- changeIdentifier
    yield ()

  def requestCode: Unit < Async =
    alert
      .set(None)
      .andThen(requestForm.submit(identifier.valid) { id =>
        state.i18n.currentLanguage
          .map(lang => Abort.run[StorefrontError](state.client.requestCustomerOtp(id, lang)))
          .map {
            case Result.Success(sent) =>
              state.demoOtpCode(sent.challengeId).map(demoCode.set).andThen(challenge.set(Some(sent)))
            case Result.Failure(err) => report(err, identifier, ServerIssues.identifier)
            case Result.Panic(_)     => alert.set(Some(Unexpected))
          }
      })

  def verifyCode: Unit < Async =
    val command =
      for
        typed <- code.valid
        sent  <- challenge.get
        id    <- sent match
          case Some(c) => c.challengeId: OtpChallengeId < (Sync & Abort[FormInvalid])
          case None    => code.reject(FieldIssue.App("auth-error-code-expired"))
      yield (id, typed)
    alert
      .set(None)
      .andThen(verifyForm.submit(command) { (id, typed) =>
        signIn(state.client.verifyOtp(_, id, typed), code, ServerIssues.otpCode)
      })

  def signInWithPassword: Unit < Async =
    val command = for e <- email.valid; p <- password.valid yield (e, p)
    alert
      .set(None)
      .andThen(passwordForm.submit(command) { (e, p) =>
        signIn(state.client.loginWithPassword(_, e, p), password, _ => None)
      })

  private def signIn(
      attempt: SessionToken => SignedIn < (Async & Abort[StorefrontError]),
      field: FormField[?, ?],
      issueOf: StorefrontError => Option[FieldIssue]
  ): Unit < Async =
    state.sessionToken.map(token => Abort.run[StorefrontError](attempt(token))).map {
      case Result.Success(signedIn) => state.completeAuth(signedIn).andThen(close)
      case Result.Failure(err)      => report(err, field, issueOf)
      case Result.Panic(_)          => alert.set(Some(Unexpected))
    }

  private def report(
      err: StorefrontError,
      field: FormField[?, ?],
      issueOf: StorefrontError => Option[FieldIssue]
  ): Unit < Sync =
    issueOf(err).fold(alert.set(Some(ServerIssues.general(err))))(field.fail)
end SignInSession

object SignInSession:

  enum Tab derives CanEqual:
    case Otp, Password

  /** What the customer asks for a code with. `example` is the demo company's, filled in when the kind is chosen. */
  enum IdKind(val labelKey: String, val example: String) derives CanEqual:
    case Email extends IdKind("auth-id-email", "jan@printshoppro.cz")
    case Ico   extends IdKind("auth-id-ico", "12345601")
    case Dic   extends IdKind("auth-id-dic", "CZ12345601")

  final case class DemoAccount(label: String, tier: String, email: String)

  val DemoPassword = "demo1234"

  val demoAccounts: List[DemoAccount] = List(
    DemoAccount("Print Shop Pro", "Gold · Net-14", "jan@printshoppro.cz"),
    DemoAccount("MegaCorp", "Platinum · Custom", "petr@megacorp.cz"),
    DemoAccount("Graphic Design Co.", "Silver", "marie@graphicdesign.cz"),
    DemoAccount("Local Print", "Standard", "eva@localprint.cz")
  )

  private val Unexpected = FieldIssue.App("auth-error-unexpected")

  private def identifierRule(kind: IdKind): Rule[String, LoginIdentifier] = kind match
    case IdKind.Email => DomainRules.email.to(e => Result.succeed(LoginIdentifier.Email(e)))
    case IdKind.Ico   => DomainRules.nonEmpty.to(id => Result.succeed(LoginIdentifier.CompanyRegNo(id)))
    case IdKind.Dic   => DomainRules.nonEmpty.to(id => Result.succeed(LoginIdentifier.VatId(id)))

  private val codeRule: Rule[String, OtpCode] =
    Rule.required.to(DomainRules.of(OtpCode(_), FieldIssue.App("auth-error-code-format")))

  def init(state: StorefrontState): SignInSession < Sync =
    for
      tab         <- Signal.initRef(Tab.Otp)
      idKind      <- Signal.initRef(IdKind.Email)
      identifier  <- FormField.dynamic("auth-identifier", IdKind.Email.example, idKind.map(identifierRule))
      requestForm <- Form.init(state.loaders)(identifier)
      challenge   <- Signal.initRef[Option[OtpChallengeView]](None)
      demoCode    <- Signal.initRef[Option[OtpCode]](None)
      code        <- FormField.text("auth-code", codeRule)
      verifyForm  <- Form.init(state.loaders)(code)
      email       <- FormField.text("auth-email", DomainRules.email, demoAccounts.head.email)
      password <- FormField.text("auth-password", DomainRules.of(NonEmptyString(_), FieldIssue.Required), DemoPassword)
      passwordForm <- Form.init(state.loaders)(email, password)
      alert        <- Signal.initRef[Option[FieldIssue]](None)
    yield new SignInSession(
      state,
      tab,
      idKind,
      identifier,
      requestForm,
      challenge,
      demoCode,
      code,
      verifyForm,
      email,
      password,
      passwordForm,
      alert
    )
end SignInSession

/** The sign-in dialog of an [[SignInSession]], with the demo inbox and demo accounts. */
object AuthModal:
  import SignInSession.*

  def render(state: StorefrontState, session: SignInSession): UI =
    given i18n: AppI18n[Language] = state.i18n
    UI.when(state.authModalOpen)(
      div.cssClass("mp-modal-backdrop")(
        div.cssClass("mp-modal")(
          div.style(rowBetween)(
            div.style(Style.column.gap(2.px))(
              h2(i18n.t("auth-title")).style(sectionTitle.margin(0.px)),
              p(i18n.t("auth-subtitle")).style(smallText.margin(0.px))
            ),
            IconButton(Icon.Close, i18n.t("action-close")).small.onClick(session.close).ui
          ),
          div.style(Style.column.gap(16.px))(
            tabs(session),
            session.alert.render {
              case Some(issue) => div.role("alert")(alertBanner(BadgeTone.Rose, span(FieldIssue.text(issue)), Nil)): UI
              case None        => UI.empty: UI
            },
            session.tab.combineLatest(session.challenge).prompt.render {
              case (Tab.Password, _)     => passwordForm(session): UI
              case (Tab.Otp, None)       => requestForm(session): UI
              case (Tab.Otp, Some(sent)) => verifyForm(session, sent): UI
            },
            demoAccountCards(session)
          )
        )
      )
    )

  private def tabs(session: SignInSession)(using i18n: AppI18n[Language]): UI =
    session.tab.render { current =>
      def tab(value: Tab, key: String): UI =
        button
          .cssClass(if value == current then "mp-pill-active" else "mp-pill")
          .style(Style.flexGrow(1.0).justify(Justification.center))
          .onClick(session.showTab(value))(i18n.t(key))
      div.style(Style.row.gap(8.px))(tab(Tab.Otp, "auth-tab-otp"), tab(Tab.Password, "auth-tab-password"))
    }

  private def requestForm(session: SignInSession)(using i18n: AppI18n[Language]): UI =
    div.style(Style.column.gap(12.px))(
      // Outside the form: these are plain buttons, which would submit it.
      div.style(Style.column.gap(6.px))(
        span(i18n.t("auth-id-type")).style(labelStyle),
        session.idKind.render { current =>
          div.style(Style.row.flexWrap(FlexWrap.wrap).gap(6.px))(
            IdKind.values.toSeq.map { kind =>
              button
                .cssClass(if kind == current then "mp-pill-active" else "mp-pill")
                .onClick(session.chooseIdKind(kind))(i18n.t(kind.labelKey))
            }*
          )
        }
      ),
      FormLayout.form(session.requestCode)(
        TextField(session.identifier, session.idKind.switchMap(kind => i18n.t(kind.labelKey))).required
          .placeholder(session.idKind.map(_.example))
          .autocomplete("username")
          .ui,
        Button(i18n.t("auth-send-otp")).primary.large.fullWidth.submit.busy(session.requestForm.busy).ui
      )
    )

  private def verifyForm(session: SignInSession, sent: OtpChallengeView)(using i18n: AppI18n[Language]): UI =
    div.style(Style.column.gap(12.px))(
      div.style(Style.padding(12.px).rounded(10.px).bg(brandSoft).color(brandDark).fontSize(13.px))(
        i18n.t("auth-otp-sent", Dict("dest" -> sent.maskedDestination))
      ),
      session.demoCode.render {
        case Some(code) => demoInbox(session, code): UI
        case None       => UI.empty: UI
      },
      FormLayout.form(session.verifyCode)(
        TextField(session.code, i18n.t("auth-otp-code")).required
          .mask("999999")
          .placeholder("123456")
          .autocomplete("one-time-code")
          .autoFocus
          .ui,
        FormLayout.actions(
          Button(i18n.t("auth-otp-verify")).primary.submit
            .busy(session.verifyForm.busy)
            .layout("mp-grow")
            .ui,
          Button(i18n.t("auth-otp-back")).onClick(session.changeIdentifier).ui
        )
      )
    )

  /** Shows the code of the static demo, which sends no messages. */
  private def demoInbox(session: SignInSession, code: OtpCode)(using i18n: AppI18n[Language]): UI =
    div.style(
      Style.row
        .justify(Justification.spaceBetween)
        .align(Alignment.center)
        .gap(10.px)
        .padding(10.px, 12.px)
        .rounded(10.px)
        .bg(emeraldSoft)
        .border(1.px, emeraldBorder)
    )(
      div.style(Style.column.gap(2.px))(
        span(i18n.t("auth-otp-demo-title"))
          .style(Style.fontSize(11.px).fontWeight(FontWeight.w700).color(emeraldInk)),
        span(i18n.t("auth-otp-demo-hint", Dict("code" -> code.value)))
          .style(Style.fontSize(14.px).fontWeight(FontWeight.w800).color(ink))
      ),
      Button(i18n.t("auth-otp-demo-fill")).small.onClick(session.code.edit(code.value)).ui
    )

  private def passwordForm(session: SignInSession)(using i18n: AppI18n[Language]): UI =
    FormLayout.form(session.signInWithPassword)(
      TextField(session.email, i18n.t("auth-email-label")).email.required
        .placeholder(IdKind.Email.example)
        .autocomplete("email")
        .ui,
      PasswordField(session.password, i18n.t("auth-password-label")).required.ui,
      Button(i18n.t("auth-submit-password")).primary.large.fullWidth.submit.busy(session.passwordForm.busy).ui
    )

  private def demoAccountCards(session: SignInSession)(using i18n: AppI18n[Language]): UI =
    div.style(Style.column.gap(8.px).padding(12.px, 0.px, 0.px, 0.px).borderTop(1.px, Palette.border))(
      span(i18n.t("auth-demo-accounts")).style(smallText.fontWeight(FontWeight.w700)),
      div.cssClass("mp-option-grid")(
        demoAccounts.map { acc =>
          button
            .cssClass("mp-option-card")
            .style(Style.padding(8.px, 10.px).flexBasis(200.px))
            .onClick(session.fillDemoAccount(acc))(
              div.style(rowBetween)(
                span(acc.label).style(Style.fontWeight(FontWeight.w700).fontSize(12.px).color(ink)),
                badge(acc.tier, BadgeTone.Brand)
              ),
              span(acc.email).style(smallText)
            )
        }*
      )
    )
end AuthModal
