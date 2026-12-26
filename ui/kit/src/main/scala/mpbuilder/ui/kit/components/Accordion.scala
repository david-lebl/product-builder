package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Multi-panel collapsible accordion (single-expand or multi-expand). */
object Accordion:

  final case class Item(
      id: String,
      title: Node,
      content: () => Node,
      badge: Option[Node] = None,
      icon: Option[Icon] = None
  )

  def render(
      items: Seq[Item],
      initialOpen: Set[String] = Set.empty,
      multiple: Boolean = false
  ): Node =
    val openRef = VarRef(initialOpen)

    div(
      cls := "mp-acc",
      items.map { item =>
        val isOpenSig = openRef.signal.map(_.contains(item.id)).distinct
        div(
          cls := "mp-acc-item",
          button(
            typ := "button",
            cls := "mp-acc-trigger",
            aria.expanded <-- isOpenSig,
            onClick.run(
              openRef.update { cur =>
                if cur.contains(item.id) then cur - item.id
                else if multiple then cur + item.id
                else Set(item.id)
              }
            ),
            div(
              rowSm,
              flexGrow := 1.0,
              minWidth := "0",
              item.icon.map(ic => span(color := inkMuted, Icons(ic, 16))).getOrElse(emptyNode),
              span(item.title),
              item.badge.getOrElse(emptyNode)
            ),
            span(
              color := inkMuted,
              child <-- isOpenSig.map(open => Icons(if open then Icon.ChevronUp else Icon.ChevronDown, 16))
            )
          ),
          child <-- isOpenSig.map(open => if open then div(cls := "mp-acc-body", item.content()) else emptyNode)
        )
      }
    )

/** Single standalone collapsible disclosure panel. */
object Details:

  def render(
      summary: Node,
      initialOpen: Boolean = false,
      badge: Option[Node] = None,
      icon: Option[Icon] = None
  )(body: => Node): Node =
    Accordion.render(
      items = Seq(Accordion.Item("details", summary, () => body, badge = badge, icon = icon)),
      initialOpen = if initialOpen then Set("details") else Set.empty,
      multiple = true
    )
end Details
