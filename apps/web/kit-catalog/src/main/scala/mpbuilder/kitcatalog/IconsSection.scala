package mpbuilder.kitcatalog

import com.raquo.laminar.api.L.{Button as _, *, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.{Icons, TextField}
import mpbuilder.ui.kit.reactive.*

object IconsSection extends CatalogSection:

  val id   = "icons"
  val icon = Icon.Grid

  def demos(using I18n): Seq[HtmlElement] = Seq(gallery)

  private def gallery(using i18n: I18n): HtmlElement =
    val query    = VarRef("")
    val selected = VarRef(Option.empty[Icon])
    val shown    = query.signal.map(q => Icon.values.toSeq.filter(_.toString.toLowerCase.contains(q.trim.toLowerCase)))
    Demo(
      "icons-gallery",
      """Icons(Icon.Cart)                 // 18 px
        |Icons(Icon.Search, 14)
        |Icons(Icon.Star, 32, strokeWidth = 1.5)""",
      Some(selected.signal.map(_.fold("-")(i => s"Icons(Icon.$i)"))),
      Some("icons-gallery-note")
    )(
      TextField
        .search(query, "catalog-icons-search")
        .ariaLabel(i18n.t("icons-search"))
        .placeholder(i18n.t("icons-search"))
        .ui,
      div(
        cls := "kc-icon-grid",
        children <-- shown.map(_.map { current =>
          button(
            typ := "button",
            cls := "kc-icon-tile",
            cls("kc-icon-tile-active") <-- selected.signal.map(_.contains(current)),
            onClick.run(selected.set(Some(current))),
            Icons(current, 22),
            span(cls := "kc-icon-name", current.toString)
          )
        })
      ),
      child.maybe <-- shown.map(items =>
        Option.when(items.isEmpty)(p(cls := "kc-demo-note", child.text <-- i18n.t("icons-none")))
      )
    )
