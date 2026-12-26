package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.{Button as _, *, given}
import mpbuilder.identity.{OtpChallengeView, OtpCode}
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.FieldIssue
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.Palette
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** The sign-in dialog of a [[SignInSession]], with the demo inbox and demo accounts. */
object AuthModal:
  import SignInSession.{IdKind, Tab}

  def render(state: StorefrontState, session: SignInSession): UI =
    given i18n: AppI18n[Language] = state.i18n
    UI.when(state.authModalOpen.signal)(
      div(
        cls := "mp-modal-backdrop",
        div(
          cls  := "mp-modal",
          role := "dialog",
          aria.label <-- i18n.t("auth-title"),
          div(
            cls := "mp-row-between",
            div(
              flexDirection.column,
              gap := "2px",
              h2(cls := "mp-section-title", margin := "0px", i18n.t("auth-title")),
              p(cls  := "mp-small", margin         := "0px", i18n.t("auth-subtitle"))
            ),
            IconButton(Icon.Close, i18n.t("action-close"))(_.small, onClick.run(session.close))
          ),
          div(
            flexDirection.column,
            gap := "16px",
            tabs(session),
            session.alert.render {
              case Some(issue) => div(role := "alert", alertBanner(BadgeTone.Rose, span(FieldIssue.text(issue)), Nil))
              case None        => UI.empty
            },
            session.tab.combineLatest(session.challenge).render {
              case (Tab.Password, _)     => passwordForm(session)
              case (Tab.Otp, None)       => requestForm(session)
              case (Tab.Otp, Some(sent)) => verifyForm(session, sent)
            },
            demoAccounts(session)
          )
        )
      )
    )

  private def tabs(session: SignInSession)(using i18n: AppI18n[Language]): UI =
    def tab(value: Tab, key: String): UI =
      button(
        typ := "button",
        cls <-- session.tab.map(current => if value == current then "mp-pill-active" else "mp-pill"),
        flexGrow       := "1",
        justifyContent := "center",
        onClick.run(session.showTab(value)),
        i18n.t(key)
      )
    div(flexDirection.row, gap := "8px", tab(Tab.Otp, "auth-tab-otp"), tab(Tab.Password, "auth-tab-password"))

  private def requestForm(session: SignInSession)(using i18n: AppI18n[Language]): UI =
    FormLayout.form(session.requestCode)(
      div(
        flexDirection.column,
        gap := "6px",
        span(cls := "mp-label", i18n.t("auth-id-type")),
        div(
          flexDirection.row,
          flexWrap := "wrap",
          gap      := "6px",
          IdKind.values.toSeq.map { kind =>
            button(
              typ := "button",
              cls <-- session.idKind.map(current => if kind == current then "mp-pill-active" else "mp-pill"),
              onClick.run(session.chooseIdKind(kind)),
              i18n.t(kind.labelKey)
            )
          }
        )
      ),
      TextField(session.identifier, session.idKind.signal.flatMapSwitch(kind => i18n.t(kind.labelKey)))(
        _.required,
        _.placeholder <-- session.idKind.map(_.example),
        autoComplete := "username"
      ),
      Button(i18n.t("auth-send-otp"))(
        _.primary,
        _.large,
        _.fullWidth,
        _.submit,
        _.busy <-- session.requestForm.busy
      )
    )

  private def verifyForm(session: SignInSession, sent: OtpChallengeView)(using i18n: AppI18n[Language]): UI =
    FormLayout.form(session.verifyCode)(
      div(
        padding         := "12px",
        borderRadius    := "10px",
        backgroundColor := brandSoft,
        color           := brandDark,
        fontSize        := "13px",
        i18n.t("auth-otp-sent", Map("dest" -> sent.maskedDestination))
      ),
      session.demoCode.render(_.fold(UI.empty)(demoInbox(session, _))),
      TextField(session.code, i18n.t("auth-otp-code"))(
        _.required,
        _.mask        := "999999",
        _.placeholder := "123456",
        autoComplete := "one-time-code",
        onMountFocus
      ),
      FormLayout.actions(
        Button(i18n.t("auth-otp-verify"))(_.primary, _.submit, _.busy <-- session.verifyForm.busy, flexGrow := 1),
        Button(i18n.t("auth-otp-back"))(onClick.run(session.changeIdentifier))
      )
    )

  /** Shows the code of the static demo, which sends no messages. */
  private def demoInbox(session: SignInSession, code: OtpCode)(using i18n: AppI18n[Language]): UI =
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
        span(fontSize := "11px", fontWeight := "700", color := emeraldInk, i18n.t("auth-otp-demo-title")),
        span(
          fontSize   := "14px",
          fontWeight := "800",
          color      := ink,
          i18n.t("auth-otp-demo-hint", Map("code" -> code.value))
        )
      ),
      Button(i18n.t("auth-otp-demo-fill"))(_.small, onClick --> (_ => session.code.edit(code.value)))
    )

  private def passwordForm(session: SignInSession)(using i18n: AppI18n[Language]): UI =
    FormLayout.form(session.signInWithPassword)(
      TextField(session.email, i18n.t("auth-email-label"))(
        _.email,
        _.required,
        _.placeholder := IdKind.Email.example,
        autoComplete := "email"
      ),
      PasswordField(session.password, i18n.t("auth-password-label"))(_.required),
      Button(i18n.t("auth-submit-password"))(
        _.primary,
        _.large,
        _.fullWidth,
        _.submit,
        _.busy <-- session.passwordForm.busy
      )
    )

  private def demoAccounts(session: SignInSession)(using i18n: AppI18n[Language]): UI =
    div(
      flexDirection.column,
      gap       := "8px",
      padding   := "12px 0px 0px 0px",
      borderTop := s"1px solid ${Palette.borderDefault}",
      span(cls := "mp-small", fontWeight := "700", i18n.t("auth-demo-accounts")),
      div(
        cls := "mp-option-grid",
        SignInSession.demoAccounts.map { account =>
          button(
            typ       := "button",
            cls       := "mp-option-card",
            padding   := "8px 10px",
            flexBasis := "200px",
            onClick.run(session.fillDemoAccount(account)),
            div(
              cls := "mp-row-between",
              span(fontWeight := "700", fontSize := "12px", color := ink, account.label),
              badge(account.tier, BadgeTone.Brand)
            ),
            span(cls := "mp-small", account.email)
          )
        }
      )
    )
end AuthModal
