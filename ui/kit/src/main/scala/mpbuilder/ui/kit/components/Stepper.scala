package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}

/** Where a [[Step]] is. */
enum StepState(val tone: Tone) derives CanEqual:
  case Done     extends StepState(Tone.Success)
  case Current  extends StepState(Tone.Info)
  case Upcoming extends StepState(Tone.Neutral)

  /** The current step, stopped until somebody does something. */
  case Waiting extends StepState(Tone.Warning)
  case Failed  extends StepState(Tone.Danger)

final case class Step(label: Live[String], state: StepState, note: Option[Live[String]] = None)

/** The steps of a process and how far it is. Horizontal; on phones, or with `_.vertical`, below each other.
  *
  * {{{
  * Stepper(t("order-progress"), order.map(stepsOf))()
  * }}}
  */
object Stepper:

  final case class Options private[Stepper] (private[Stepper] val isVertical: Boolean = false):
    /** Below each other on wide screens, too. */
    def vertical: Options = copy(isVertical = true)

  def apply(label: Live[String], steps: Live[Seq[Step]])(mods: KitMod[Options]*)(using
      i18n: AppI18n[?]
  ): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    ol(
      cls := "mp-steps",
      cls := (if o.isVertical then "mp-steps-vertical" else ""),
      aria.label <-- label.signal,
      children <-- steps.signal.splitByIndex((i, _, step) => item(i + 1, step)),
      extra
    )

  private def item(number: Int, step: Signal[Step])(using i18n: AppI18n[?]): HtmlElement =
    val state = step.map(_.state).distinct
    li(
      cls := "mp-step",
      cls <-- state.map(s => s"${s.tone.cssClass} mp-step-${s.toString.toLowerCase}"),
      aria.current <-- state.map(s => if isNow(s) then "step" else "false"),
      span(cls := "mp-step-dot", child <-- state.map(mark(_, number))),
      div(
        cls := "mp-step-text",
        span(cls := "mp-step-name", child.text <-- step.map(_.label).flatMapSwitch(_.signal)),
        // The colour and the mark, in words.
        span(
          cls := "mp-visually-hidden",
          child.text <-- state.combineLatest(i18n.locale).map((s, locale) => KitLabels.of(locale).stepState(s))
        ),
        child.maybe <-- step
          .map(_.note)
          .distinct
          .map(_.map(text => span(cls := "mp-step-note", child.text <-- text.signal)))
      )
    )

  private def isNow(state: StepState): Boolean = state match
    case StepState.Current | StepState.Waiting | StepState.Failed => true
    case StepState.Done | StepState.Upcoming                      => false

  private def mark(state: StepState, number: Int): HtmlElement = state match
    case StepState.Done    => Icons(Icon.Check, 13)
    case StepState.Waiting => Icons(Icon.Pause, 12)
    case StepState.Failed  => Icons(Icon.Close, 13)
    case _                 => span(aria.hidden := true, number.toString)
end Stepper
