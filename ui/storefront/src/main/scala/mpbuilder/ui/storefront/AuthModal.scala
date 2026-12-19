package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.identity.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.{EmailField, Icons, PasswordField, TextField}
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Responsive Authentication Modal supporting Passwordless OTP (Email / IČO / DIČ + Demo Inbox) and Password login. */
object AuthModal:

  private enum AuthTab:
    case Otp, Password

  private enum IdKind:
    case Email, Ico, Dic

  private final case class DemoAccount(
      label: String,
      tier: String,
      email: String,
      ico: Option[String],
      dic: Option[String]
  )

  private val demoAccounts: List[DemoAccount] = List(
    DemoAccount("Print Shop Pro", "Gold · Net-14", "jan@printshoppro.cz", Some("12345601"), Some("CZ12345601")),
    DemoAccount("MegaCorp", "Platinum · Custom", "petr@megacorp.cz", Some("11223341"), Some("CZ11223341")),
    DemoAccount("Graphic Design Co.", "Silver", "marie@graphicdesign.cz", Some("87654326"), Some("CZ87654326")),
    DemoAccount("Local Print", "Standard", "eva@localprint.cz", None, None)
  )

  def render(state: StorefrontState): Node = {
    val tabRef                   = VarRef[AuthTab](AuthTab.Otp)
    val idKindRef                = VarRef[IdKind](IdKind.Email)
    val idInputRef               = VarRef("jan@printshoppro.cz")
    val otpCodeRef               = VarRef("")
    val challengeRef             = VarRef[Option[OtpChallengeView]](None)
    val demoOtpRef               = VarRef[Option[OtpCode]](None)
    val emailRef                 = VarRef("jan@printshoppro.cz")
    val passwordRef              = VarRef("demo1234")
    val errorRef                 = VarRef[Option[String]](None)
    val busyRef                  = VarRef(false)
    def resetAndClose: UIO[Unit] =
      for
        _ <- errorRef.set(None)
        _ <- challengeRef.set(None)
        _ <- demoOtpRef.set(None)
        _ <- otpCodeRef.set("")
        _ <- state.authModalOpen.set(false)
      yield ()

    def requestOtp: UIO[Unit] =
      for
        _    <- errorRef.set(None)
        _    <- busyRef.set(true)
        kind <- idKindRef.get
        raw  <- idInputRef.get.map(_.trim)
        lang <- state.i18n.currentLanguage
        idEither: Either[String, LoginIdentifier] = kind match
          case IdKind.Email =>
            EmailAddress(raw).toEither.left.map(_.mkString(", ")).map(LoginIdentifier.Email.apply)
          case IdKind.Ico =>
            NonEmptyString(raw).toEither.left.map(_.mkString(", ")).map(LoginIdentifier.CompanyRegNo.apply)
          case IdKind.Dic =>
            NonEmptyString(raw).toEither.left.map(_.mkString(", ")).map(LoginIdentifier.VatId.apply)
        _ <- idEither match
          case Left(msg)    => errorRef.set(Some(msg))
          case Right(ident) =>
            (state.client.requestCustomerOtp(ident, lang)).either.flatMap {
              case Right(ch) =>
                for
                  _       <- challengeRef.set(Some(ch))
                  codeOpt <- state.demoOtpCode(ch.challengeId)
                  _       <- demoOtpRef.set(codeOpt)
                yield ()
              case Left(err) => errorRef.set(Some(err.message))
            }
        _ <- busyRef.set(false)
      yield ()

    def verifyOtp: UIO[Unit] =
      for
        _     <- errorRef.set(None)
        _     <- busyRef.set(true)
        chOpt <- challengeRef.get
        raw   <- otpCodeRef.get.map(_.trim)
        _     <- (chOpt, OtpCode(raw).toEither) match
          case (None, _)               => errorRef.set(Some("No active OTP challenge"))
          case (_, Left(errs))         => errorRef.set(Some(errs.mkString(", ")))
          case (Some(ch), Right(code)) =>
            (
              state.sessionToken
                .flatMap(t => state.client.verifyOtp(t, ch.challengeId, code))
              )
              .either
              .flatMap {
                case Right(res) =>
                  for
                    _ <- challengeRef.set(None)
                    _ <- demoOtpRef.set(None)
                    _ <- otpCodeRef.set("")
                    _ <- state.completeAuth(res)
                  yield ()
                case Left(err) => errorRef.set(Some(err.message))
              }
        _ <- busyRef.set(false)
      yield ()

    def loginPassword: UIO[Unit] =
      for
        _  <- errorRef.set(None)
        _  <- busyRef.set(true)
        em <- emailRef.get.map(_.trim)
        pw <- passwordRef.get
        _  <- (EmailAddress(em).toEither, NonEmptyString(pw).toEither) match
          case (Left(e), _)                => errorRef.set(Some(e.mkString(", ")))
          case (_, Left(e))                => errorRef.set(Some(e.mkString(", ")))
          case (Right(email), Right(pass)) =>
            (
              state.sessionToken
                .flatMap(t => state.client.loginWithPassword(t, email, pass))
              )
              .either
              .flatMap {
                case Right(res) => state.completeAuth(res)
                case Left(err)  => errorRef.set(Some(err.message))
              }
        _ <- busyRef.set(false)
      yield ()

    val viewState =
      tabRef
        .combineLatest(idKindRef)
        .combineLatest(challengeRef)
        .combineLatest(demoOtpRef)
        .combineLatest(errorRef)
        .combineLatest(busyRef)

    div(
      display.contents,
      child <-- state.authModalOpen.map(if _ then
        div(
          cls := "mp-modal-backdrop",
          div(
            cls := "mp-modal", // Modal header
            div(
              rowBetween,
              div(
                flexDirection.column,
                gap := "2px",
                h2(sectionTitle, margin := "0", child.text <-- state.i18n.t("auth-title")),
                p(smallText, margin     := "0", child.text <-- state.i18n.t("auth-subtitle"))
              ),
              button(
                cls        := "mp-icon-btn mp-icon-btn-sm",
                aria.label := "Close",
                onClick.run(resetAndClose),
                Icons(Icons.Icon.Close, 16)
              )
            ),

            child <-- viewState.map({ case (((((tab, idKind), chOpt), demoCodeOpt), errOpt), busy) =>
              div(
                flexDirection.column,
                gap := "16px", // Mode Tabs
                div(
                  flexDirection.row,
                  gap := "8px",
                  button(
                    cls            := (if tab == AuthTab.Otp then "mp-pill-active" else "mp-pill"),
                    flexGrow       := 1.0,
                    justifyContent := "center",
                    onClick.run(tabRef.set(AuthTab.Otp) *> errorRef.set(None)),
                    child.text <-- state.i18n.t("auth-tab-otp")
                  ),
                  button(
                    cls            := (if tab == AuthTab.Password then "mp-pill-active" else "mp-pill"),
                    flexGrow       := 1.0,
                    justifyContent := "center",
                    onClick.run(tabRef.set(AuthTab.Password) *> errorRef.set(None)),
                    child.text <-- state.i18n.t("auth-tab-password")
                  )
                ),

                // Error Banner
                errOpt
                  .map(msg => alertBanner(BadgeTone.Rose, span("Error"), List(msg)))
                  .getOrElse(emptyNode),

                tab match {
                  case AuthTab.Otp =>
                    chOpt match
                      case None =>
                        div(
                          flexDirection.column,
                          gap := "12px",
                          div(
                            flexDirection.column,
                            gap := "6px",
                            label(labelStyle, child.text <-- state.i18n.t("auth-id-type")),
                            div(
                              flexDirection.row,
                              flexWrap := "wrap",
                              gap      := "6px",
                              button(
                                cls := (if idKind == IdKind.Email then "mp-pill-active" else "mp-pill"),
                                onClick.run(idKindRef.set(IdKind.Email) *> idInputRef.set("jan@printshoppro.cz")),
                                child.text <-- state.i18n.t("auth-id-email")
                              ),
                              button(
                                cls := (if idKind == IdKind.Ico then "mp-pill-active" else "mp-pill"),
                                onClick.run(idKindRef.set(IdKind.Ico) *> idInputRef.set("12345601")),
                                child.text <-- state.i18n.t("auth-id-ico")
                              ),
                              button(
                                cls := (if idKind == IdKind.Dic then "mp-pill-active" else "mp-pill"),
                                onClick.run(idKindRef.set(IdKind.Dic) *> idInputRef.set("CZ12345601")),
                                child.text <-- state.i18n.t("auth-id-dic")
                              )
                            )
                          ),
                          TextField.of(
                            ref = idInputRef,
                            placeholder = Val("jan@printshoppro.cz / 12345601 / CZ12345601"),
                            leadingIcon = Some(idKind match
                              case IdKind.Email            => Icons.Icon.Mail
                              case IdKind.Ico | IdKind.Dic => Icons.Icon.User
                            ),
                            clearable = true,
                            onEnter = Some(requestOtp),
                            ariaLabel = Some(state.i18n.t("auth-id-type")),
                            locale = state.i18n.locale
                          ),
                          button(
                            cls      := "mp-btn mp-btn-primary mp-btn-lg",
                            disabled := busy,
                            onClick.run(requestOtp),
                            child.text <-- state.i18n.t("auth-send-otp")
                          )
                        )

                      case Some(ch) =>
                        div(
                          flexDirection.column,
                          gap := "12px",
                          div(
                            padding         := "12px",
                            borderRadius    := "10px",
                            backgroundColor := brandSoft,
                            color           := brandDark,
                            fontSize        := "13px",
                            child.text <-- state.i18n.t("auth-otp-sent", Map("dest" -> ch.maskedDestination))
                          ),
                          // Static Demo OTP Inbox box
                          demoCodeOpt match {
                            case Some(code) =>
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
                                button(
                                  cls := "mp-btn mp-btn-secondary mp-btn-sm",
                                  onClick.run(otpCodeRef.set(code.value)),
                                  child.text <-- state.i18n.t("auth-otp-demo-fill")
                                )
                              )
                            case None => emptyNode
                          },
                          TextField.of(
                            ref = otpCodeRef,
                            label = Some(span(child.text <-- state.i18n.t("auth-otp-code"))),
                            placeholder = Val("123456"),
                            required = true,
                            clearable = true,
                            autoComplete = Some("one-time-code"),
                            onEnter = Some(verifyOtp),
                            locale = state.i18n.locale,
                            inputMods = Seq(attr("inputmode") := "numeric")
                          ),
                          div(
                            flexDirection.row,
                            gap := "8px",
                            button(
                              cls := "mp-btn mp-btn-secondary",
                              onClick.run((challengeRef.set(None) *> demoOtpRef.set(None)) *> errorRef.set(None)),
                              child.text <-- state.i18n.t("auth-otp-back")
                            ),
                            button(
                              cls      := "mp-btn mp-btn-primary",
                              flexGrow := 1.0,
                              disabled := busy,
                              onClick.run(verifyOtp),
                              child.text <-- state.i18n.t("auth-otp-verify")
                            )
                          )
                        )

                  case AuthTab.Password =>
                    div(
                      flexDirection.column,
                      gap := "12px",
                      EmailField.of(
                        ref = emailRef,
                        label = Some(span(child.text <-- state.i18n.t("auth-email-label"))),
                        placeholder = Val("jan@printshoppro.cz"),
                        required = true,
                        clearable = true,
                        onEnter = Some(loginPassword),
                        locale = state.i18n.locale
                      ),
                      PasswordField.of(
                        ref = passwordRef,
                        label = Some(span(child.text <-- state.i18n.t("auth-password-label"))),
                        placeholder = Val("••••••••"),
                        required = true,
                        onEnter = Some(loginPassword),
                        locale = state.i18n.locale
                      ),
                      button(
                        cls      := "mp-btn mp-btn-primary mp-btn-lg",
                        disabled := busy,
                        onClick.run(loginPassword),
                        child.text <-- state.i18n.t("auth-submit-password")
                      )
                    )
                },

                // Quick Demo Accounts
                div(
                  flexDirection.column,
                  gap       := "8px",
                  padding   := "12px 0 0 0",
                  borderTop := s"1px solid ${Palette.edge}",
                  span(smallText, fontWeight := "700", child.text <-- state.i18n.t("auth-demo-accounts")),
                  div(
                    cls := "mp-option-grid",
                    demoAccounts.map { acc =>
                      button(
                        cls       := "mp-option-card",
                        padding   := "8px 10px",
                        flexBasis := "200px",
                        onClick.run({
                          for
                            _ <- emailRef.set(acc.email)
                            _ <- passwordRef.set("demo1234")
                            _ <- idKindRef.set(IdKind.Email)
                            _ <- idInputRef.set(acc.email)
                            _ <- challengeRef.set(None)
                            _ <- errorRef.set(None)
                          yield ()
                        }),
                        div(
                          rowBetween,
                          span(fontWeight := "700", fontSize := "12px", color := ink, acc.label),
                          badge(acc.tier, BadgeTone.Brand)
                        ),
                        span(smallText, acc.email)
                      )
                    }
                  )
                )
              )
            })
          )
        )
      else emptyNode)
    )
  }
