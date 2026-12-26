package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.mpkit.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}

/** One level of [[Breadcrumbs]]. */
final case class Crumb private (
    label: Prop[String],
    crumbIcon: Option[Icon],
    action: Option[Unit < Async],
    hiddenOnPhone: Boolean
):
  def icon(value: Icon): Crumb             = copy(crumbIcon = Some(value))
  def onClick(run: => Unit < Async): Crumb = copy(action = Some(Sync.defer(run)))
  def hideOnPhone: Crumb                   = copy(hiddenOnPhone = true)

object Crumb:
  def apply(label: Prop[String]): Crumb = new Crumb(label, None, None, hiddenOnPhone = false)

/** The way from the start to this page. The last level is the page itself.
  *
  * {{{
  * Breadcrumbs(Crumb(t("catalog")).onClick(openCatalog), Crumb(group), Crumb(product))
  * }}}
  */
object Breadcrumbs:
  def apply(levels: Crumb*)(using i18n: AppI18n[?]): UI =
    EventRoot(
      i18n.locale.render(locale =>
        nav
          .cssClass("mp-crumbs")
          .aria("label", KitLabels.of(locale).breadcrumbs)(
            ol.cssClass("mp-crumbs-list")(
              levels.zipWithIndex.map((crumb, index) => level(crumb, isLast = index == levels.size - 1))*
            )
          )
      )
    )

  private def level(crumb: Crumb, isLast: Boolean): UI =
    val parts = UI.fragment(crumb.crumbIcon.fold(UI.empty)(Icons(_, 15)), span(crumb.label.asText))
    val item  = li.cssClass(if crumb.hiddenOnPhone then "mp-crumb mp-crumb-wide" else "mp-crumb")
    (if isLast then item.aria("current", "page") else item) (
      crumb.action match
        case Some(run) => button.notSubmit.cssClass("mp-crumb-btn").onClick(run)(parts)
        case None      => span.cssClass("mp-crumb-text")(parts)
      ,
      if isLast then UI.empty else span.cssClass("mp-crumb-sep")(Icons(Icon.ChevronRight, 13))
    )
end Breadcrumbs
