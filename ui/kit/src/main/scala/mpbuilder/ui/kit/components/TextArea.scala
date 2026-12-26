package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.AppI18n

/** Text of several lines.
  *
  * {{{
  * TextArea(session.note, t("checkout-note"))(_.rows := 4, _.counter := 500)
  * }}}
  */
object TextArea:

  final case class Options private[TextArea] (
      private[TextArea] val field: FieldConfig = FieldConfig(),
      private[TextArea] val lines: Int = 3,
      private[TextArea] val isCode: Boolean = false
  ) extends FieldOptions[Options]:
    protected def withField(change: FieldConfig => FieldConfig): Options = copy(field = change(field))

    /** The height in lines; the user can make it higher. */
    def rows: Setting[Int, Options] = Setting(n => copy(lines = n))

    /** For code such as JSON: letters of equal width, no spell check. */
    def code: Options = copy(isCode = true)

    /** Shows the number of characters against the maximum. It does not limit typing: add `Rule.maxLength` to the field.
      */
    def counter: Setting[Int, Options] = Setting(max => withField(_.copy(counter = Some(max))))
  end Options

  def apply(port: FieldPort[String], label: Live[String])(mods: KitMod[Options]*)(using AppI18n[?]): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    val name       = label.signal
    FieldChrome.shell(
      port,
      name,
      o.field,
      control = textArea(
        rows := o.lines,
        if o.isCode then UI.fragment(cls := "mp-input-code", spellCheck := false) else UI.empty,
        FieldChrome.control(port, name, o.field),
        FieldChrome.text(port, o.field),
        extra
      ),
      length = port.raw.map(_.length),
      boxClass = "mp-input-box-area"
    )
end TextArea
