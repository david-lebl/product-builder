package mpbuilder.ui.storefront

import cats.data.EitherT
import cats.effect.IO
import cats.syntax.all.*
import mpbuilder.identity.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.ui.shared.form.DomainRules

/** State of the sign-in dialog: by a one-time code (sent for an e-mail, IČO or DIČ) or by a password. */
final class SignInSession(state: StorefrontState):
  import SignInSession.*

  val tab: Ref[Tab] = Ref.make(Tab.Otp)

  /** An error no field explains. */
  val alert: Ref[Option[FieldIssue]] = Ref.make(None)

  // By code: first what identifies the customer, then the code that was sent.
  val idKind: Ref[IdKind]                            = Ref.make(IdKind.Email)
  val identifier: FormField[String, LoginIdentifier] =
    FormField.dynamic("auth-identifier", IdKind.Email.example, idKind.map(identifierRule))
  val requestForm: Form = Form(identifier)

  /** The code sent last; the dialog asks for it. */
  val challenge: Ref[Option[OtpChallengeView]] = Ref.make(None)

  /** Demo only: the sent code, shown in the dialog. */
  val demoCode: Ref[Option[OtpCode]]   = Ref.make(None)
  val code: FormField[String, OtpCode] = FormField.text("auth-code", codeRule)
  val verifyForm: Form                 = Form(code)

  // By password
  val email: FormField[String, EmailAddress] = FormField.text("auth-email", DomainRules.email, IdKind.Email.example)
  val password: FormField[String, NonEmptyString] =
    FormField.text("auth-password", DomainRules.of(NonEmptyString(_), FieldIssue.Required), DemoPassword)
  val passwordForm: Form = Form(email, password)

  def showTab(next: Tab): IO[Unit] = tab.set(next) *> alert.set(None)

  def chooseIdKind(kind: IdKind): IO[Unit] =
    idKind.set(kind) *> identifier.load(kind.example) *> alert.set(None)

  /** Back from the code to the identifier. */
  def changeIdentifier: IO[Unit] =
    challenge.set(None) *> demoCode.set(None) *> verifyForm.reset *> alert.set(None)

  def close: IO[Unit] =
    changeIdentifier *> requestForm.reset *> passwordForm.reset *> state.authModalOpen.set(false)

  def fillDemoAccount(account: DemoAccount): IO[Unit] =
    email.load(account.email) *> password.load(DemoPassword) *>
      idKind.set(IdKind.Email) *> identifier.load(account.email) *> changeIdentifier

  def requestCode: IO[Unit] =
    alert.set(None) *> requestForm.submit(identifier.valid) { id =>
      state.i18n.currentLanguage.flatMap(state.client.requestCustomerOtp(id, _).value.attempt).flatMap {
        case Right(Right(sent)) =>
          state.demoOtpCode(sent.challengeId).flatMap(demoCode.set) *> challenge.set(Some(sent))
        case Right(Left(err)) => report(err, identifier, ServerIssues.identifier)
        case Left(_)          => alert.set(Some(Unexpected))
      }
    }

  def verifyCode: IO[Unit] =
    val command =
      for
        typed <- code.valid
        sent  <- EitherT.liftF(challenge.get)
        id    <- sent match
          case Some(c) => EitherT.pure[IO, FormInvalid](c.challengeId)
          case None    => code.reject(FieldIssue.App("auth-error-code-expired"))
      yield (id, typed)
    alert.set(None) *> verifyForm.submit(command) { (id, typed) =>
      signIn(state.client.verifyOtp(_, id, typed), code, ServerIssues.otpCode)
    }

  def signInWithPassword: IO[Unit] =
    alert.set(None) *> passwordForm.submit((email.valid, password.valid).tupled) { (address, secret) =>
      signIn(state.client.loginWithPassword(_, address, secret), password, _ => None)
    }

  private def signIn(
      attempt: SessionToken => EitherT[IO, StorefrontError, SignedIn],
      field: FormField[?, ?],
      issueOf: StorefrontError => Option[FieldIssue]
  ): IO[Unit] =
    state.sessionToken.flatMap(attempt(_).value.attempt).flatMap {
      case Right(Right(signedIn)) => state.completeAuth(signedIn) *> close
      case Right(Left(err))       => report(err, field, issueOf)
      case Left(_)                => alert.set(Some(Unexpected))
    }

  private def report(
      err: StorefrontError,
      field: FormField[?, ?],
      issueOf: StorefrontError => Option[FieldIssue]
  ): IO[Unit] =
    issueOf(err).fold(alert.set(Some(ServerIssues.general(err))))(field.fail)
end SignInSession

object SignInSession:

  enum Tab(val labelKey: String) derives CanEqual:
    case Otp      extends Tab("auth-tab-otp")
    case Password extends Tab("auth-tab-password")

  /** What the customer asks for a code with. `example` is the demo company's, filled in when the kind is chosen. */
  enum IdKind(val labelKey: String, val example: String) derives CanEqual:
    case Email extends IdKind("auth-id-email", "jan@printshoppro.cz")
    case Ico   extends IdKind("auth-id-ico", "12345601")
    case Dic   extends IdKind("auth-id-dic", "CZ12345601")

  final case class DemoAccount(label: String, tier: String, email: String)

  val demoAccounts: List[DemoAccount] = List(
    DemoAccount("Print Shop Pro", "Gold · Net-14", "jan@printshoppro.cz"),
    DemoAccount("MegaCorp", "Platinum · Custom", "petr@megacorp.cz"),
    DemoAccount("Graphic Design Co.", "Silver", "marie@graphicdesign.cz"),
    DemoAccount("Local Print", "Standard", "eva@localprint.cz")
  )

  private val DemoPassword = "demo1234"

  private val Unexpected = FieldIssue.App("auth-error-unexpected")

  private def identifierRule(kind: IdKind): Rule[String, LoginIdentifier] = kind match
    case IdKind.Email => DomainRules.email.to(e => Right(LoginIdentifier.Email(e)))
    case IdKind.Ico   => DomainRules.nonEmpty.to(id => Right(LoginIdentifier.CompanyRegNo(id)))
    case IdKind.Dic   => DomainRules.nonEmpty.to(id => Right(LoginIdentifier.VatId(id)))

  private val codeRule: Rule[String, OtpCode] =
    Rule.required.to(DomainRules.of(OtpCode(_), FieldIssue.App("auth-error-code-format")))
end SignInSession
