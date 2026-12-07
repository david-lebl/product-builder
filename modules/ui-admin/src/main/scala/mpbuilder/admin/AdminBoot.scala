package mpbuilder.admin

import kyo.*
import mpbuilder.admin.i18n.AdminTranslations
import mpbuilder.admin.port.BackofficeClient
import mpbuilder.admin.state.{AdminRoute, BackofficeState}
import mpbuilder.admin.theme.AdminTheme
import mpbuilder.ui.browser.BrowserGlue.*
import mpbuilder.ui.theme.{AppTheme, ThemeController}
import org.scalajs.dom
import scala.scalajs.js

/** Shared Backoffice SPA boot logic used by both the HTTP production entrypoint (`ui-admin`) and the static
  * in-memory demo entrypoint (`ui-admin-demo`). Carries zero dependency on `ui-http-client` or `backend.sample`.
  */
private[admin] object AdminBoot:

  private def installDocumentCss(): Unit =
    val styleEl = dom.document.createElement("style")
    styleEl.textContent = AppTheme.documentCss + AdminTheme.documentCss
    val _ = dom.document.head.appendChild(styleEl)

  def runBackoffice(
      bootClient: BackofficeClient < Async,
      networkActivity: Option[Signal[Int]] = None,
  ): Unit < (Async & Scope) =
    val initialLang  = detectInitialLanguage
    val initialRoute = AdminRoute.fromHash(dom.window.location.hash, requireAdminPrefix = false).getOrElse(AdminRoute.Dashboard)

    guardBoot {
      for
        client   <- bootClient
        appI18n  <- AdminTranslations.init(initialLang)
        _        <- UI.runStylesheet(AdminTheme.adminStylesheet)
        _        <- Sync.defer(installDocumentCss())
        _        <- Sync.defer(disableScrollRestoration())
        themeCtl <- ThemeController.init(detectThemeMode, applyTheme)
        _        <- Sync.defer(installMasterDetailSplitter())
        _        <- Sync.defer(installArtworkFileBridge(appI18n))
        _ <- I18n.let(appI18n.handle) {
               for
                 state <- BackofficeState.init(
                            client = client,
                            i18n = appI18n,
                            initialRoute = initialRoute,
                            onRouteChange = r =>
                              Sync.defer {
                                val target = AdminRoute.toHash(r, prefix = "#")
                                if dom.window.location.hash != target then
                                  dom.window.location.hash = target
                                scrollToTop()
                              },
                            onLanguagePersist = lang =>
                              Sync.defer {
                                try dom.window.localStorage.setItem(LangStorageKey, lang.code)
                                catch case _: Throwable => ()
                              },
                            theme = Some(themeCtl),
                            savedSession = savedAdminSession,
                            onSessionPersist = persistAdminSession,
                          )
                 _ <- Sync.defer {
                        import kyo.AllowUnsafe.embrace.danger
                        val listener: js.Function1[dom.HashChangeEvent, Unit] = _ =>
                          scrollToTop()
                          AdminRoute.fromHash(dom.window.location.hash, requireAdminPrefix = false).foreach { nextRoute =>
                            val eff = I18n.let(appI18n.handle)(state.navigate(nextRoute, syncHash = false))
                            val _   = Sync.Unsafe.evalOrThrow(Fiber.initUnscoped(eff))
                          }
                        dom.window.addEventListener("hashchange", listener)
                      }
                 ui <- BackofficeApp.render(
                         state,
                         storefrontHref = Some("../index.html"),
                         networkActivity = networkActivity,
                       )
                 _ <- UI.runMount(ui, "#app-root")
                 _ <- Async.never
               yield ()
             }
      yield ()
    }
