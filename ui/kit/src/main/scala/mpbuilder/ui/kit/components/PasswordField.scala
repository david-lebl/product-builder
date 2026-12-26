package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.AppI18n

/** Password field with a button that shows the typed text.
  *
  * {{{
  * PasswordField(session.password, t("login-password"))(_.required)
  * PasswordField(session.newPassword, t("register-password"))(_.newPassword, _.help <-- t("password-rules"))
  * }}}
  */
object PasswordField:

  final case class Options private[PasswordField] (
      private[PasswordField] val field: FieldConfig = FieldConfig(),
      private[PasswordField] val autofill: String = "current-password"
  ) extends FieldOptions[Options]:
    protected def withField(change: FieldConfig => FieldConfig): Options = copy(field = change(field))

    /** For choosing a password: the browser offers to generate one instead of filling in the saved one. */
    def newPassword: Options = copy(autofill = "new-password")

  def apply(port: FieldPort[String], label: Live[String])(mods: KitMod[Options]*)(using AppI18n[?]): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    val name       = label.signal
    val shown      = Var(false)
    val action     = shown.signal
      .combineLatest(FieldChrome.named(name)((l, _) => l.hidePassword))
      .combineLatest(FieldChrome.named(name)((l, _) => l.showPassword))
      .map { case ((visible, hide), show) => if visible then hide else show }
    FieldChrome.shell(
      port,
      name,
      o.field,
      control = input(
        typ <-- shown.signal.map(if _ then "text" else "password"),
        autoComplete := o.autofill,
        FieldChrome.control(port, name, o.field),
        FieldChrome.text(port, o.field),
        extra
      ),
      trailing = FieldChrome.boxButton(shown.signal.map(if _ then Icon.EyeOff else Icon.Eye), action)(shown.update(!_))
    )
end PasswordField
