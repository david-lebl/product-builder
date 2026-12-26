package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.reactive.*
import zio.*

/** Accessible breadcrumb navigation trail (`<nav aria-label="Breadcrumb">`). */
object Breadcrumbs:

  final case class Crumb(
      label: Node,
      onClick: Option[UIO[Unit]] = None
  )

  def render(crumbs: Seq[Crumb], ariaLabel: String = "Breadcrumb"): Node =
    navTag(
      cls        := "mp-crumbs",
      aria.label := ariaLabel,
      crumbs.zipWithIndex.map { case (c, idx) =>
        val isLast = idx == crumbs.size - 1
        div(
          display.contents,
          if idx > 0 then span(aria.hidden := true, Icons(Icon.ChevronRight, 13)) else emptyNode,
          if isLast || c.onClick.isEmpty then
            span(
              cls := (if isLast then "mp-crumb-current" else ""),
              if isLast then attr("aria-current") := "page" else emptyMod,
              c.label
            )
          else
            button(
              typ := "button",
              cls := "mp-crumb-btn",
              onClick.run(c.onClick.get),
              c.label
            )
        )
      }
    )

/** Responsive key-value metadata grid for detail panels (read-only property summaries). */
object KeyValueList:

  final case class Entry(
      label: Node,
      value: Node
  )

  def render(entries: Seq[Entry], extraClass: String = ""): Node =
    div(
      cls := (if extraClass.isEmpty then "mp-kv" else s"mp-kv $extraClass"),
      entries.map { e =>
        div(
          cls := "mp-kv-item",
          span(cls := "mp-kv-label", e.label),
          div(cls := "mp-kv-value", e.value)
        )
      }
    )
end KeyValueList
