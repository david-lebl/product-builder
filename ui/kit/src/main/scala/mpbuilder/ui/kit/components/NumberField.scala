package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.NumberField.{Chars, Step}
import mpbuilder.ui.kit.form.{FieldPort, Rule}
import mpbuilder.ui.kit.i18n.AppI18n

/** Number field. It holds the typed text, so `12,` or an empty field survives typing; the field's rule
  * (`Rule.int`, `Rule.decimal`) turns it into a number. Accepts a decimal comma and a decimal dot.
  *
  * {{{
  * NumberField(quantity, t("qty")).whole.step(50, min = 50).suffix(t("pcs")).ui
  * NumberField(width, t("width")).step(BigDecimal("0.5"), min = 1).suffix("mm").ui
  * }}}
  */
final case class NumberField private (
    port: FieldPort[String],
    options: FieldOptions,
    chars: Chars,
    stepping: Option[Step],
    enterAction: Option[Unit < Async]
) extends FieldBuilder[NumberField]:

  protected def withOptions(change: FieldOptions => FieldOptions): NumberField = copy(options = change(options))

  /** Accepts digits only. */
  def whole: NumberField = copy(chars = Chars.Whole)

  /** Accepts a minus sign too. */
  def negative: NumberField = copy(chars = Chars.Signed)

  /** Adds −/+ buttons, and the up and down arrow keys, which change the value by `by` within the limits. The limits do
    * not check typed values: that is the field's rule.
    */
  def step(by: BigDecimal, min: BigDecimal | Null = null, max: BigDecimal | Null = null): NumberField =
    copy(stepping = Some(Step(by, Option(min).map(_.nn), Option(max).map(_.nn))))

  /** Runs on Enter. Inside a `form` use its `onSubmit` instead. */
  def onEnter(action: => Unit < Async): NumberField = copy(enterAction = Some(Sync.defer(action)))

  /** [[step]] with the arrow keys only, for places too narrow for the buttons. */
  def arrowStep(by: BigDecimal, min: BigDecimal | Null = null, max: BigDecimal | Null = null): NumberField =
    copy(stepping = step(by, min, max).stepping.map(_.copy(buttons = false)))

  def ui(using i18n: AppI18n[?]): UI =
    FieldChrome.shell(
      port,
      // The buttons come last, so that a unit stays next to its number.
      stepping.filter(_.buttons).fold(options)(step => options.copy(trailing = options.trailing :+ stepButtons(step))),
      control = FieldChrome.control(port, options) { s =>
        val e = input
          .value(s.value)
          .placeholder(s.placeholder)
          .disabled(s.disabled)
          .readOnly(s.readOnly)
          .inputFilter(chars.filter)
          .onInput(port.edit)
        val wired  = FieldChrome.wire(e, port, options, s).cssClass("mp-input-number").onBlur(port.blur)
        val arrows = stepping.filter(_ => !s.readOnly)
        if arrows.isEmpty && enterAction.isEmpty then wired
        else
          val base = if arrows.isEmpty then wired else wired.preventScrollKeys
          FieldChrome.onKeys(base) {
            case Keyboard.ArrowUp if arrows.isDefined    => arrows.fold(Kyo.unit)(move(_, 1))
            case Keyboard.ArrowDown if arrows.isDefined  => arrows.fold(Kyo.unit)(move(_, -1))
            case Keyboard.Enter if enterAction.isDefined => enterAction.getOrElse(Kyo.unit)
          }
      }
    )

  private def stepButtons(step: Step)(using AppI18n[?]): UI =
    UI.when(options.disabled.asSignal.combineLatest(options.readOnly.asSignal).map((d, r) => !d && !r))(
      span.cssClass("mp-input-steps")(
        FieldChrome
          .named(options)((l, label) => l.decrease(label))
          .render(FieldChrome.boxButton(Icon.Minus, _, move(step, -1))),
        FieldChrome
          .named(options)((l, label) => l.increase(label))
          .render(FieldChrome.boxButton(Icon.Plus, _, move(step, 1)))
      )
    )

  private def move(step: Step, direction: Int)(using i18n: AppI18n[?]): Unit < Async =
    port.raw.current.map { raw =>
      i18n.locale.current.map { locale =>
        val comma = raw.contains(',') || (!raw.contains('.') && locale.code == "cs")
        NumberField.stepped(raw, step, direction, comma).fold(Kyo.unit: Unit < Async)(port.edit)
      }
    }
end NumberField

object NumberField:

  /** The characters a number field accepts. */
  enum Chars derives CanEqual:
    case Whole, Decimal, Signed

    private[components] def filter: InputFilter = this match
      case Whole   => InputFilter.Digits
      case Decimal => InputFilter.Decimal
      case Signed  => InputFilter.Allowed("-0123456789.,")

  final case class Step(by: BigDecimal, min: Option[BigDecimal], max: Option[BigDecimal], buttons: Boolean = true)

  def apply(port: FieldPort[String], label: Prop[String]): NumberField =
    NumberField(port, FieldOptions(label), Chars.Decimal, None, None)

  /** The text after a step; `None` when the current text is not a number or already at the limit. */
  private[components] def stepped(raw: String, step: Step, direction: Int, comma: Boolean): Option[String] =
    val current = if raw.isBlank then Some(BigDecimal(0)) else Rule.parseDecimal(raw)
    current.flatMap { from =>
      val moved   = from + step.by * direction
      val low     = step.min.fold(moved)(moved.max)
      val limited = step.max.fold(low)(low.min)
      Option.when(limited != from || raw.isBlank) {
        val text = limited.bigDecimal.stripTrailingZeros.toPlainString
        if comma then text.replace('.', ',') else text
      }
    }
end NumberField
