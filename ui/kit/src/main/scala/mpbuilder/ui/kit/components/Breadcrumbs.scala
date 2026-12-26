package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}

/** The way from the start page to this one. The last crumb is the page itself.
  *
  * {{{
  * Breadcrumbs(Crumb(t("catalog"))(_.href := "#/"), Crumb(group)(), Crumb(product)())
  * }}}
  */
object Breadcrumbs:

  def apply(crumbs: Crumb*)(using i18n: AppI18n[?]): HtmlElement =
    navTag(
      cls := "mp-crumbs",
      aria.label <-- i18n.locale.map(KitLabels.of(_).breadcrumbs),
      ol(
        cls := "mp-crumbs-list",
        crumbs.zipWithIndex.map { (crumb, i) =>
          li(
            cls := "mp-crumb",
            if i > 0 then Icons(Icon.ChevronRight, 13) else UI.empty,
            if i == crumbs.size - 1 then
              span(cls := "mp-crumb-here", aria.current := "page", child.text <-- crumb.label)
            else crumb.element
          )
        }
      )
    )

/** One place on the way: a link (`_.href`), a button (`onClick.run(…)`), or, without either, only a name. */
final class Crumb private (private[components] val label: Signal[String], private[components] val element: HtmlElement)

object Crumb:

  final case class Options private[Crumb] (private[Crumb] val link: Option[Signal[String]] = None):
    def href: LiveSetting[String, Options] = LiveSetting(v => copy(link = Some(v)))

  def apply(label: Live[String])(mods: KitMod[Options]*): Crumb =
    val (o, extra) = KitMod.resolve(Options(), mods)
    val text       = child.text <-- label.signal
    val element    = o.link match
      case Some(url)            => a(cls := "mp-crumb-link", href <-- url, text, extra)
      case None if mods.isEmpty => span(text)
      case None                 => button(typ := "button", cls := "mp-crumb-link", text, extra)
    new Crumb(label.signal, element)
