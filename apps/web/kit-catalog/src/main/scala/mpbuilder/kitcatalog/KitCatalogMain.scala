package mpbuilder.kitcatalog

import kyo.*
import mpbuilder.kitcatalog.pages.*
import mpbuilder.ui.kit.task.Loaders
import mpbuilder.ui.kit.theme.{KitTheme, ThemeController, ThemeMode}
import org.scalajs.dom
import scala.scalajs.js

/** The component catalog (`/kit/`): every kit component with its options, states and code. Depends only on `ui.kit`. */
object KitCatalogMain extends KyoApp:

  private val LangStorageKey = "mpbuilder.lang"

  /** In navigation order; the first page is the default one. */
  private val pages: Seq[CatalogPage] =
    (TextFieldPage.page +: FieldPages.all) ++ (DatePage.page +: ChoicePages.all) ++
      (FormPage.page +: ButtonPage.page +: LayoutPages.all) ++ OverlayPages.all ++ FeedbackPages.all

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

  private def showLanguage(locale: Locale): Unit < Sync =
    Sync.defer(dom.document.documentElement.setAttribute("lang", locale.code))

  private def installStyles: Unit =
    val style = dom.document.createElement("style")
    style.textContent = KitTheme.documentCss + Catalog.css
    val _ = dom.document.head.appendChild(style)

  private def followHash(current: SignalRef[String]): Unit < Sync =
    Sync.defer {
      import kyo.AllowUnsafe.embrace.danger
      val listener: js.Function1[dom.HashChangeEvent, Unit] = _ => current.unsafe.set(pageOfHash)
      dom.window.addEventListener("hashchange", listener)
    }

  run {
    for
      _       <- UI.runStylesheet(KitTheme.stylesheet ++ KitTheme.bodyStylesheet)
      _       <- Sync.defer(installStyles)
      locale  <- Sync.defer(initialLocale)
      _       <- showLanguage(locale)
      i18n    <- CatalogTranslations.init(locale)
      loaders <- Loaders.init
      theme   <- ThemeController.init(
        ThemeMode.fromCode(stored(KitTheme.ThemeStorageKey).getOrElse("system")),
        mode =>
          Sync.defer {
            dom.document.documentElement.setAttribute("data-theme", mode.code)
            store(KitTheme.ThemeStorageKey, mode.code)
          }
      )
      env = CatalogEnv(i18n, loaders)
      current <- Sync.defer(pageOfHash).map(Signal.initRef(_))
      _       <- followHash(current)
      _       <- I18n.let(i18n.handle) {
        for
          contents <- Kyo.foreach(pages)(p => p.content(env).map(p -> _))
          _        <- UI.runMount(
            Catalog.shell(
              env,
              theme,
              contents,
              current,
              l => i18n.setLanguage(l).andThen(showLanguage(l)).andThen(Sync.defer(store(LangStorageKey, l.code)))
            ),
            "#app-root"
          )
          _ <- Async.never
        yield ()
      }
    yield ()
  }
end KitCatalogMain
