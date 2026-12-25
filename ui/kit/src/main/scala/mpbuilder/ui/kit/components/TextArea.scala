package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.mpkit.*
import mpbuilder.ui.kit.components.SignalOps.mapDistinct
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.AppI18n

/** Text of several lines.
  *
  * {{{
  * TextArea(session.note, t("checkout-note")).rows(4).counter(500).ui
  * }}}
  */
final case class TextArea private (
    port: FieldPort[String],
    options: FieldOptions,
    lines: Int,
    isCode: Boolean
) extends FieldBuilder[TextArea]:

  protected def withOptions(change: FieldOptions => FieldOptions): TextArea = copy(options = change(options))

  /** The height in lines; the user can make it higher. */
  def rows(count: Int): TextArea = copy(lines = count)

  /** For code such as JSON: letters of equal width, no spell check. */
  def code: TextArea = copy(isCode = true)

  /** Shows the number of characters against `max`. It does not limit typing: add `Rule.maxLength(max)` to the field. */
  def counter(max: Int): TextArea = withOptions(_.copy(counter = Some(max)))

  def ui(using AppI18n[?]): UI =
    FieldChrome.shell(
      port,
      options,
      control = FieldChrome.control(port, options) { s =>
        val e     = textarea.value(s.value).placeholder(s.placeholder).disabled(s.disabled).readOnly(s.readOnly)
        val wired = FieldChrome.wire(e.onInput(port.edit), port, options, s)
        (if isCode then wired.cssClass("mp-input-code").domProp("spellcheck", "") else wired)
          .onBlur(port.blur)
          .domProp("rows", lines.toString)
          // Tells `InputGuard` what was rendered; inputs have their `value` attribute for that.
          .data("rendered", s.value)
      },
      length = options.counter.map(_ => port.raw.mapDistinct(_.length)),
      boxClass = "mp-input-box-area"
    )

object TextArea:
  def apply(port: FieldPort[String], label: Prop[String]): TextArea =
    TextArea(port, FieldOptions(label), 3, isCode = false)
