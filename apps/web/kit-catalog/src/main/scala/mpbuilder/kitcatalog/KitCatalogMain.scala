package mpbuilder.kitcatalog

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.kitcatalog.pages.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.i18n.Locale
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.{KitTheme, ThemeController, ThemeMode}
import org.scalajs.dom
import zio.*

/** The component catalog (`/kit/`): every kit component with its options, states and code. Depends only on `ui.kit`. */
object KitCatalogMain extends ZIOAppDefault:

  private val LangStorageKey = "mpbuilder.lang"

  /** In navigation order; the first page is the default one. */
  private val pages: Seq[CatalogPage] =
    Seq(FormPage.page, TextFieldPage.page) ++ FieldPages.all ++
      ControlPages.fields ++ ChoicePages.all ++ Seq(ComboBoxPage.page, ButtonPage.page) ++ ControlPages.buttons ++
      OverlayPages.all ++ FeedbackPages.all ++ LayoutPages.all ++ DataPages.all ++ ControlPages.others

  private def stored(key: String): Option[String] =
    try Option(dom.window.localStorage.getItem(key))
    catch case _: Throwable => None

  private def store(key: String, value: String): Unit =
    try dom.window.localStorage.setItem(key, value)
    catch case _: Throwable => ()

  private def initialLocale: Locale =
    val raw = stored(LangStorageKey).orElse(Option(dom.window.navigator.language)).getOrElse("en")
    if raw.toLowerCase.startsWith("cs") then CatalogTranslations.cs else CatalogTranslations.en

  private def pageOfHash: String =
    val id = dom.window.location.hash.stripPrefix("#/")
    if pages.exists(_.id == id) then id else pages.head.id

  private def html: dom.Element = dom.document.documentElement

  private def installStyles(): Unit =
    val style = dom.document.createElement("style")
    style.textContent = KitTheme.css + KitTheme.bodyCss + KitTheme.documentCss + Catalog.css
    val _ = dom.document.head.appendChild(style)

  def run: UIO[Unit] =
    for
      _ <- ZIO.succeed(installStyles())
      locale = initialLocale
      _ <- ZIO.succeed(html.setAttribute("lang", locale.code))
      i18n = CatalogTranslations.make(locale)
      theme <- ThemeController.make(
        ThemeMode.fromCode(stored(KitTheme.ThemeStorageKey).getOrElse("system")),
        mode =>
          ZIO.succeed {
            html.setAttribute("data-theme", mode.code)
            store(KitTheme.ThemeStorageKey, mode.code)
          }
      )
      current <- VarRef.make(pageOfHash)
      view = Catalog
        .shell(
          i18n,
          theme,
          pages,
          current.signal,
          l => i18n.setLanguage(l) *> ZIO.succeed { html.setAttribute("lang", l.code); store(LangStorageKey, l.code) }
        )
        .amend(windowEvents(_.onHashChange).mapTo(pageOfHash) --> current.writer)
      _ <- ZIO.succeed {
        val root = dom.document.getElementById("app-root")
        root.textContent = ""
        com.raquo.laminar.api.L.render(root, view)
      }
    yield ()
end KitCatalogMain
