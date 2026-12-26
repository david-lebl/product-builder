package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import mpbuilder.ui.kit.components.Icons.Icon

/** How far something has come, e.g. an order. It only shows the steps; they cannot be clicked.
  *
  * {{{
  * Stepper(t("order-progress"), current = 2)(Seq(t("placed"), t("checked"), t("printed"), t("delivered"))).ui
  * }}}
  */
final case class Stepper private (
    label: Prop[String],
    current: Int,
    steps: Seq[Prop[String]],
    currentTone: Tone
) extends ToneBuilder[Stepper]:

  /** The colour of the current step: `Warning` while it is on hold, `Danger` when it failed. */
  def tone(value: Tone): Stepper = copy(currentTone = value)

  def ui: UI =
    EventRoot(
      label.asSignal.render(name =>
        ol.cssClass("mp-stepper")
          .aria("label", name)(
            steps.zipWithIndex.map { (step, index) =>
              val done   = index < current
              val active = index == current
              val state  =
                if done then "mp-step-done" else if active then s"mp-step-now mp-step-${currentTone.css}" else ""
              val item = li.cssClass(s"mp-step $state".trim)
              (if active then item.aria("current", "step") else item) (
                span.cssClass("mp-step-dot")(
                  if done then Icons(Icon.Check, 13)
                  else if active && (currentTone == Tone.Warning || currentTone == Tone.Danger) then "!"
                  else (index + 1).toString
                ),
                span.cssClass("mp-step-label")(step.asText)
              )
            }*
          )
      )
    )
end Stepper

object Stepper:
  /** `current` counts from 0; the number of steps means that all are done. */
  def apply(label: Prop[String], current: Int)(steps: Seq[Prop[String]]): Stepper =
    new Stepper(label, current, steps, Tone.Brand)
