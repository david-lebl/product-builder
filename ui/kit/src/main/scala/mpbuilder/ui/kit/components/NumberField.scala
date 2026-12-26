package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.{FieldPort, Rule}
import mpbuilder.ui.kit.i18n.AppI18n

/** Number field. It holds the typed text, so `12,` or an empty field survives typing; the field's rule
  * (`Rule.int`, `Rule.decimal`) turns it into a number. Accepts a decimal comma and a decimal dot.
  *
  * {{{
  * NumberField(quantity, t("qty"))(_.whole, _.step(50, min = 50), _.suffix <-- t("pcs"))
  * NumberField(width, t("width"))(_.step(0.5, min = 1), _.suffix := "mm")
  * }}}
  */
object NumberField:

  /** What the −/+ buttons and the arrow keys do. */
  final private[components] case class Step(
      by: BigDecimal,
      min: Option[BigDecimal],
      max: Option[BigDecimal],
      hasButtons: Boolean
  )

  final case class Options private[NumberField] (
      private[NumberField] val field: FieldConfig = FieldConfig(),
      private[NumberField] val format: InputFormat = InputFormat.decimal,
      private[NumberField] val stepping: Option[Step] = None
  ) extends FieldOptions[Options]:
    protected def withField(change: FieldConfig => FieldConfig): Options = copy(field = change(field))

    /** Accepts digits only. */
    def whole: Options = copy(format = InputFormat.digits)

    /** Accepts a minus sign too. */
    def negative: Options = copy(format = InputFormat.signed)

    /** Adds −/+ buttons, and the up and down arrow keys, which change the value by `by` within the limits. The limits do
      * not check typed values: that is the field's rule.
      */
    def step(by: BigDecimal, min: BigDecimal | Null = null, max: BigDecimal | Null = null): Options =
      withStep(by, min, max, hasButtons = true)

    /** [[step]] with the arrow keys only, for places too narrow for the buttons. */
    def arrowStep(by: BigDecimal, min: BigDecimal | Null = null, max: BigDecimal | Null = null): Options =
      withStep(by, min, max, hasButtons = false)

    private def withStep(by: BigDecimal, min: BigDecimal | Null, max: BigDecimal | Null, hasButtons: Boolean) =
      copy(stepping = Some(Step(by, limit(min), limit(max), hasButtons)))

    private def limit(value: BigDecimal | Null): Option[BigDecimal] = value match
      case n: BigDecimal => Some(n)
      case _             => None
  end Options

  def apply(port: FieldPort[String], label: Live[String])(mods: KitMod[Options]*)(using
      i18n: AppI18n[?]
  ): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    val name       = label.signal
    val editable   = FieldChrome.editable(o.field)

    def move(step: Step, direction: Int): Unit =
      val raw   = port.raw.peek()
      val comma = raw.contains(',') || (!raw.contains('.') && i18n.locale.peek().code == "cs")
      stepped(raw, step, direction, comma).foreach(port.edit)

    def buttons(step: Step): UI =
      child.maybe <-- editable.map(
        Option.when(_)(
          span(
            cls := "mp-input-steps",
            FieldChrome.boxButton(Val(Icon.Minus), FieldChrome.named(name)(_.decrease(_)))(move(step, -1)),
            FieldChrome.boxButton(Val(Icon.Plus), FieldChrome.named(name)(_.increase(_)))(move(step, 1))
          )
        )
      )

    def arrows(step: Step): UI =
      onKeyDown.compose(_.filterWith(editable)) --> { e =>
        val direction = e.key match
          case "ArrowUp"   => 1
          case "ArrowDown" => -1
          case _           => 0
        if direction != 0 then
          e.preventDefault()
          move(step, direction)
      }

    FieldChrome.shell(
      port,
      name,
      // The buttons come last, so that a unit stays next to its number.
      o.stepping
        .filter(_.hasButtons)
        .fold(o.field)(step => o.field.copy(trailing = o.field.trailing :+ buttons(step))),
      control = input(
        typ := "text",
        // The number keyboards of phones have no minus sign.
        inputMode := (if o.format eq InputFormat.digits then "numeric"
                      else if o.format eq InputFormat.signed then "text"
                      else "decimal"),
        cls := "mp-input-number",
        FieldChrome.control(port, name, o.field),
        FieldChrome.text(port, o.field, Some(o.format)),
        o.stepping.fold(UI.empty)(arrows),
        extra
      )
    )
  end apply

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
