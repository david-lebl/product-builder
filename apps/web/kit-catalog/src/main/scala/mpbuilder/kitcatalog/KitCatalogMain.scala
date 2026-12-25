package mpbuilder.kitcatalog

import com.raquo.laminar.api.L.render
import mpbuilder.ui.kit.components.FocusKeeper
import mpbuilder.ui.kit.reactive.UiRuntime
import mpbuilder.ui.kit.theme.{KitTheme, ThemeController, ThemeMode}
import org.scalajs.dom
import scala.scalajs.js
import zio.*

/** The component catalog page (`/kit/`): every `ui.kit` component live, in light and dark, in English and Czech. */
object KitCatalogMain:

  private val LangStorageKey = "mpbuilder.lang"

  def main(args: Array[String]): Unit =
    try
      installStyles()
      FocusKeeper.install()
      val i18n = CatalogTranslations.make(initialLanguage)
      dom.document.documentElement.setAttribute("lang", i18n.language.now().code)
      val theme = UiRuntime.runNow(ThemeController.make(initialTheme, applyTheme))
      val root  = dom.document.getElementById("app-root")
      root.innerHTML = ""
      val _ = render(root, CatalogApp.view(i18n, theme, setLanguage(i18n, _)))
    catch
      case error: Throwable =>
        dom.console.error("UI kit catalog failed to start:", error.toString)
        val hook = dom.window.asInstanceOf[js.Dynamic].selectDynamic("__mpBootFailed")
        if js.typeOf(hook) == "function" then
          val _ = hook.asInstanceOf[js.Function0[Any]]()

  private def installStyles(): Unit =
    val style = dom.document.createElement("style")
    style.textContent = KitTheme.bodyCss + KitTheme.css + KitTheme.documentCss + CatalogTheme.css
    val _ = dom.document.head.appendChild(style)

  private def setLanguage(i18n: I18n, lang: Lang): UIO[Unit] =
    i18n.setLanguage(lang) *> ZIO.succeed {
      dom.document.documentElement.setAttribute("lang", lang.code)
      store(LangStorageKey, lang.code)
    }

  private def applyTheme(mode: ThemeMode): UIO[Unit] =
    ZIO.succeed {
      dom.document.documentElement.setAttribute("data-theme", mode.code)
      store(KitTheme.ThemeStorageKey, mode.code)
    }

  private def initialLanguage: Lang =
    Lang.fromCode(stored(LangStorageKey).orElse(Option(dom.window.navigator.language)).getOrElse("en"))

  private def initialTheme: ThemeMode =
    stored(KitTheme.ThemeStorageKey).map(ThemeMode.fromCode).getOrElse(ThemeMode.System)

  private def stored(key: String): Option[String] =
    try Option(dom.window.localStorage.getItem(key)).filter(_.nonEmpty)
    catch case _: Throwable => None

  private def store(key: String, value: String): Unit =
    try dom.window.localStorage.setItem(key, value)
    catch case _: Throwable => ()
