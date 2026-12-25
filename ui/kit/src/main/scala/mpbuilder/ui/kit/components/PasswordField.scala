package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.mpkit.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.AppI18n

/** Password field with a button that shows the typed text.
  *
  * {{{
  * PasswordField(session.password, t("login-password")).required.ui
  * PasswordField(session.newPassword, t("register-password")).newPassword.help(t("password-rules")).ui
  * }}}
  */
final case class PasswordField private (
    port: FieldPort[String],
    options: FieldOptions,
    autofill: String
) extends FieldBuilder[PasswordField]:

  protected def withOptions(change: FieldOptions => FieldOptions): PasswordField = copy(options = change(options))

  /** For choosing a password: the browser offers to generate one instead of filling in the saved one. */
  def newPassword: PasswordField = copy(autofill = "new-password")

  def ui(using AppI18n[?]): UI =
    // Shown or hidden is not state of the form: a new render of the page hides the password again.
    val shown = LocalState(false)
    FieldChrome.shell(
      port,
      options,
      control = FieldChrome.controlWith(port, options, shown) { (s, visible) =>
        if visible then
          val e = input.value(s.value).placeholder(s.placeholder).disabled(s.disabled).readOnly(s.readOnly)
          FieldChrome.wire(e.onInput(port.edit), port, options, s).onBlur(port.blur).domProp("autocomplete", autofill)
        else
          val e = passwordInput.value(s.value).placeholder(s.placeholder).disabled(s.disabled).readOnly(s.readOnly)
          FieldChrome.wire(e.onInput(port.edit), port, options, s).onBlur(port.blur).domProp("autocomplete", autofill)
      },
      trailing = shown
        .combineLatest(FieldChrome.named(options)((l, _) => l.showPassword))
        .combineLatest(FieldChrome.named(options)((l, _) => l.hidePassword))
        .render { case ((visible, show), hide) =>
          FieldChrome.boxButton(
            if visible then Icon.EyeOff else Icon.Eye,
            if visible then hide else show,
            shown.set(!visible)
          )
        }
    )
end PasswordField

object PasswordField:
  def apply(port: FieldPort[String], label: Prop[String]): PasswordField =
    PasswordField(port, FieldOptions(label), "current-password")
