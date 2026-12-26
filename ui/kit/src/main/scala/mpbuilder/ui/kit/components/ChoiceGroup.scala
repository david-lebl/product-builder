package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.mpkit.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.AppI18n

/** One option of a [[ChoiceGroup]].
  *
  * {{{
  * ChoiceItem(speed, t("express")).badge(Badges.badge("+35%", BadgeTone.Amber)).details(p(t("express-note")))
  * }}}
  */
final case class ChoiceItem[+A] private (
    value: A,
    label: Prop[String],
    isDisabled: Boolean,
    start: UI,
    end: UI,
    visual: Option[UI],
    more: UI
):
  def disabled(value: Boolean): ChoiceItem[A] = copy(isDisabled = value)
  def icon(value: Icon): ChoiceItem[A]        = copy(start = Icons(value, 14))

  /** Small content after the label, e.g. a price. */
  def badge(content: UI): ChoiceItem[A] = copy(end = content)

  /** A number after the label. */
  def count(value: Int): ChoiceItem[A] = badge(span(value.toString).cssClass("mp-count-pill"))

  /** Shown in place of the label; screen readers say its text. */
  def shown(content: UI): ChoiceItem[A] = copy(visual = Some(content))

  /** Content under the label. Only for the card and list looks. */
  def details(content: UI*): ChoiceItem[A] = copy(more = UI.fragment(content*))

object ChoiceItem:
  def apply[A](value: A, label: Prop[String]): ChoiceItem[A] =
    new ChoiceItem(value, label, isDisabled = false, start = UI.empty, end = UI.empty, visual = None, more = UI.empty)

/** `List`: round or square boxes with text. `Cards`: boxes with a description. `Pills`: a row that wraps, for short
  * options. `Segmented`: one joined bar, for two to five short options.
  */
enum ChoiceLook derives CanEqual:
  case List, Cards, Pills, Segmented

/** A choice between options that are all visible: radio buttons (one of them) or, made by [[CheckboxGroup]], checkboxes
  * (any number). With more than about seven options use `SelectField` or `ComboBox`.
  *
  * {{{
  * ChoiceGroup(session.payment, t("payment"))(PaymentMethod.values.toSeq)(m => t(m.key)).cards.ui
  * ChoiceGroup.of(speed, t("speed"))(tiers.map(s => ChoiceItem(s, name(s)).badge(surcharge(s)))).cards.ui
  * CheckboxGroup(roles, t("roles"))(EmployeeRole.values.toSeq)(_.toString).pills.ui
  * }}}
  *
  * The options are native inputs in every look, so arrow keys, Space, labels and screen readers work as everywhere else.
  * To run an action, use a `Button`, [[Chip]] or [[CardButton]] instead: these only look similar.
  */
final case class ChoiceGroup[Raw, A] private[components] (
    port: FieldPort[Raw],
    options: FieldOptions,
    choices: Signal[Seq[ChoiceItem[A]]],
    mode: ChoiceMode[Raw, A],
    look: ChoiceLook,
    isFullWidth: Boolean,
    otherLabel: Option[Prop[String]]
) extends FieldBuilder[ChoiceGroup[Raw, A]]:

  protected def withOptions(change: FieldOptions => FieldOptions): ChoiceGroup[Raw, A] =
    copy(options = change(options))

  def look(value: ChoiceLook): ChoiceGroup[Raw, A] = copy(look = value)
  def cards: ChoiceGroup[Raw, A]                   = look(ChoiceLook.Cards)
  def pills: ChoiceGroup[Raw, A]                   = look(ChoiceLook.Pills)
  def segmented: ChoiceGroup[Raw, A]               = look(ChoiceLook.Segmented)

  /** Stretches the options of the pill and segmented looks over the whole width. */
  def fullWidth: ChoiceGroup[Raw, A] = copy(isFullWidth = true)

  /** Shows a chosen option with this text while the value is none of the options, e.g. "Custom" for a typed size. */
  def otherwise(label: Prop[String]): ChoiceGroup[Raw, A] = copy(otherLabel = Some(label))

  def ui(using AppI18n[?]): UI =
    val classes = List(
      "mp-choices",
      s"mp-choices-${look.toString.toLowerCase}",
      if options.size == FieldSize.Sm then "mp-choices-sm" else "",
      if isFullWidth then "mp-choices-full" else ""
    ).filter(_.nonEmpty).mkString(" ")
    FieldChrome.group(
      port,
      options,
      FieldChrome.controlWith(port, options, choices) { (s, all) =>
        val base = FieldChrome.describe(div.id(port.id).cssClass(classes), port, options, s)
        val role = if mode.multiple then base.role("group") else base.role("radiogroup")
        val name = if options.labelHidden then role else role.aria("labelledby", FieldChrome.labelId(port.id))
        val asks = if options.required && !mode.multiple then name.aria("required", "true") else name
        asks(
          UI.fragment(all.map(c => option(all, c, mode.isOn(s.value, c.value), s.disabled || s.readOnly))*),
          otherLabel
            .filter(_ => !all.exists(c => mode.isOn(s.value, c.value)))
            .fold(UI.empty)(l => span.cssClass("mp-choice mp-choice-other")(span(l.asSignal)))
        )
      }
    )

  private def option(all: Seq[ChoiceItem[A]], choice: ChoiceItem[A], on: Boolean, blocked: Boolean): UI =
    val off                                = blocked || choice.isDisabled
    def pick(value: Boolean): Unit < Async =
      // The current value, not the rendered one: a second click may come before the first is rendered.
      KitDom.whileChecking(port.id)(port.raw.current.map(raw => port.edit(mode.edit(raw, choice.value, value))))(
        port.raw.current.map(raw => all.map(c => mode.isOn(raw, c.value)))
      )
    val box: UI =
      if mode.multiple then checkbox.checked(on).disabled(off).onChange(pick).onBlur(port.blur)
      else
        // As a property: kyo-ui parses the HTML of a render before it knows whether it needs it, and inside a form the
        // browser counts the parsed buttons to the group of the same name, which takes the choice from the shown ones.
        radio
          .domProp("name", port.id)
          .checked(on)
          .disabled(off)
          .onChange(v => if v then pick(true) else Kyo.unit)
          .onBlur(port.blur)
    label.cssClass("mp-choice")(
      box,
      span.cssClass("mp-choice-body")(
        span.cssClass("mp-choice-main")(
          choice.start,
          choice.visual.getOrElse(span(choice.label.asSignal).cssClass("mp-choice-label")),
          choice.end
        ),
        choice.more
      )
    )
end ChoiceGroup

object ChoiceGroup:

  /** One of `values`. `text` is the name of an option. */
  def apply[A](port: FieldPort[A], label: Prop[String])(values: Prop[Seq[A]])(text: A => Prop[String])(using
      CanEqual[A, A]
  ): ChoiceGroup[A, A] =
    of(port, label)(named(values, text))

  /** One of `choices`, which can have icons, badges and descriptions. */
  def of[A](port: FieldPort[A], label: Prop[String])(choices: Prop[Seq[ChoiceItem[A]]])(using
      CanEqual[A, A]
  ): ChoiceGroup[A, A] =
    make(port, label, choices, ChoiceMode(multiple = false, _ == _, (_, a, _) => a))

  /** A choice that starts empty. With `Rule.chosen` it must be made. */
  def optional[A](port: FieldPort[Option[A]], label: Prop[String])(choices: Prop[Seq[ChoiceItem[A]]])(using
      CanEqual[A, A]
  ): ChoiceGroup[Option[A], A] =
    make(port, label, choices, ChoiceMode(multiple = false, (raw, a) => raw.exists(_ == a), (_, a, _) => Some(a)))

  private[components] def make[Raw, A](
      port: FieldPort[Raw],
      label: Prop[String],
      choices: Prop[Seq[ChoiceItem[A]]],
      mode: ChoiceMode[Raw, A]
  ): ChoiceGroup[Raw, A] =
    val all: Signal[Seq[ChoiceItem[A]]] = choices match
      case signal: Signal[?] => signal.asInstanceOf[Signal[Seq[ChoiceItem[A]]]]
      case plain             => Signal.initConst(plain.asInstanceOf[Seq[ChoiceItem[A]]])
    new ChoiceGroup(port, FieldOptions(label), all, mode, ChoiceLook.List, isFullWidth = false, otherLabel = None)

  private[components] def named[A](values: Prop[Seq[A]], text: A => Prop[String]): Prop[Seq[ChoiceItem[A]]] =
    values match
      case signal: Signal[?] => signal.asInstanceOf[Signal[Seq[A]]].map(_.map(a => ChoiceItem(a, text(a))))
      case plain             => plain.asInstanceOf[Seq[A]].map(a => ChoiceItem(a, text(a)))
end ChoiceGroup

/** Any number of options, each with a checkbox: a [[ChoiceGroup]] whose value is a set. */
object CheckboxGroup:

  def apply[A](port: FieldPort[Set[A]], label: Prop[String])(values: Prop[Seq[A]])(text: A => Prop[String])(using
      CanEqual[A, A]
  ): ChoiceGroup[Set[A], A] =
    of(port, label)(ChoiceGroup.named(values, text))

  def of[A](port: FieldPort[Set[A]], label: Prop[String])(choices: Prop[Seq[ChoiceItem[A]]])(using
      CanEqual[A, A]
  ): ChoiceGroup[Set[A], A] =
    ChoiceGroup.make(
      port,
      label,
      choices,
      ChoiceMode(multiple = true, _.contains(_), (chosen, a, on) => if on then chosen + a else chosen - a)
    )

/** How the value of a group and its options belong together. */
final private[components] case class ChoiceMode[Raw, A](
    multiple: Boolean,
    isOn: (Raw, A) => Boolean,
    edit: (Raw, A, Boolean) => Raw
)
