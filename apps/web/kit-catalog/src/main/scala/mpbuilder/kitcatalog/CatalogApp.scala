package mpbuilder.kitcatalog

import com.raquo.laminar.api.L.{Button as _, *, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.{Controls, Icons, ToastStack}
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.ThemeController
import org.scalajs.dom
import zio.*

/** The page: sticky header (brand, section links, language and theme switches) over every section. */
object CatalogApp:

  def view(i18n: I18n, theme: ThemeController, onLanguage: Lang => UIO[Unit]): HtmlElement =
    given I18n = i18n
    val active = VarRef(currentHash())
    div(
      cls := "kc-page",
      windowEvents(_.onHashChange).mapTo(currentHash()) --> active.writer,
      headerTag(
        cls := "kc-header",
        div(
          cls := "kc-bar",
          a(
            cls  := "kc-brand",
            href := "#",
            span(cls := "kc-logo", Icons(Icon.Layers, 18)),
            div(
              cls := "kc-brand-text",
              span(cls := "kc-brand-name", "PrintCraft UI Kit"),
              span(cls := "kc-brand-sub", child.text <-- i18n.t("app-subtitle"))
            )
          ),
          div(
            cls := "kc-controls",
            Controls.languageSwitch[Lang](i18n, Lang.values.toSeq.map(l => l -> l.code.toUpperCase), onLanguage),
            div(cls := "kc-theme", Controls.themeSegmented(theme, i18n))
          )
        ),
        navTag(
          cls := "kc-nav",
          aria.label <-- i18n.t("nav-label"),
          Sections.all.map { section =>
            a(
              cls := "kc-nav-link",
              cls("kc-nav-link-active") <-- active.signal.map(_ == s"#${section.id}"),
              href := s"#${section.id}",
              Icons(section.icon, 14),
              span(child.text <-- i18n.t(s"section-${section.id}"))
            )
          }
        )
      ),
      mainTag(cls := "kc-main", Sections.all.map(_.view)),
      ToastStack(CatalogToasts.state)
    )

  private def currentHash(): String = dom.window.location.hash
