package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Clean tab bar with a full-width bottom divider line clearly scoping all content below.
  *
  * Supports a primary page-level style (`compact = false`) and a sleek compact variant
  * (`compact = true`) for secondary tabs inside Master-Detail panes.
  */
object TabBar:

  final case class TabItem[T](
      value: T,
      label: String,
      count: Option[Int] = None
  )

  def render[T](
      items: List[TabItem[T]],
      active: T,
      onSelect: T => UIO[Unit],
      compact: Boolean = false
  ): Node =
    val stripCls = if compact then "mp-tabs mp-tabs-sm" else "mp-tabs"
    val baseCls  = if compact then "mp-tab mp-tab-sm" else "mp-tab"
    val actCls   = if compact then "mp-tab mp-tab-sm mp-tab-active" else "mp-tab mp-tab-active"

    div(
      cls := stripCls,
      items.map { item =>
        val isActive = item.value == active
        button(
          cls := (if isActive then actCls else baseCls),
          onClick.run(onSelect(item.value)),
          span(item.label),
          item.count match
            case Some(c) =>
              span(
                padding         := "1px 6px",
                borderRadius    := "999px",
                fontSize        := "11px",
                fontWeight      := "700",
                backgroundColor := (if isActive then brandSoft else surfaceAlt),
                color           := (if isActive then brand else inkMuted),
                c.toString
              )
            case None => emptyNode
        )
      }
    )
