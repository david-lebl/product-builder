package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.i18n.{KitLabels, Locale}
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom
import zio.*

/** Standalone resizable master/detail split layout backed by persisted [[SplitRatio]].
  *
  * Supports mouse drag, keyboard `ArrowLeft` / `ArrowRight`, and double-click reset on desktop (`> 960px`), and stacks
  * vertically on narrow viewports (`<= 960px`).
  */
object SplitLayout:

  def render(
      splitId: String,
      primary: Node,
      secondary: Node,
      locale: Signal[Locale] = Val(Locale("en")),
      extraClass: String = ""
  ): Node =
    val pctSig  = SplitRatio.current(splitId)
    val rootCls = if extraClass.isEmpty then "mp-split" else s"mp-split $extraClass"

    var containerEl: Option[dom.HTMLElement] = None

    div(
      cls := rootCls,
      onMountCallback(ctx => containerEl = Some(ctx.thisNode.ref)),
      div(
        cls := "mp-split-primary",
        width <-- pctSig.map(p => s"$p%"),
        primary
      ),
      div(
        cls           := "mp-dt-splitter",
        role          := "separator",
        tabIndex      := 0,
        aria.label <-- locale.map(l => KitLabels.of(l).resizePanes),
        aria.valueMin := SplitRatio.MinPct.toDouble,
        aria.valueMax := SplitRatio.MaxPct.toDouble,
        aria.valueNow <-- pctSig.map(_.toDouble),
        onDblClick.run(SplitRatio.reset(splitId)),
        onKeyDown.runWith { ev =>
          ev.key match
            case "ArrowLeft"  => ev.preventDefault(); SplitRatio.adjust(splitId, -SplitRatio.StepPct)
            case "ArrowRight" => ev.preventDefault(); SplitRatio.adjust(splitId, SplitRatio.StepPct)
            case _            => ZIO.unit
        },
        onMouseDown --> { ev =>
          ev.preventDefault()
          containerEl.foreach { root =>
            val rect = root.getBoundingClientRect()
            if rect.width > 0 then
              lazy val onMove: scalajs.js.Function1[dom.MouseEvent, Unit] = { me =>
                val pct = math.round(((me.clientX - rect.left) / rect.width) * 100.0).toInt
                UiRuntime.run(SplitRatio.set(splitId, pct))
              }
              lazy val onUp: scalajs.js.Function1[dom.MouseEvent, Unit] = { _ =>
                dom.window.removeEventListener("mousemove", onMove)
                dom.window.removeEventListener("mouseup", onUp)
              }
              dom.window.addEventListener("mousemove", onMove)
              dom.window.addEventListener("mouseup", onUp)
          }
        },
        div(cls := "mp-dt-splitter-grip")
      ),
      div(cls := "mp-split-secondary", secondary)
    )
end SplitLayout
