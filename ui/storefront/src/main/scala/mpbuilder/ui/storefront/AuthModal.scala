package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.{Button as _, *, given}
import mpbuilder.identity.{OtpChallengeView, OtpCode}
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.form.{FieldIssue, FieldPort}
import mpbuilder.ui.kit.i18n.AppI18n

/** The sign-in dialog of a [[SignInSession]], with the demo inbox and demo accounts. */
object AuthModal:
  import SignInSession.{IdKind, Tab}

  def render(state: StorefrontState, session: SignInSession): UI =
    given i18n: AppI18n[Language] = state.i18n
    Dialog("sign-in", i18n.t("auth-title"), state.authModalOpen.signal, session.close)(
      _.subtitle <-- i18n.t("auth-subtitle"),
      _.body(
        Tabs(FieldPort.of("auth-way", session.tab.signal)(session.showTab), i18n.t("auth-title"))(
          Tab.values.toSeq,
          tab => i18n.t(tab.labelKey)
        )(),
        div(
          cls := "mp-stack-md",
          Tabs.panel("auth-way"),
          session.alert.render(_.fold(UI.empty)(issue => Alert(Tone.Danger, FieldIssue.text(issue))(_.announced))),
          session.tab.combineLatest(session.challenge).render {
            case (Tab.Password, _)     => passwordForm(session)
            case (Tab.Otp, None)       => requestForm(session)
            case (Tab.Otp, Some(sent)) => verifyForm(session, sent)
          }
        ),
        demoAccounts(session)
      )
    )

  private def requestForm(session: SignInSession)(using i18n: AppI18n[Language]): UI =
    FormLayout.form(session.requestCode)(
      RadioGroup(
        FieldPort.of("auth-id-kind", session.idKind.signal)(session.chooseIdKind),
        i18n.t("auth-id-type")
      )(IdKind.values.toSeq, kind => i18n.t(kind.labelKey))(_.pills, _.compact),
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
      Alert(Tone.Info, i18n.t("auth-otp-sent", Map("dest" -> sent.maskedDestination)))(_.icon := Icon.Mail),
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
    Alert(Tone.Success, i18n.t("auth-otp-demo-title"))(
      _.text <-- i18n.t("auth-otp-demo-hint", Map("code" -> code.value)),
      _.action(Button(i18n.t("auth-otp-demo-fill"))(_.small, onClick --> (_ => session.code.edit(code.value))))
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
      cls := "mp-demo-accounts",
      span(cls := "mp-label", i18n.t("auth-demo-accounts")),
      SignInSession.demoAccounts.map { account =>
        Button(account.label)(
          _.fullWidth,
          _.alignStart,
          _.trailing(
            UI.fragment(
              span(cls := "mp-demo-account-email", account.email),
              Badge(account.tier)(_.tone := Tone.Info, _.small)
            )
          ),
          onClick.run(session.fillDemoAccount(account))
        )
      }
    )
end AuthModal
