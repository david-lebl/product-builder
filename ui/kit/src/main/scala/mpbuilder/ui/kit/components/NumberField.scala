package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.{Field, LinkedField, Rule}
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom
import zio.*

/** Number input: a filtered text input, so the caret stays put and a decimal comma works. The raw value stays the text
  * typed; the field's rule (`Rule.int`, `Rule.decimal`) parses it.
  *
  * Arrow Up / Down step the value within [[min]] and [[max]]. The bounds only limit stepping: what counts as valid is
  * up to the rule.
  */
final case class NumberField private (
    private val binding: Binding[String],
    protected val settings: FieldSettings = FieldSettings(),
    private val decimals: Boolean = false,
    private val negative: Boolean = false,
    private val lower: Signal[Option[BigDecimal]] = Val(None),
    private val upper: Signal[Option[BigDecimal]] = Val(None),
    private val increment: BigDecimal = BigDecimal(1),
    private val withButtons: Boolean = false,
    private val hint: Signal[String] = Val(""),
    private val before: Option[Signal[String]] = None,
    private val after: Option[Signal[String]] = None,
    private val enter: Option[() => UIO[Unit]] = None,
    private val extraMods: Seq[Mod[Input]] = Nil
) extends FieldBuilder[NumberField]:

  protected def withSettings(settings: FieldSettings): NumberField = copy(settings = settings)

  /** Accepts a decimal separator (`.` or `,`). */
  def decimal: NumberField = copy(decimals = true)

  /** Accepts a leading minus. */
  def signed: NumberField = copy(negative = true)

  def min(bound: Live[BigDecimal]): NumberField = copy(lower = Live.signal(bound).map(Some(_)))
  def max(bound: Live[BigDecimal]): NumberField = copy(upper = Live.signal(bound).map(Some(_)))
  def step(by: BigDecimal): NumberField         = copy(increment = by)

  /** Shows − / + buttons. */
  def stepper: NumberField = copy(withButtons = true)

  def placeholder(text: Text): NumberField = copy(hint = Live.signal(text))
  def prefix(text: Text): NumberField      = copy(before = Some(Live.signal(text)))

  /** The unit (`mm`, `ks`, `Kč`). */
  def suffix(text: Text): NumberField = copy(after = Some(Live.signal(text)))

  /** Runs on Enter instead of submitting the surrounding form. */
  def onEnter(program: => UIO[Unit]): NumberField = copy(enter = Some(() => program))

  /** Anything else for the native `<input>`. */
  def mods(mods: Mod[Input]*): NumberField = copy(extraMods = extraMods ++ mods)

  def ui(using i18n: AppI18n[?]): HtmlElement =
    FieldChrome.render(binding.id, settings, binding.issue)(
      before.map(text => span(cls := "mp-input-addon", child.text <-- text)),
      Option.when(withButtons)(stepButton(-1, Icon.Minus, _.decrease, lower.combineWithFn(number)(atBound(_ >= _)))),
      input(
        typ := "text",
        cls := "mp-input-native",
        cls := (if withButtons then "mp-input-centered" else ""),
        FieldChrome.control(binding.id, settings, binding.issue),
        L.placeholder <-- hint,
        L.readOnly <-- settings.readOnly,
        L.autoComplete := "off",
        filter.modifier,
        controlled(value <-- binding.value, onInput.mapToValue.runWith(binding.set)),
        onBlur.run(binding.blur),
        onKeyDown.filter(_.key == "Enter").run(binding.commit),
        onKeyDown.filter(ev => ev.key == "ArrowUp" || ev.key == "ArrowDown").preventDefault.runWith { ev =>
          stepBy(if ev.key == "ArrowUp" then 1 else -1)
        },
        enter.map(program => onKeyDown.filter(_.key == "Enter").preventDefault.run(program())),
        extraMods
      ),
      after.map(text => span(cls := "mp-input-addon", child.text <-- text)),
      Option.when(withButtons)(stepButton(1, Icon.Plus, _.increase, upper.combineWithFn(number)(atBound(_ <= _))))
    )

  private def filter: InputFilter = (decimals, negative) match
    case (true, true)   => InputFilter.SignedDecimal
    case (true, false)  => InputFilter.Decimal
    case (false, true)  => InputFilter.SignedDigits
    case (false, false) => InputFilter.Digits

  private def number: Signal[Option[BigDecimal]] = binding.value.map(Rule.decimal(_).toOption)

  private def atBound(reached: (BigDecimal, BigDecimal) => Boolean)(
      bound: Option[BigDecimal],
      current: Option[BigDecimal]
  ): Boolean = bound.zip(current).exists(reached.tupled)

  private def stepButton(direction: Int, icon: Icon, name: KitLabels => String, atEnd: Signal[Boolean])(using
      i18n: AppI18n[?]
  ): HtmlElement =
    button(
      typ := "button",
      cls := "mp-input-action",
      aria.label <-- i18n.locale.map(locale => name(KitLabels.of(locale))),
      attr("aria-controls") := binding.id,
      L.disabled <-- atEnd.combineWithFn(settings.disabled, settings.readOnly)(_ || _ || _),
      onClick.run(stepBy(direction)),
      Icons(icon, 13)
    )

  /** One step from the current number; blank or unreadable input becomes the lower bound (or 0). */
  private def stepBy(direction: Int): UIO[Unit] =
    val low     = lower.unsafeCurrent
    val blocked = settings.disabled.unsafeCurrent || settings.readOnly.unsafeCurrent
    val next    = number.unsafeCurrent match
      case Some(n) => n + increment * direction
      case None    => low.getOrElse(BigDecimal(0))
    val fromLow = low.fold(next)(next.max)
    val inRange = upper.unsafeCurrent.fold(fromLow)(fromLow.min)
    ZIO.unlessDiscard(blocked)(binding.set(format(inRange)) *> binding.commit)

  private def format(n: BigDecimal): String =
    val text = n.bigDecimal.stripTrailingZeros.toPlainString
    if binding.value.unsafeCurrent.contains(',') then text.replace('.', ',') else text

object NumberField:

  def apply(field: Field[String, ?]): NumberField      = new NumberField(Binding.field(field))
  def linked(link: LinkedField[?]): NumberField        = new NumberField(Binding.linked(link)).mods(link.follow)
  def of(ref: VarRef[String], id: String): NumberField = new NumberField(Binding.ref(ref, id))
  def controlled(value: Signal[String], onEdit: String => UIO[Unit], id: String): NumberField =
    new NumberField(Binding(id, value, onEdit))
