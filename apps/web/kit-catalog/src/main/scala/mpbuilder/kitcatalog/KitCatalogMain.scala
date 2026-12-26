package mpbuilder.kitcatalog

import cats.effect.{IO, IOApp}
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.kitcatalog.pages.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.i18n.Locale
import mpbuilder.ui.kit.state.Ref
import mpbuilder.ui.kit.theme.{KitTheme, ThemeController, ThemeMode}
import org.scalajs.dom

/** The component catalog (`/kit/`): every kit component with its options, states and code. Depends only on `ui.kit`. */
object KitCatalogMain extends IOApp.Simple:

  private val LangStorageKey = "mpbuilder.lang"

  /** In navigation order; the first page is the default one. */
  private val pages: Seq[CatalogPage] = Seq(
    Seq(FormPage.page, TextFieldPage.page),
    FieldPages.all,
    ChoicePages.all,
    Seq(ComboBoxPage.page, ButtonPage.page),
    OverlayPages.all,
    FeedbackPages.all,
    LayoutPages.all,
    DataPages.all
  ).flatten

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

  def run: IO[Unit] =
    for
      _ <- IO(installStyles())
      locale = initialLocale
      _ <- IO(html.setAttribute("lang", locale.code))
      i18n = CatalogTranslations.make(locale)
      theme <- ThemeController.init(
        ThemeMode.fromCode(stored(KitTheme.ThemeStorageKey).getOrElse("system")),
        mode =>
          IO {
            html.setAttribute("data-theme", mode.code)
            store(KitTheme.ThemeStorageKey, mode.code)
          }
      )
      current <- Ref.init(pageOfHash)
      view = Catalog
        .shell(
          i18n,
          theme,
          pages,
          current.signal,
          l => i18n.setLanguage(l) *> IO { html.setAttribute("lang", l.code); store(LangStorageKey, l.code) }
        )
        .amend(windowEvents(_.onHashChange).mapTo(pageOfHash) --> current.writer)
      _ <- IO {
        val root = dom.document.getElementById("app-root")
        root.textContent = ""
        com.raquo.laminar.api.L.render(root, view)
      }
    yield ()
end KitCatalogMain
