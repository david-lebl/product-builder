package mpbuilder.ui.storefront

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.identity.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.Icons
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

  def render(state: StorefrontState): IO[UI] =
    for
      tabRef       <- Ref.init[AuthTab](AuthTab.Otp)
      idKindRef    <- Ref.init[IdKind](IdKind.Email)
      idInputRef   <- Ref.init("jan@printshoppro.cz")
      otpCodeRef   <- Ref.init("")
      challengeRef <- Ref.init[Option[OtpChallengeView]](None)
      demoOtpRef   <- Ref.init[Option[OtpCode]](None)
      emailRef     <- Ref.init("jan@printshoppro.cz")
      passwordRef  <- Ref.init("demo1234")
      errorRef     <- Ref.init[Option[String]](None)
      busyRef      <- Ref.init(false)
    yield
      def resetAndClose: IO[Unit] =
        for
          _ <- errorRef.set(None)
          _ <- challengeRef.set(None)
          _ <- demoOtpRef.set(None)
          _ <- otpCodeRef.set("")
          _ <- state.authModalOpen.set(false)
        yield ()

      def requestOtp: IO[Unit] =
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
              state.client.requestCustomerOtp(ident, lang).value.attempt.flatMap {
                case Right(Right(ch)) =>
                  for
                    _       <- challengeRef.set(Some(ch))
                    codeOpt <- state.demoOtpCode(ch.challengeId)
                    _       <- demoOtpRef.set(codeOpt)
                  yield ()
                case Right(Left(err)) => errorRef.set(Some(err.message))
                case Left(ex)         => errorRef.set(Some(Option(ex.getMessage).getOrElse("OTP error")))
              }
          _ <- busyRef.set(false)
        yield ()

      def verifyOtp: IO[Unit] =
        for
          _     <- errorRef.set(None)
          _     <- busyRef.set(true)
          chOpt <- challengeRef.get
          raw   <- otpCodeRef.get.map(_.trim)
          _     <- (chOpt, OtpCode(raw).toEither) match
            case (None, _)               => errorRef.set(Some("No active OTP challenge"))
            case (_, Left(errs))         => errorRef.set(Some(errs.mkString(", ")))
            case (Some(ch), Right(code)) =>
              state.sessionToken
                .flatMap(state.client.verifyOtp(_, ch.challengeId, code).value.attempt)
                .flatMap {
                  case Right(Right(res)) =>
                    for
                      _ <- challengeRef.set(None)
                      _ <- demoOtpRef.set(None)
                      _ <- otpCodeRef.set("")
                      _ <- state.completeAuth(res)
                    yield ()
                  case Right(Left(err)) => errorRef.set(Some(err.message))
                  case Left(ex)         => errorRef.set(Some(Option(ex.getMessage).getOrElse("Verify error")))
                }
          _ <- busyRef.set(false)
        yield ()

      def loginPassword: IO[Unit] =
        for
          _  <- errorRef.set(None)
          _  <- busyRef.set(true)
          em <- emailRef.get.map(_.trim)
          pw <- passwordRef.get
          _  <- (EmailAddress(em).toEither, NonEmptyString(pw).toEither) match
            case (Left(e), _)                => errorRef.set(Some(e.mkString(", ")))
            case (_, Left(e))                => errorRef.set(Some(e.mkString(", ")))
            case (Right(email), Right(pass)) =>
              state.sessionToken
                .flatMap(state.client.loginWithPassword(_, email, pass).value.attempt)
                .flatMap {
                  case Right(Right(res)) => state.completeAuth(res)
                  case Right(Left(err))  => errorRef.set(Some(err.message))
                  case Left(ex)          => errorRef.set(Some(Option(ex.getMessage).getOrElse("Login error")))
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

      UI.when(state.authModalOpen)(
        div(
          cls := "mp-modal-backdrop",
          div(
            cls := "mp-modal", // Modal header
            div(
              cls := "mp-row-between",
              div(
                flexDirection.column,
                gap := "2px",
                h2(cls := "mp-section-title", margin := "0px", state.i18n.t("auth-title")),
                p(cls  := "mp-small", margin         := "0px", state.i18n.t("auth-subtitle"))
              ),
              button(
                cls        := "mp-icon-btn mp-icon-btn-sm",
                aria.label := "Close",
                onClick.run(resetAndClose),
                Icons(Icons.Icon.Close, 16)
              )
            ),
            viewState.render { case (((((tab, idKind), chOpt), demoCodeOpt), errOpt), busy) =>
              div(
                flexDirection.column,
                gap := "16px", // Mode Tabs
                div(
                  flexDirection.row,
                  gap := "8px",
                  button(
                    cls            := (if tab == AuthTab.Otp then "mp-pill-active" else "mp-pill"),
                    flexGrow       := "1",
                    justifyContent := "center",
                    onClick.run(tabRef.set(AuthTab.Otp).flatMap(_ => errorRef.set(None))),
                    state.i18n.t("auth-tab-otp")
                  ),
                  button(
                    cls            := (if tab == AuthTab.Password then "mp-pill-active" else "mp-pill"),
                    flexGrow       := "1",
                    justifyContent := "center",
                    onClick.run(tabRef.set(AuthTab.Password).flatMap(_ => errorRef.set(None))),
                    state.i18n.t("auth-tab-password")
                  )
                ), // Error Banner
                errOpt
                  .map(msg => alertBanner(BadgeTone.Rose, span("Error"), List(msg)))
                  .getOrElse(UI.empty),
                (tab match {
                  case AuthTab.Otp =>
                    chOpt match
                      case None =>
                        div(
                          flexDirection.column,
                          gap := "12px",
                          div(
                            flexDirection.column,
                            gap := "6px",
                            label(cls := "mp-label", state.i18n.t("auth-id-type")),
                            div(
                              flexDirection.row,
                              flexWrap := "wrap",
                              gap      := "6px",
                              button(
                                cls := (if idKind == IdKind.Email then "mp-pill-active" else "mp-pill"),
                                onClick.run(
                                  idKindRef.set(IdKind.Email).flatMap(_ => idInputRef.set("jan@printshoppro.cz"))
                                ),
                                state.i18n.t("auth-id-email")
                              ),
                              button(
                                cls := (if idKind == IdKind.Ico then "mp-pill-active" else "mp-pill"),
                                onClick.run(idKindRef.set(IdKind.Ico).flatMap(_ => idInputRef.set("12345601"))),
                                state.i18n.t("auth-id-ico")
                              ),
                              button(
                                cls := (if idKind == IdKind.Dic then "mp-pill-active" else "mp-pill"),
                                onClick.run(idKindRef.set(IdKind.Dic).flatMap(_ => idInputRef.set("CZ12345601"))),
                                state.i18n.t("auth-id-dic")
                              )
                            )
                          ),
                          div(
                            cls := "mp-field",
                            input(
                              cls := "mp-input",
                              bindValue(idInputRef),
                              placeholder.bind("jan@printshoppro.cz / 12345601 / CZ12345601")
                            )
                          ),
                          button(
                            cls := "mp-btn mp-btn-primary mp-btn-lg mp-btn-full",
                            disabled.bind(busy),
                            onClick.run(requestOtp),
                            state.i18n.t("auth-send-otp")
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
                            state.i18n.t("auth-otp-sent", Map("dest" -> ch.maskedDestination))
                          ),
                          ( // Static Demo OTP Inbox box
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
                                      fontWeight := ("700"),
                                      color      := emeraldInk,
                                      state.i18n.t("auth-otp-demo-title")
                                    ),
                                    span(
                                      fontSize   := "14px",
                                      fontWeight := ("800"),
                                      color      := ink,
                                      state.i18n.t("auth-otp-demo-hint", Map("code" -> code.value))
                                    )
                                  ),
                                  button(
                                    cls := "mp-btn mp-btn-secondary mp-btn-sm",
                                    onClick.run(otpCodeRef.set(code.value)),
                                    state.i18n.t("auth-otp-demo-fill")
                                  )
                                )
                              case None => UI.empty
                            }
                          ),
                          div(
                            cls := "mp-field",
                            label(cls := "mp-label", state.i18n.t("auth-otp-code")),
                            input(cls := "mp-input", bindValue(otpCodeRef), placeholder.bind("123456"))
                          ),
                          div(
                            flexDirection.row,
                            gap := "8px",
                            button(
                              cls := "mp-btn mp-btn-secondary",
                              onClick.run(
                                challengeRef
                                  .set(None)
                                  .flatMap(_ => demoOtpRef.set(None))
                                  .flatMap(_ => errorRef.set(None))
                              ),
                              state.i18n.t("auth-otp-back")
                            ),
                            button(
                              cls      := "mp-btn mp-btn-primary",
                              flexGrow := "1",
                              disabled.bind(busy),
                              onClick.run(verifyOtp),
                              state.i18n.t("auth-otp-verify")
                            )
                          )
                        )

                  case AuthTab.Password =>
                    div(
                      flexDirection.column,
                      gap := "12px",
                      div(
                        cls := "mp-field",
                        label(cls := "mp-label", state.i18n.t("auth-email-label")),
                        input(
                          tpe := "email",
                          cls := "mp-input",
                          bindValue(emailRef),
                          placeholder.bind("jan@printshoppro.cz")
                        )
                      ),
                      div(
                        cls := "mp-field",
                        label(cls := "mp-label", state.i18n.t("auth-password-label")),
                        input(
                          tpe := "password",
                          cls := "mp-input",
                          bindValue(passwordRef),
                          placeholder.bind("••••••••")
                        )
                      ),
                      button(
                        cls := "mp-btn mp-btn-primary mp-btn-lg mp-btn-full",
                        disabled.bind(busy),
                        onClick.run(loginPassword),
                        state.i18n.t("auth-submit-password")
                      )
                    )
                }), // Quick Demo Accounts
                div(
                  flexDirection.column,
                  gap       := "8px",
                  padding   := "12px 0px 0px 0px",
                  borderTop := s"1px solid ${Palette.borderDefault}",
                  span(cls := "mp-small", fontWeight := ("700"), state.i18n.t("auth-demo-accounts")),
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
                          cls := "mp-row-between",
                          span(fontWeight := ("700"), fontSize := "12px", color := ink, acc.label),
                          badge(acc.tier, BadgeTone.Brand)
                        ),
                        span(cls := "mp-small", acc.email)
                      )
                    }
                  )
                )
              )
            }
          )
        )
      )
