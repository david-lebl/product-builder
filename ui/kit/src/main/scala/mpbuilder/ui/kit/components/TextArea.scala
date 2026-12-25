package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{TextArea as _, *}
import mpbuilder.ui.kit.form.Field
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import zio.*

/** Multi-line text input. */
final case class TextArea private (
    private val binding: Binding[String],
    protected val settings: FieldSettings = FieldSettings(),
    private val hint: Signal[String] = Val(""),
    private val lines: Int = 3,
    private val growing: Boolean = false,
    private val maxChars: Option[Int] = None,
    private val counted: Option[Int] = None,
    private val extraMods: Seq[Mod[L.TextArea]] = Nil
) extends FieldBuilder[TextArea]:

  protected def withSettings(settings: FieldSettings): TextArea = copy(settings = settings)

  def placeholder(text: Text): TextArea = copy(hint = Live.signal(text))
  def rows(count: Int): TextArea        = copy(lines = count)

  /** Grows with its content from [[rows]] lines on (browsers without `field-sizing` scroll instead). */
  def autoResize: TextArea = copy(growing = true)

  /** Stops typing after `max` characters. */
  def maxLength(max: Int): TextArea = copy(maxChars = Some(max))

  /** Shows `length / max` without enforcing it (that is the rule's job). */
  def counter(max: Int): TextArea = copy(counted = Some(max))

  /** Anything else for the native `<textarea>`. */
  def mods(mods: Mod[L.TextArea]*): TextArea = copy(extraMods = extraMods ++ mods)

  def ui(using AppI18n[?]): HtmlElement =
    FieldChrome.render(
      binding.id,
      settings,
      binding.issue,
      counted.map(max => binding.value.map(_.length -> max)),
      boxClass = "mp-input-box-textarea"
    )(
      textArea(
        cls := "mp-input-native",
        cls := (if growing then "mp-input-growing" else ""),
        FieldChrome.control(binding.id, settings, binding.issue),
        L.rows := lines,
        L.placeholder <-- hint,
        L.readOnly <-- settings.readOnly,
        maxChars.map(L.maxLength := _),
        controlled(value <-- binding.value, onInput.mapToValue.runWith(binding.set)),
        onBlur.run(binding.blur),
        extraMods
      )
    )

object TextArea:

  def apply(field: Field[String, ?]): TextArea      = new TextArea(Binding.field(field))
  def of(ref: VarRef[String], id: String): TextArea = new TextArea(Binding.ref(ref, id))
  def controlled(value: Signal[String], onEdit: String => UIO[Unit], id: String): TextArea =
    new TextArea(Binding(id, value, onEdit))
