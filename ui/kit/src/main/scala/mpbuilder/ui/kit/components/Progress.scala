package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.Style.{Prop as _, *}
import mpbuilder.ui.kit.components.Progress.State

/** A bar that shows how much of a job is done, or that it is running when that is not known.
  *
  * {{{
  * Progress(t("upload")).percent(sent).ui
  * Progress(t("checking")).ui
  * }}}
  *
  * The label is for screen readers; put visible text next to the bar.
  */
final case class Progress private (label: Prop[String], done: Prop[Option[Int]], barTone: Tone)
    extends ToneBuilder[Progress]:

  def tone(value: Tone): Progress = copy(barTone = value)

  /** From 0 to 100. */
  def percent(value: Int): Progress         = copy(done = Some(value))
  def percent(value: Signal[Int]): Progress = copy(done = value.map(Option(_)))

  def ui: UI =
    val state = label.asSignal.combineLatest(done.asSignal).map(State(_, _))
    state.render { case State(name, value) =>
      val track = div.cssClass(s"mp-progress mp-progress-${barTone.css}").role("progressbar").aria("label", name)
      value.map(_.max(0).min(100)) match
        case Some(n) =>
          track.aria("valuemin" -> "0", "valuemax" -> "100", "valuenow" -> n.toString)(
            div.cssClass("mp-progress-fill").style(Style.width(n.pct))
          )
        case None => track(div.cssClass("mp-progress-fill mp-progress-running"))
    }

object Progress:
  private final case class State(label: String, done: Option[Int])
  private object State:
    given CanEqual[State, State] = CanEqual.derived

  def apply(label: Prop[String]): Progress = new Progress(label, None, Tone.Brand)

/** A turning circle for a short wait without a known shape. When the shape of the result is known use [[Skeleton]]. */
object Spinner:
  /** `label` is read by screen readers and shown next to the circle. */
  def apply(label: Prop[String]): UI =
    div
      .cssClass("mp-spinner-row")
      .role("status")(
        span.cssClass("mp-spinner").aria("hidden", "true"),
        span(label.asSignal)
      )
