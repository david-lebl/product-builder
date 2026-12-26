package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.mpkit.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.FormField
import mpbuilder.ui.kit.i18n.AppI18n

/** Password field with a button that shows the typed text. It takes a [[FormField]], not any port: the field remembers
  * whether the text is shown, because kyo-ui builds the content of a region again after every event in it.
  *
  * {{{
  * PasswordField(session.password, t("login-password")).required.ui
  * PasswordField(session.newPassword, t("register-password")).newPassword.help(t("password-rules")).ui
  * }}}
  */
final case class PasswordField private (
    port: FormField[String, ?],
    options: FieldOptions,
    autofill: String
) extends FieldBuilder[PasswordField]:

  protected def withOptions(change: FieldOptions => FieldOptions): PasswordField = copy(options = change(options))

  /** For choosing a password: the browser offers to generate one instead of filling in the saved one. */
  def newPassword: PasswordField = copy(autofill = "new-password")

  def ui(using AppI18n[?]): UI =
    val shown = port.unmasked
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
  def apply(port: FormField[String, ?], label: Prop[String]): PasswordField =
    PasswordField(port, FieldOptions(label), "current-password")
