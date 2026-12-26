package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import com.raquo.laminar.codecs.Codec
import com.raquo.laminar.keys.HtmlAttr
import com.raquo.laminar.tags.HtmlTag
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import org.scalajs.dom

/** The values of the options [[ProgressBar]] and [[Meter]] share; [[BarOptions]] sets them. */
final case class BarConfig(
    max: Signal[Double] = Val(1.0),
    text: Option[Signal[String]] = None,
    tone: Signal[Tone] = Val(Tone.Info),
    labelHidden: Boolean = false,
    valueHidden: Boolean = false,
    isSmall: Boolean = false
)

/** The options [[ProgressBar]] and [[Meter]] share, written `_.option` in the component's argument list. */
trait BarOptions[Self]:
  protected def withBar(change: BarConfig => BarConfig): Self

  /** The value of a full bar, 1 by default. */
  def max: LiveSetting[Double, Self] = LiveSetting(v => withBar(_.copy(max = v)))

  /** The value in words, e.g. "3 of 8 files". A percentage by default. */
  def valueText: LiveSetting[String, Self] = LiveSetting(v => withBar(_.copy(text = Some(v))))

  /** `Success`, `Warning` and `Danger` also show their icon. */
  def tone: LiveSetting[Tone, Self] = LiveSetting(v => withBar(_.copy(tone = v)))

  /** Keeps the label for screen readers only. */
  def hideLabel: Self = withBar(_.copy(labelHidden = true))

  /** Keeps the value for screen readers only. */
  def hideValue: Self = withBar(_.copy(valueHidden = true))

  /** A thinner bar with smaller text, for tables and cards. */
  def small: Self = withBar(_.copy(isSmall = true))
end BarOptions

/** How far something has come, e.g. an upload. For a level that goes up and down use [[Meter]].
  *
  * {{{
  * ProgressBar(upload.map(_.fraction), t("uploading"))(_.valueText <-- sent, _.indeterminate <-- upload.map(_.isWaiting))
  * }}}
  */
object ProgressBar:

  final case class Options private[ProgressBar] (
      private[ProgressBar] val bar: BarConfig = BarConfig(),
      private[ProgressBar] val unknown: Signal[Boolean] = Val(false)
  ) extends BarOptions[Options]:
    protected def withBar(change: BarConfig => BarConfig): Options = copy(bar = change(bar))

    /** While true, it moves without a value: it is not known how long it takes. */
    def indeterminate: LiveSetting[Boolean, Options] = LiveSetting(v => copy(unknown = v))

  def apply(value: Live[Double], label: Live[String])(mods: KitMod[Options]*)(using AppI18n[?]): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    BarChrome(htmlTag[dom.HTMLElement]("progress"), value.signal, label.signal, o.bar, o.bar.tone, o.unknown, extra)
end ProgressBar

/** A level between empty and full, e.g. used capacity or a credit limit.
  *
  * {{{
  * Meter(used, t("credit"))(_.max <-- limit, _.valueText <-- usedOfLimit, _.warnFrom := 0.8, _.dangerFrom := 1)
  * }}}
  */
object Meter:

  final case class Options private[Meter] (
      private[Meter] val bar: BarConfig = BarConfig(),
      private[Meter] val limits: List[(Double, Tone)] = Nil
  ) extends BarOptions[Options]:
    protected def withBar(change: BarConfig => BarConfig): Options = copy(bar = change(bar))

    /** The part of the maximum from which it turns to `Warning`, e.g. 0.8. */
    def warnFrom: Setting[Double, Options] = Setting(v => copy(limits = limits :+ (v -> Tone.Warning)))

    /** The part of the maximum from which it turns to `Danger`. */
    def dangerFrom: Setting[Double, Options] = Setting(v => copy(limits = limits :+ (v -> Tone.Danger)))

  def apply(value: Live[Double], label: Live[String])(mods: KitMod[Options]*)(using AppI18n[?]): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    val level      = value.signal
    val tone       = Signal.combineWithFn(level, o.bar.max, o.bar.tone) { (now, max, usual) =>
      o.limits.filter((from, _) => BarChrome.part(now, max) >= from).maxByOption(_._1).fold(usual)(_._2)
    }
    BarChrome(htmlTag[dom.HTMLElement]("meter"), level, label.signal, o.bar, tone, Val(false), extra)
end Meter

private[components] object BarChrome:

  /** Null removes an attribute. */
  private def optional(name: String): HtmlAttr[Option[String]] = htmlAttr(
    name,
    new Codec[Option[String], String]:
      def encode(value: Option[String]): String = value.getOrElse(null)
      def decode(raw: String): Option[String]   = Option(raw)
  )
  private val valueNow  = optional("value")
  private val valueText = optional("aria-valuetext")
  private val maximum   = optional("max")

  def part(value: Double, max: Double): Double = if max > 0 then value / max else 0

  def apply(
      control: HtmlTag[dom.HTMLElement],
      value: Signal[Double],
      label: Signal[String],
      c: BarConfig,
      tone: Signal[Tone],
      unknown: Signal[Boolean],
      extra: UI
  )(using i18n: AppI18n[?]): HtmlElement =
    val filled = value.combineLatest(c.max).map(part(_, _))
    val text   = c.text.getOrElse(filled.combineLatest(i18n.locale).map { (part, locale) =>
      KitLabels.of(locale).percent((part * 100).round.toInt)
    })
    val shownText = unknown.combineLatest(text).map((hide, words) => Option.when(!hide)(words)).distinct
    val shownTone = tone.distinct
    div(
      cls := "mp-bar",
      cls := (if c.isSmall then "mp-bar-sm" else ""),
      cls <-- shownTone.map(_.cssClass),
      if c.labelHidden && c.valueHidden then UI.empty
      else
        div(
          cls         := "mp-bar-head",
          aria.hidden := true, // the control says both
          span(cls := "mp-bar-label", if c.labelHidden then UI.empty else child.text <-- label),
          if c.valueHidden then UI.empty
          else
            span(
              cls := "mp-bar-value",
              child.maybe <-- shownTone.map { t =>
                Option.when(t != Tone.Info && t != Tone.Neutral)(Icons(t.icon, 14))
              },
              child.text <-- shownText.map(_.getOrElse(""))
            )
        )
      ,
      control(
        cls := "mp-bar-track",
        aria.label <-- label,
        maximum := Some("1"),
        valueNow <-- filled
          .combineLatest(unknown)
          .map((part, hide) => Option.when(!hide)(part.max(0).min(1).toString))
          .distinct,
        valueText <-- shownText,
        extra
      )
    )
  end apply
end BarChrome
