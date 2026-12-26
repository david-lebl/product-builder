package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Standard elevated content card (`.mp-card`) with optional header, actions, and footer. */
object Card:

  def render(
      title: Option[Node] = None,
      subtitle: Option[Node] = None,
      actions: Node = emptyNode,
      footer: Option[Node] = None,
      extraClass: String = ""
  )(body: Mod[HtmlElement]*): Node =
    val cardCls = if extraClass.isEmpty then "mp-card" else s"mp-card $extraClass"
    div(
      cls := cardCls,
      if title.isDefined || subtitle.isDefined || actions != emptyNode then
        div(
          rowBetween,
          flexWrap := "wrap",
          div(
            stackXs,
            minWidth := "0",
            title.map(t => h3(sectionTitle, margin := "0", t)).getOrElse(emptyNode),
            subtitle.map(s => span(smallText, s)).getOrElse(emptyNode)
          ),
          div(rowXs, flexShrink := 0.0, actions)
        )
      else emptyNode,
      body,
      footer.map(f => div(cls := "mp-sec-card-foot", f)).getOrElse(emptyNode)
    )

/** Titled section card with a tinted icon tile, right-aligned action buttons, optional editing ring, and footer. */
object SectionCard:

  def render(
      icon: Icon,
      title: Node,
      actions: Node = emptyNode,
      editing: Boolean = false,
      footer: Option[Node] = None,
      extraClass: String = ""
  )(body: Mod[HtmlElement]*): Node =
    val classes = List("mp-sec-card") ++
      Option.when(editing)("mp-sec-card-editing") ++
      Option.when(extraClass.nonEmpty)(extraClass)
    div(
      cls := classes.mkString(" "),
      div(
        cls := "mp-sec-card-head",
        div(
          rowSm,
          minWidth := "0",
          span(cls  := "mp-sec-card-icon", Icons(icon, 15)),
          h3(margin := "0", fontSize := "14px", fontWeight := "800", color := ink, title)
        ),
        div(rowXs, flexShrink := 0.0, flexWrap := "wrap", actions)
      ),
      body,
      footer.map(f => div(cls := "mp-sec-card-foot", f)).getOrElse(emptyNode)
    )
end SectionCard
