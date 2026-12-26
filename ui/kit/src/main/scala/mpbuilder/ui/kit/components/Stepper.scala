package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.Palette
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import zio.*

/** Domain-free horizontal or vertical progress / wizard stepper. */
object Stepper:

  enum StepStatus derives CanEqual:
    case Done, Active, Warning, Error, Upcoming

  final case class Step(
      label: String,
      status: StepStatus,
      description: Option[String] = None,
      onClick: Option[UIO[Unit]] = None
  )

  def render(steps: Seq[Step], vertical: Boolean = false): Node =
    if vertical then renderVertical(steps) else renderHorizontal(steps)

  private def colorsFor(status: StepStatus): (String, String, String, String) = status match
    case StepStatus.Done     => (emerald, emerald, "white", emeraldInk)
    case StepStatus.Active   => (brand, brand, "white", brand)
    case StepStatus.Warning  => (amber, amber, "white", amberInk)
    case StepStatus.Error    => (rose, rose, "white", roseInk)
    case StepStatus.Upcoming => (surface, edgeStrong, inkMuted, inkMuted)

  private def symbolFor(status: StepStatus, idx: Int): String = status match
    case StepStatus.Done    => "✓"
    case StepStatus.Warning => "!"
    case StepStatus.Error   => "✕"
    case _                  => (idx + 1).toString

  private def renderHorizontal(steps: Seq[Step]): Node =
    div(
      cls := "mp-stepper",
      steps.zipWithIndex.map { case (step, idx) =>
        val (dotBg, dotBorder, dotColor, textColor) = colorsFor(step.status)
        val prevDone = idx > 0 && steps(idx - 1).status == StepStatus.Done
        val currDone = step.status == StepStatus.Done
        val leftLine =
          if idx == 0 then "transparent"
          else if prevDone || currDone then emerald
          else Palette.edge
        val rightLine =
          if idx == steps.size - 1 then "transparent"
          else if currDone then emerald
          else Palette.edge

        val dotNode = div(
          cls             := "mp-stepper-dot",
          backgroundColor := dotBg,
          color           := dotColor,
          borderColor     := dotBorder,
          symbolFor(step.status, idx)
        )

        div(
          cls := "mp-stepper-step",
          step.onClick.map(eff => Seq(cursor := "pointer", onClick.run(eff))).getOrElse(Seq.empty),
          div(
            flexDirection.row,
            alignItems     := "center",
            justifyContent := "center",
            width          := "100%",
            div(flexGrow := 1.0, height := "2px", backgroundColor := leftLine),
            dotNode,
            div(flexGrow := 1.0, height := "2px", backgroundColor := rightLine)
          ),
          span(
            fontSize   := "11px",
            fontWeight := (if step.status == StepStatus.Upcoming then "500" else "700"),
            color      := textColor,
            step.label
          ),
          step.description.map(d => span(fontSize := "11px", color := inkMuted, d)).getOrElse(emptyNode)
        )
      }
    )

  private def renderVertical(steps: Seq[Step]): Node =
    div(
      cls := "mp-stepper-vertical",
      steps.zipWithIndex.map { case (step, idx) =>
        val (dotBg, dotBorder, dotColor, textColor) = colorsFor(step.status)
        val isLast = idx == steps.size - 1
        div(
          cls := "mp-stepper-v-row",
          div(
            flexDirection.column,
            alignItems := "center",
            div(
              cls             := "mp-stepper-dot",
              backgroundColor := dotBg,
              color           := dotColor,
              borderColor     := dotBorder,
              symbolFor(step.status, idx)
            ),
            if !isLast then
              div(
                width           := "2px",
                flexGrow        := 1.0,
                minHeight       := "22px",
                backgroundColor := (if step.status == StepStatus.Done then emerald else Palette.edge)
              )
            else emptyNode
          ),
          div(
            flexDirection.column,
            gap     := "2px",
            padding := (if isLast then "2px 0 0" else "2px 0 16px"),
            span(fontSize := "13px", fontWeight := "700", color := textColor, step.label),
            step.description.map(d => span(fontSize := "12px", color := inkMuted, d)).getOrElse(emptyNode)
          )
        )
      }
    )
end Stepper
