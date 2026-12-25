package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.mpkit.*
import mpbuilder.ui.kit.components.FieldChrome.ControlState
import mpbuilder.ui.kit.components.SignalOps.mapDistinct
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.AppI18n

/** What a [[TextField]] holds. It picks the on-screen keyboard and autofill; validation is the field's rule. */
enum TextKind derives CanEqual:
  case Text, Email, Phone, Url

/** Single-line text field.
  *
  * {{{
  * TextField(session.email, t("checkout-email")).required
  *   .placeholder("jan@example.com")
  *   .icon(Icon.Mail)
  *   .clearable
  *   .autocomplete("email")
  *   .ui
  * }}}
  */
final case class TextField private (
    port: FieldPort[String],
    options: FieldOptions,
    kind: TextKind,
    isClearable: Boolean,
    autofill: Option[String],
    mask: Option[String],
    enterAction: Option[Unit < Async],
    focusOnShow: Boolean
) extends FieldBuilder[TextField]:

  protected def withOptions(change: FieldOptions => FieldOptions): TextField = copy(options = change(options))

  def email: TextField = copy(kind = TextKind.Email)
  def phone: TextField = copy(kind = TextKind.Phone)
  def url: TextField   = copy(kind = TextKind.Url)

  /** Shows a button that empties the field while it has a value. */
  def clearable: TextField = copy(isClearable = true)

  /** The browser autofill token, e.g. `email`, `given-name`, `street-address`; `off` turns autofill off. */
  def autocomplete(token: String): TextField = copy(autofill = Some(token))

  /** Formats while typing: `9` digit, `a` letter, `*` either, anything else is inserted (see kyo-ui's `inputMask`). */
  def mask(pattern: String): TextField = copy(mask = Some(pattern))

  /** Shows the number of characters against `max`. It does not limit typing: add `Rule.maxLength(max)` to the field. */
  def counter(max: Int): TextField = withOptions(_.copy(counter = Some(max)))

  /** Runs on Enter. Inside a `form` use its `onSubmit` instead. */
  def onEnter(action: => Unit < Async): TextField = copy(enterAction = Some(Sync.defer(action)))

  /** Takes the keyboard focus when it appears, e.g. the only field of a panel the user just opened. */
  def autoFocus: TextField = copy(focusOnShow = true)

  def ui(using AppI18n[?]): UI =
    FieldChrome.shell(
      port,
      options,
      control = FieldChrome.control(port, options)(element),
      trailing = if isClearable then FieldChrome.clearButton(port, options) else UI.empty,
      length = options.counter.map(_ => port.raw.mapDistinct(_.length))
    )

  private def element(s: ControlState[String]): UI =
    // One case per kyo-ui element type: their setters have no common supertype.
    kind match
      case TextKind.Text =>
        val e = input.value(s.value).placeholder(s.placeholder).disabled(s.disabled).readOnly(s.readOnly)
        finish(mask.fold(e)(e.inputMask).onInput(port.edit), s)
      case TextKind.Email =>
        val e = emailInput.value(s.value).placeholder(s.placeholder).disabled(s.disabled).readOnly(s.readOnly)
        finish(mask.fold(e)(e.inputMask).onInput(port.edit), s)
      case TextKind.Phone =>
        val e = telInput.value(s.value).placeholder(s.placeholder).disabled(s.disabled).readOnly(s.readOnly)
        finish(mask.fold(e)(e.inputMask).onInput(port.edit), s)
      case TextKind.Url =>
        val e = urlInput.value(s.value).placeholder(s.placeholder).disabled(s.disabled).readOnly(s.readOnly)
        finish(mask.fold(e)(e.inputMask).onInput(port.edit), s)

  private def finish[E <: Ast.Interactive { type Self = E }](element: E, s: ControlState[String]): UI =
    val wired  = FieldChrome.wire(element, port, options, s).onBlur(port.blur)
    val filled = autofill.fold(wired)(wired.domProp("autocomplete", _))
    val ready  = if focusOnShow then filled.focusAuto(true) else filled
    enterAction.fold(ready)(run => FieldChrome.onKeys(ready) { case Keyboard.Enter => run })

object TextField:

  /** A text field over `port` (usually a `FormField`). Every field has a label; `hideLabel` keeps it for screen readers. */
  def apply(port: FieldPort[String], label: Prop[String]): TextField =
    TextField(port, FieldOptions(label), TextKind.Text, isClearable = false, None, None, None, focusOnShow = false)
