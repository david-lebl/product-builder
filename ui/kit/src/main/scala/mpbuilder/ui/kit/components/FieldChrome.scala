package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.{FieldIssue, FieldPort}
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import org.scalajs.dom

/** `Md` (40 px) for forms, `Sm` (32 px) for toolbars and tables. */
enum FieldSize derives CanEqual:
  case Sm, Md

/** Tone of a [[FieldMessage]]. Errors are [[FieldIssue]]s of the field itself. */
enum MessageTone derives CanEqual:
  case Info, Warning, Success

/** A message under a field that does not stop a submit, e.g. "Company found". */
final case class FieldMessage(tone: MessageTone, text: Live[String])

/** The values of the options all field components share; [[FieldOptions]] sets them. */
final case class FieldConfig(
    labelHidden: Boolean = false,
    required: Boolean = false,
    placeholder: Signal[String] = Val(""),
    help: Option[Signal[String]] = None,
    keepHelp: Boolean = false,
    tooltip: Option[Signal[String]] = None,
    leading: Seq[UI] = Nil,
    trailing: Seq[UI] = Nil,
    disabled: Signal[Boolean] = Val(false),
    readOnly: Signal[Boolean] = Val(false),
    loading: Signal[Boolean] = Val(false),
    message: Signal[Option[FieldMessage]] = Val(None),
    counter: Option[Int] = None,
    size: FieldSize = FieldSize.Md,
    compact: Boolean = false
)

/** The options all field components share, written `_.option` in the component's argument list. */
trait FieldOptions[Self]:
  protected def withField(change: FieldConfig => FieldConfig): Self

  /** Marks the label with `*`. The marker only: the check itself is the field's rule. */
  def required: Self = withField(_.copy(required = true))

  /** Keeps the label for screen readers only, e.g. for a search box in a toolbar. */
  def hideLabel: Self = withField(_.copy(labelHidden = true))

  /** An example value. It disappears while typing, so it never replaces the label or the help text. */
  def placeholder: LiveSetting[String, Self] = LiveSetting(v => withField(_.copy(placeholder = v)))

  /** Text under the field. An error takes its place; see [[keepHelp]]. */
  def help: LiveSetting[String, Self] = LiveSetting(v => withField(_.copy(help = Some(v))))

  /** Shows the help text also while an error shows. */
  def keepHelp: Self = withField(_.copy(keepHelp = true))

  /** A `(?)` next to the label with an explanation; not for anything needed to fill in the field. */
  def tooltip: LiveSetting[String, Self] = LiveSetting(v => withField(_.copy(tooltip = Some(v))))

  /** An icon before the value. */
  def icon: Setting[Icon, Self] = Setting(v => withField(c => c.copy(leading = c.leading :+ Icons(v, 16))))

  /** Text before the value, e.g. `+420`. */
  def prefix: LiveSetting[String, Self] =
    LiveSetting(v => withField(c => c.copy(leading = c.leading :+ span(child.text <-- v))))

  /** Text after the value, e.g. `mm`. */
  def suffix: LiveSetting[String, Self] =
    LiveSetting(v => withField(c => c.copy(trailing = c.trailing :+ span(cls := "mp-input-addon", child.text <-- v))))

  /** Content at the end of the box, e.g. a small button. */
  def action(content: UI): Self = withField(c => c.copy(trailing = c.trailing :+ content))

  /** Dimmed, not focusable, not editable. */
  def disabled: LiveSetting[Boolean, Self] = LiveSetting(v => withField(_.copy(disabled = v)))

  /** Not editable, but can be focused, selected and copied. */
  def readOnly: LiveSetting[Boolean, Self] = LiveSetting(v => withField(_.copy(readOnly = v)))

  /** Shows a spinner in the box; the value stays editable. */
  def loading: LiveSetting[Boolean, Self] = LiveSetting(v => withField(_.copy(loading = v)))

  /** A message under the field that is not an error. An error takes its place. */
  def message: LiveSetting[Option[FieldMessage], Self] = LiveSetting(v => withField(_.copy(message = v)))

  def size: Setting[FieldSize, Self] = Setting(v => withField(_.copy(size = v)))

  /** [[FieldSize.Sm]]. */
  def small: Self = size := FieldSize.Sm

  /** Does not reserve a line under the field for messages. Below it, the page moves when an error appears. */
  def compact: Self = withField(_.copy(compact = true))
end FieldOptions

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
  * All of it is built once; state only changes attributes and texts. The control is never replaced, so its caret, undo
  * history and focus survive everything.
  */
private[components] object FieldChrome:

  def messageId(fieldId: String): String         = s"$fieldId-msg"
  private def tooltipId(fieldId: String): String = s"$fieldId-tip"

  /** The id, state and ARIA attributes every control has. The box takes its colours from them (see `FieldTheme`). */
  def control(port: FieldPort[?], label: Signal[String], c: FieldConfig): UI =
    val described = messageId(port.id) +: c.tooltip.map(_ => tooltipId(port.id)).toList
    UI.fragment(
      idAttr           := port.id,
      cls              := "mp-input-native",
      aria.describedBy := described.mkString(" "),
      ariaAttr("invalid") <-- port.issue.map(_.isDefined.toString),
      dataAttr("tone") <-- c.message.map(_.fold("")(_.tone.toString.toLowerCase)),
      disabled <-- c.disabled,
      onBlur --> (_ => port.blur()),
      if c.labelHidden then aria.label <-- label else UI.empty,
      if c.required then aria.required := true else UI.empty
    )

  /** What a text control adds to [[control]]: the placeholder, read-only, and the value both ways. `format` changes the
    * typed text in place, keeping the caret (see [[InputFormat]]).
    */
  def text(port: FieldPort[String], c: FieldConfig, format: Option[InputFormat] = None): UI =
    UI.fragment(
      placeholder <-- c.placeholder,
      readOnly <-- c.readOnly,
      format.fold(UI.empty)(f => dataAttr("format") := f.name),
      controlled(
        value <-- port.raw,
        onInput.map { ev =>
          format.foreach(_.applyTo(ev.target))
          ev
        }.mapToValue --> port.edit
      )
    )

  /** The shell around `control`. `length` is the number of characters for the counter. */
  def shell(
      port: FieldPort[?],
      label: Signal[String],
      c: FieldConfig,
      control: UI,
      trailing: UI = UI.empty,
      length: Signal[Int] = Val(0),
      boxClass: String = "",
      box: UI = UI.empty
  )(using AppI18n[?]): HtmlElement =
    val small = c.size == FieldSize.Sm
    div(
      cls := "mp-field",
      if c.labelHidden then UI.empty else labelRow(port, label, c),
      div(
        cls := "mp-input-box",
        cls := (if small then "mp-input-box-sm" else ""),
        cls := boxClass,
        box,
        if c.leading.isEmpty then UI.empty else span(cls := "mp-input-addon", UI.fragment(c.leading*)),
        control,
        spinner(c),
        trailing,
        UI.fragment(c.trailing*)
      ),
      foot(port, c, length)
    )

  /** Shows inside the box of the field while it is `loading`. */
  def spinner(c: FieldConfig): UI =
    child.maybe <-- c.loading.distinct.map(Option.when(_)(span(cls := "mp-spinner", aria.hidden := true)))

  /** The line under the control: error, message or help, and the counter. */
  private def foot(port: FieldPort[?], c: FieldConfig, length: Signal[Int] = Val(0))(using AppI18n[?]): HtmlElement =
    div(
      cls := "mp-field-foot",
      cls := (if c.size == FieldSize.Sm || c.compact then "" else "mp-field-foot-reserved"),
      messageArea(port, c),
      c.counter.fold(UI.empty)(counter(length, _))
    )

  /** Where [[control]] says the description of the control is. */
  def messageArea(port: FieldPort[?], c: FieldConfig)(using AppI18n[?]): HtmlElement =
    div(idAttr := messageId(port.id), cls := "mp-field-msgs", aria.live := "polite", messages(port, c))

  /** The shell of a control made of several inputs. `control` gets the box's place. */
  def groupShell(port: FieldPort[?], label: Signal[String], c: FieldConfig, groupRole: String)(control: UI)(using
      AppI18n[?]
  ): HtmlElement =
    val described = messageId(port.id) +: c.tooltip.map(_ => tooltipId(port.id)).toList
    div(
      idAttr           := port.id,
      cls              := "mp-field",
      role             := groupRole,
      aria.describedBy := described.mkString(" "),
      ariaAttr("invalid") <-- port.issue.map(_.isDefined.toString),
      if c.required && groupRole == "radiogroup" then aria.required := true else UI.empty,
      if c.labelHidden then aria.label <-- label
      else
        UI.fragment(
          ariaAttr("labelledby") := labelId(port.id),
          div(
            cls := "mp-field-head",
            span(idAttr := labelId(port.id), cls := "mp-field-label", span(child.text <-- label), star(c)),
            hint(port, c)
          )
        )
      ,
      eventProp[dom.FocusEvent]("focusout") --> { ev =>
        val inside = (ev.currentTarget, ev.relatedTarget) match
          case (group: dom.Element, to: dom.Node) => group.contains(to)
          case _                                  => false
        if !inside then port.blur()
      },
      control,
      foot(port, c)
    )
  end groupShell

  def labelId(fieldId: String): String = s"$fieldId-label"

  def star(c: FieldConfig): UI =
    if c.required then span(cls := "mp-field-star", aria.hidden := true, "*") else UI.empty

  def hint(port: FieldPort[?], c: FieldConfig)(using AppI18n[?]): UI =
    c.tooltip.fold(UI.empty)(Tooltip.hint(tooltipId(port.id), _))

  private def labelRow(port: FieldPort[?], text: Signal[String], c: FieldConfig)(using AppI18n[?]): UI =
    div(
      cls := "mp-field-head",
      label(
        forId := port.id,
        cls   := "mp-field-label",
        span(child.text <-- text),
        star(c)
      ),
      hint(port, c)
    )

  /** Error, else message; help text when neither shows (or always with `keepHelp`). */
  private def messages(port: FieldPort[?], c: FieldConfig)(using AppI18n[?]): UI =
    val shown = port.issue.combineLatest(c.message).distinct
    UI.fragment(
      child.maybe <-- shown.map { (issue, message) =>
        issue
          .map(i => line("error", Icon.AlertTriangle, FieldIssue.text(i)))
          .orElse(message.map(m => line(m.tone.toString.toLowerCase, toneIcon(m.tone), m.text.signal)))
      },
      c.help.fold(UI.empty) { help =>
        child.maybe <-- shown
          .map((issue, message) => c.keepHelp || (issue.isEmpty && message.isEmpty))
          .distinct
          .map(Option.when(_)(span(cls := "mp-field-help", child.text <-- help)))
      }
    )

  private def toneIcon(tone: MessageTone): Icon = tone match
    case MessageTone.Info    => Icon.Info
    case MessageTone.Warning => Icon.AlertTriangle
    case MessageTone.Success => Icon.CheckCircle

  private def line(tone: String, icon: Icon, text: Signal[String]): HtmlElement =
    div(cls := s"mp-field-msg mp-field-msg-$tone", Icons(icon, 13), span(child.text <-- text))

  private def counter(length: Signal[Int], max: Int): UI =
    span(
      cls := "mp-field-count",
      cls("mp-field-count-near") <-- length.map(n => n <= max && n * 10 >= max * 9),
      cls("mp-field-count-over") <-- length.map(_ > max),
      child.text <-- length.map(n => s"$n / $max")
    )

  /** A small button in the box. Pressing it does not take the focus from the input. */
  def boxButton(icon: Signal[Icon], label: Signal[String], place: String = "")(onPress: => Unit): HtmlElement =
    button(
      typ      := "button",
      cls      := "mp-input-action",
      cls      := place,
      tabIndex := -1,
      aria.label <-- label,
      onMouseDown.preventDefault --> Observer.empty,
      onClick --> (_ => onPress),
      child <-- icon.map(Icons(_, 14))
    )

  /** Text of a label pack that includes the field's label. */
  def named(label: Signal[String])(text: (KitLabels, String) => String)(using i18n: AppI18n[?]): Signal[String] =
    label.combineLatest(i18n.locale).map((l, locale) => text(KitLabels.of(locale), l))

  /** Neither disabled nor read-only. */
  def editable(c: FieldConfig): Signal[Boolean] = c.disabled.combineLatest(c.readOnly).map((d, r) => !d && !r).distinct

  /** The clear button: shown only while there is an editable value to clear. */
  def clearButton(port: FieldPort[String], label: Signal[String], c: FieldConfig)(using AppI18n[?]): UI =
    child.maybe <-- port.raw
      .combineLatest(editable(c))
      .map((value, on) => value.nonEmpty && on)
      .distinct
      .map(Option.when(_) {
        boxButton(Val(Icon.Close), named(label)(_.clearField(_)), "mp-input-clear") {
          port.edit("")
          KitDom.focusNow(port.id)
        }
      })
end FieldChrome
