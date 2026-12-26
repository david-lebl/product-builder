package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.theme.KitTheme.*

/** Determinate (`0..100`) and indeterminate progress bar. */
object ProgressBar:

  enum Tone derives CanEqual:
    case Brand, Emerald, Amber, Rose

    def cssClass: String = this match
      case Brand   => "mp-progress-brand"
      case Emerald => "mp-progress-emerald"
      case Amber   => "mp-progress-amber"
      case Rose    => "mp-progress-rose"

  def render(
      value: Option[Double],
      label: Option[Node] = None,
      valueText: Option[String] = None,
      tone: Tone = Tone.Brand,
      compact: Boolean = false
  ): Node =
    val clamped = value.map(v => math.max(0.0, math.min(100.0, v)))
    val trackCls = if compact then "mp-progress-track mp-progress-track-sm" else "mp-progress-track"

    div(
      cls := "mp-progress-wrap",
      if label.isDefined || valueText.isDefined then
        div(
          rowBetween,
          label.map(l => span(smallText, fontWeight := "600", l)).getOrElse(emptyNode),
          valueText.map(vt => span(smallText, fontWeight := "700", vt)).getOrElse(emptyNode)
        )
      else emptyNode,
      div(
        cls  := trackCls,
        role := "progressbar",
        clamped.map(v => aria.valueNow := v).getOrElse(emptyMod),
        aria.valueMin := 0.0,
        aria.valueMax := 100.0,
        clamped match
          case Some(pct) =>
            div(cls := s"mp-progress-fill ${tone.cssClass}", width := s"${pct}%")
          case None =>
            div(cls := s"mp-progress-fill ${tone.cssClass} mp-progress-indet")
      )
    )

/** Threshold-colored utilization meter (e.g., credit limit usage, storage quota). */
object Meter:

  def render(
      value: Double,
      max: Double = 100.0,
      warnAt: Double = 75.0,
      dangerAt: Double = 95.0,
      label: Option[Node] = None,
      valueText: Option[String] = None,
      compact: Boolean = false
  ): Node =
    val pct = if max <= 0.0 then 0.0 else math.max(0.0, math.min(100.0, (value / max) * 100.0))
    val tone =
      if pct >= dangerAt then ProgressBar.Tone.Rose
      else if pct >= warnAt then ProgressBar.Tone.Amber
      else ProgressBar.Tone.Emerald
    ProgressBar.render(Some(pct), label = label, valueText = valueText, tone = tone, compact = compact)
end Meter
