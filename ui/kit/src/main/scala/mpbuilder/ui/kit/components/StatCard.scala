package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.mpkit.*
import mpbuilder.ui.kit.components.Icons.Icon

/** One number with its label, for overviews. With [[onClick]] it is a button that leads to the details.
  *
  * {{{
  * StatCard.grid(
  *   StatCard(t("on-hold"), "3").icon(Icon.Pause).warning.onClick(openOnHold).ui,
  *   StatCard(t("margin"), "42 %").note(t("before-tax")).ui
  * )
  * }}}
  */
final case class StatCard private (
    label: Prop[String],
    value: Prop[String],
    statTone: Tone,
    statIcon: Option[Icon],
    noteText: Option[Prop[String]],
    isSmall: Boolean,
    action: Option[Unit < Async]
) extends ToneBuilder[StatCard]:

  /** Colours the icon. `Danger` colours also the number, and `Success` the number of a card without an icon. */
  def tone(value: Tone): StatCard = copy(statTone = value)

  def icon(value: Icon): StatCard = copy(statIcon = Some(value))

  /** A line below the number. */
  def note(text: Prop[String]): StatCard = copy(noteText = Some(text))

  def small: StatCard = copy(isSmall = true)

  def onClick(run: => Unit < Async): StatCard = copy(action = Some(Sync.defer(run)))

  def ui: UI =
    val classes = s"mp-stat mp-stat-${statTone.css}" + (if isSmall then " mp-stat-sm" else "")
    val parts   = UI.fragment(
      span.cssClass("mp-stat-head")(
        span.cssClass("mp-stat-label")(label.asText),
        statIcon.fold(UI.empty)(i => span.cssClass("mp-stat-icon")(Icons(i, 17)))
      ),
      span.cssClass("mp-stat-value mp-num")(value.asText),
      noteText.fold(UI.empty)(text => span.cssClass("mp-stat-note")(text.asText))
    )
    action match
      case Some(run) => button.notSubmit.cssClass(s"$classes mp-stat-btn").onClick(run)(parts)
      case None      => div.cssClass(classes)(parts)
end StatCard

object StatCard:
  def apply(label: Prop[String], value: Prop[String]): StatCard =
    new StatCard(label, value, Tone.Neutral, None, None, isSmall = false, None)

  /** Cards of the same width, as many next to each other as fit. */
  def grid(cards: UI*): UI = div.cssClass("mp-stat-grid")(UI.fragment(cards*))
