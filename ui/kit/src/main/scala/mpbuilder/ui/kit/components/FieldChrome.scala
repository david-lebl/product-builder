package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.SignalOps.{mapDistinct, prompt}
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.form.{FieldIssue, FieldPort}
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}

/** `Md` (40 px) for forms, `Sm` (32 px) for toolbars and tables. */
enum FieldSize derives CanEqual:
  case Sm, Md

/** Tone of a [[FieldMessage]]. Errors are [[FieldIssue]]s of the field itself. */
enum MessageTone derives CanEqual:
  case Info, Warning, Success

/** A message under a field that does not stop a submit, e.g. "Company found". */
final case class FieldMessage(tone: MessageTone, text: Prop[String])

object FieldMessage:
  given CanEqual[FieldMessage, FieldMessage] = CanEqual.derived

/** The options all field components share. Set them through [[FieldBuilder]]. */
final case class FieldOptions(
    label: Prop[String],
    labelHidden: Boolean = false,
    required: Boolean = false,
    placeholder: Prop[String] = "",
    help: Option[Prop[String]] = None,
    keepHelp: Boolean = false,
    tooltip: Option[Prop[String]] = None,
    leading: Seq[UI] = Seq.empty,
    trailing: Seq[UI] = Seq.empty,
    disabled: Prop[Boolean] = false,
    readOnly: Prop[Boolean] = false,
    loading: Prop[Boolean] = false,
    message: Signal[Option[FieldMessage]] = Signal.initConst(None),
    counter: Option[Int] = None,
    size: FieldSize = FieldSize.Md,
    compact: Boolean = false
)

/** Chained setters of the options all field components share. Every setter returns a changed copy. */
trait FieldBuilder[Self]:
  protected def withOptions(change: FieldOptions => FieldOptions): Self

  /** Marks the label with `*`. The marker only: the check itself is the field's rule. */
  def required: Self = withOptions(_.copy(required = true))

  /** Keeps the label for screen readers only, e.g. for a search box in a toolbar. */
  def hideLabel: Self = withOptions(_.copy(labelHidden = true))

  /** An example value. It disappears while typing, so it never replaces the label or the help text. */
  def placeholder(text: Prop[String]): Self = withOptions(_.copy(placeholder = text))

  /** Text under the field. An error takes its place; see [[keepHelp]]. */
  def help(text: Prop[String]): Self = withOptions(_.copy(help = Some(text)))

  /** Shows the help text also while an error shows. */
  def keepHelp: Self = withOptions(_.copy(keepHelp = true))

  /** A `(?)` next to the label with an explanation; not for anything needed to fill in the field. */
  def tooltip(text: Prop[String]): Self = withOptions(_.copy(tooltip = Some(text)))

  /** An icon before the value. */
  def icon(icon: Icon): Self = withOptions(o => o.copy(leading = o.leading :+ Icons(icon, 16)))

  /** Text before the value, e.g. `+420`. */
  def prefix(text: Prop[String]): Self = withOptions(o => o.copy(leading = o.leading :+ span(text.asSignal)))

  /** Text after the value, e.g. `mm`. */
  def suffix(text: Prop[String]): Self =
    withOptions(o => o.copy(trailing = o.trailing :+ span(text.asSignal).cssClass("mp-input-addon")))

  /** Content at the end of the box, e.g. a small button. */
  def action(content: UI): Self = withOptions(o => o.copy(trailing = o.trailing :+ content))

  /** Dimmed, not focusable, not editable. */
  def disabled(value: Prop[Boolean]): Self = withOptions(_.copy(disabled = value))

  /** Not editable, but can be focused, selected and copied. */
  def readOnly(value: Prop[Boolean]): Self = withOptions(_.copy(readOnly = value))

  /** Shows a spinner in the box; the value stays editable. */
  def loading(value: Prop[Boolean]): Self = withOptions(_.copy(loading = value))

  /** A message under the field that is not an error. An error takes its place. */
  def message(value: Signal[Option[FieldMessage]]): Self = withOptions(_.copy(message = value))

  def size(value: FieldSize): Self = withOptions(_.copy(size = value))

  /** [[FieldSize.Sm]]. */
  def small: Self = size(FieldSize.Sm)

  /** Does not reserve a line under the field for messages. Below it, the page moves when an error appears. */
  def compact: Self = withOptions(_.copy(compact = true))
end FieldBuilder

/** The shell of every field: label row, bordered box, footer.
  *
  * {{{
  *  Label *  (?)
  * ┌─────────────────────────────────────────┐
  * │ icon  prefix │ control │ suffix  action │
  * └─────────────────────────────────────────┘
  *  Error, message or help text       12 / 80
  * }}}
  *
  * The shell itself never re-renders while the user types: only the control, the message and the counter do, each in
  * its own region. A region above the control would replace the focused input, which loses undo and fires a false `blur`.
  */
object FieldChrome:

  private[components] def messageId(fieldId: String): String = s"$fieldId-msg"
  private[components] def labelId(fieldId: String): String   = s"$fieldId-label"
  private def tooltipId(fieldId: String): String             = s"$fieldId-tip"

  /** Everything the control's attributes depend on, as plain values. */
  final private[components] case class ControlState[Raw](
      value: Raw,
      issue: Option[FieldIssue],
      tone: Option[MessageTone],
      disabled: Boolean,
      readOnly: Boolean,
      placeholder: String,
      label: String
  )
  private[components] object ControlState:
    given [Raw] => CanEqual[ControlState[Raw], ControlState[Raw]] = CanEqual.derived

  /** The control in its one region. `build` must return exactly ONE element without any signal in it: only then does
    * kyo-ui update a focused input in place.
    */
  private[components] def control[Raw](port: FieldPort[Raw], o: FieldOptions)(
      build: ControlState[Raw] => UI
  ): UI =
    controlWith(port, o, Signal.initConst(()))((s, _) => build(s))

  /** [[control]] that also depends on `extra`, e.g. the options of a select. */
  private[components] def controlWith[Raw, X](port: FieldPort[Raw], o: FieldOptions, extra: Signal[X])(
      build: (ControlState[Raw], X) => UI
  ): UI =
    given CanEqual[Raw, Raw] = CanEqual.derived
    given CanEqual[X, X]     = CanEqual.derived
    KitDom.guardInputs()
    port.raw
      .combineLatest(port.issue)
      .combineLatest(o.message)
      .combineLatest(o.disabled.asSignal)
      .combineLatest(o.readOnly.asSignal)
      .combineLatest(o.placeholder.asSignal)
      .combineLatest(o.label.asSignal)
      .map { case ((((((value, issue), message), disabled), readOnly), placeholder), label) =>
        ControlState(value, issue, message.map(_.tone), disabled, readOnly, placeholder, label)
      }
      .combineLatest(extra)
      .prompt
      .render((s, x) => build(s, x))

  /** The id, class and ARIA attributes every control has. The box takes its colours from them (see `FieldTheme`). */
  private[components] def wire[E <: Ast.Element { type Self = E }](
      element: E,
      port: FieldPort[?],
      o: FieldOptions,
      s: ControlState[?]
  ): E =
    val named    = describe(element.id(port.id).cssClass("mp-input-native"), port, o, s)
    val required = if o.required then named.aria("required", "true") else named
    s.tone match
      case Some(tone) => required.data("tone", tone.toString.toLowerCase)
      case None       => required

  /** The part of [[wire]] about the message, the issue and a hidden label. */
  private[components] def describe[E <: Ast.Element { type Self = E }](
      element: E,
      port: FieldPort[?],
      o: FieldOptions,
      s: ControlState[?]
  ): E =
    val described = messageId(port.id) +: o.tooltip.map(_ => tooltipId(port.id)).toList
    val base      = element
      .aria("describedby", described.mkString(" "))
      .aria("invalid", s.issue.isDefined.toString)
    if o.labelHidden then base.aria("label", s.label) else base

  /** Handles keys of the control. kyo-ui submits the form itself for an Enter it sees, and the browser submits too, so
    * the key must not reach the form.
    */
  private[components] def onKeys[E <: Ast.Interactive { type Self = E }](element: E)(
      handler: PartialFunction[Keyboard, Unit < Async]
  ): E =
    element.onKeyDown(e => handler.applyOrElse(e.key, _ => Kyo.unit)).stopPropagation(true)

  /** The shell around `control`. `length` is the number of characters for the counter. */
  private[components] def shell(
      port: FieldPort[?],
      o: FieldOptions,
      control: UI,
      trailing: UI = UI.empty,
      length: Option[Signal[Int]] = None,
      boxClass: String = ""
  )(using AppI18n[?]): UI =
    div.cssClass("mp-field")(
      if o.labelHidden then UI.empty
      else labelRow(port, o, label.forId(port.id).cssClass("mp-field-label")(labelText(o))),
      box(o, control, trailing, boxClass),
      foot(port, o, reserveLine = o.size != FieldSize.Sm && !o.compact, length)
    )

  /** The bordered box alone. */
  private[components] def box(o: FieldOptions, control: UI, trailing: UI, boxClass: String = ""): UI =
    val small = o.size == FieldSize.Sm
    val cls   = List("mp-input-box", if small then "mp-input-box-sm" else "", boxClass).filter(_.nonEmpty).mkString(" ")
    div.cssClass(cls)(
      if o.leading.isEmpty then UI.empty else span.cssClass("mp-input-addon")(UI.fragment(o.leading*)),
      control,
      UI.when(o.loading.asSignal)(span.cssClass("mp-spinner").aria("hidden", "true")),
      trailing,
      UI.fragment(o.trailing*)
    )

  /** The shell of a control that is not one box, e.g. a group of radio buttons. `aria-labelledby` of the control must be
    * [[labelId]]: a `<label>` can only name a single input.
    */
  private[components] def group(port: FieldPort[?], o: FieldOptions, control: UI)(using AppI18n[?]): UI =
    div.cssClass("mp-field")(
      if o.labelHidden then UI.empty
      else labelRow(port, o, span.id(labelId(port.id)).cssClass("mp-field-label")(labelText(o))),
      control,
      foot(port, o, reserveLine = o.required && !o.compact)
    )

  /** Error, message or help text, and the counter. */
  private[components] def foot(
      port: FieldPort[?],
      o: FieldOptions,
      reserveLine: Boolean,
      length: Option[Signal[Int]] = None
  )(using AppI18n[?]): UI =
    div.cssClass(if reserveLine then "mp-field-foot mp-field-foot-reserved" else "mp-field-foot")(
      div.id(messageId(port.id)).cssClass("mp-field-msgs").aria("live", "polite")(messages(port, o)),
      counter(o, length)
    )

  private def labelRow(port: FieldPort[?], o: FieldOptions, named: UI)(using AppI18n[?]): UI =
    div.cssClass("mp-field-head")(named, hint(port, o))

  /** The label with its `*`. */
  private[components] def labelText(o: FieldOptions): UI =
    UI.fragment(
      span(o.label.asSignal),
      if o.required then span("*").cssClass("mp-field-star").aria("hidden", "true") else UI.empty
    )

  /** The `(?)` with the tooltip. */
  private[components] def hint(port: FieldPort[?], o: FieldOptions)(using AppI18n[?]): UI =
    o.tooltip.fold(UI.empty)(Tooltip.hint(tooltipId(port.id), _))

  /** Error, else message; help text when neither shows (or always with `keepHelp`). */
  private def messages(port: FieldPort[?], o: FieldOptions)(using AppI18n[?]): UI =
    val help = o.help.fold(UI.empty)(h => span(h.asSignal).cssClass("mp-field-help"))
    port.issue.combineLatest(o.message).mapDistinct(identity).prompt.render { (issue, message) =>
      val shown = issue
        .map(i => line("error", Icon.AlertTriangle, FieldIssue.text(i)))
        .orElse(message.map(m => line(m.tone.toString.toLowerCase, toneIcon(m.tone), m.text.asSignal)))
      shown match
        case Some(text) if o.keepHelp => UI.fragment(text, help)
        case Some(text)               => text
        case None                     => help
    }

  private def toneIcon(tone: MessageTone): Icon = tone match
    case MessageTone.Info    => Icon.Info
    case MessageTone.Warning => Icon.AlertTriangle
    case MessageTone.Success => Icon.CheckCircle

  private def line(tone: String, icon: Icon, text: Signal[String]): UI =
    div.cssClass(s"mp-field-msg mp-field-msg-$tone")(Icons(icon, 13), span(text))

  private def counter(o: FieldOptions, length: Option[Signal[Int]]): UI =
    o.counter.zip(length).fold(UI.empty) { (max, count) =>
      count.render { n =>
        val tone = if n > max then " mp-field-count-over" else if n * 10 >= max * 9 then " mp-field-count-near" else ""
        span(s"$n / $max").cssClass(s"mp-field-count$tone")
      }
    }

  /** A small button in the box. The input keeps the focus while it is clicked (see `KitDom.guardInputs`). */
  private[components] def boxButton(icon: Icon, label: String, onClick: => Unit < Async, cls: String = ""): UI =
    import kyo.mpkit.*
    button.notSubmit
      .cssClass(s"mp-input-action $cls".trim)
      .tabIndex(-1)
      .aria("label", label)
      .onClick(onClick)(Icons(icon, 14))

  /** Text of a label pack that includes the field's label. */
  private[components] def named(o: FieldOptions)(text: (KitLabels, String) => String)(using
      i18n: AppI18n[?]
  ): Signal[String] =
    o.label.asSignal.combineLatest(i18n.locale).map((label, locale) => text(KitLabels.of(locale), label))

  /** The clear button: shown only while there is an editable value to clear. */
  private[components] def clearButton(port: FieldPort[String], o: FieldOptions)(using i18n: AppI18n[?]): UI =
    port.raw
      .combineLatest(o.disabled.asSignal)
      .combineLatest(o.readOnly.asSignal)
      .combineLatest(o.label.asSignal)
      .combineLatest(i18n.locale)
      .mapDistinct { case ((((value, disabled), readOnly), label), locale) =>
        Option.when(value.nonEmpty && !disabled && !readOnly)(KitLabels.of(locale).clearField(label))
      }
      .prompt
      .render {
        case Some(label) => boxButton(Icon.Close, label, port.edit("").andThen(KitDom.focus(port.id)), "mp-input-clear")
        case None        => UI.empty
      }
end FieldChrome
