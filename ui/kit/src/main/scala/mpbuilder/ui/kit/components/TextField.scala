package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.AppI18n

/** What a [[TextField]] holds. It picks the on-screen keyboard and autofill; validation is the field's rule. */
enum TextKind(private[components] val inputType: String) derives CanEqual:
  case Text  extends TextKind("text")
  case Email extends TextKind("email")
  case Phone extends TextKind("tel")
  case Url   extends TextKind("url")

/** Single-line text field.
  *
  * {{{
  * TextField(session.email, t("checkout-email"))(
  *   _.email,
  *   _.required,
  *   _.icon := Icon.Mail,
  *   _.clearable,
  *   _.help <-- t("checkout-email-help"),
  *   autoComplete := "email"
  * )
  * }}}
  */
object TextField:

  final case class Options private[TextField] (
      private[TextField] val field: FieldConfig = FieldConfig(),
      private[TextField] val kind: TextKind = TextKind.Text,
      private[TextField] val hasClear: Boolean = false,
      private[TextField] val format: Option[InputFormat] = None
  ) extends FieldOptions[Options]:
    protected def withField(change: FieldConfig => FieldConfig): Options = copy(field = change(field))

    def email: Options = copy(kind = TextKind.Email)
    def phone: Options = copy(kind = TextKind.Phone)
    def url: Options   = copy(kind = TextKind.Url)

    /** Shows a button that empties the field while it has a value. */
    def clearable: Options = copy(hasClear = true)

    /** Formats while typing: `9` digit, `a` letter, `*` either, anything else is inserted. */
    def mask: Setting[String, Options] = Setting(p => copy(format = Some(InputFormat.mask(p))))

    /** Shows the number of characters against the maximum. It does not limit typing: add `Rule.maxLength` to the field.
      */
    def counter: Setting[Int, Options] = Setting(max => withField(_.copy(counter = Some(max))))
  end Options

  /** A text field over `port` (usually a `FormField`). Every field has a label; `_.hideLabel` keeps it for screen
    * readers.
    */
  def apply(port: FieldPort[String], label: Live[String])(mods: KitMod[Options]*)(using AppI18n[?]): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    val name       = label.signal
    FieldChrome.shell(
      port,
      name,
      o.field,
      control = input(
        typ := o.kind.inputType,
        FieldChrome.control(port, name, o.field),
        FieldChrome.text(port, o.field, o.format),
        extra
      ),
      trailing = if o.hasClear then FieldChrome.clearButton(port, name, o.field) else UI.empty,
      length = port.raw.map(_.length)
    )
end TextField
