package mpbuilder.admin

import kyo.*
import mpbuilder.admin.i18n.AdminTranslations
import mpbuilder.admin.port.BackofficeClient
import mpbuilder.admin.state.{AdminRoute, BackofficeState}
import mpbuilder.admin.theme.AdminTheme
import mpbuilder.browser.BrowserGlue
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.ui.theme.{AppTheme, ThemeController}

/** Standalone client-side Staff Backoffice SPA powered by Kyo UI + modular Scala 3 backend sample runtime. */
object AdminMain extends KyoApp:

  private def bootBackofficeClient: BackofficeClient < Async =
    BrowserGlue.apiBaseUrl() match
      case Some(base) => Sync.defer(mpbuilder.httpclient.HttpClients.backoffice(base))
      case None       => bootInMemoryBackofficeClient

  private def bootInMemoryBackofficeClient: BackofficeClient < Async =
    SampleShowcaseRuntime.make().map(rt => BackofficeClient.fromFacade(rt.backoffice))

  run {
    val initialLang  = BrowserGlue.detectInitialLanguage
    val initialRoute =
      AdminRoute.fromHash(BrowserGlue.currentHash, requireAdminPrefix = false).getOrElse(AdminRoute.Dashboard)

    for
      client   <- bootBackofficeClient
      appI18n  <- AdminTranslations.init(initialLang)
      _        <- UI.runStylesheet(AdminTheme.adminStylesheet)
      _        <- Sync.defer(BrowserGlue.installDocumentCss(AppTheme.documentCss + AdminTheme.documentCss))
      _        <- Sync.defer(BrowserGlue.disableScrollRestoration())
      themeCtl <- ThemeController.init(BrowserGlue.detectThemeMode, BrowserGlue.applyTheme)
      _        <- Sync.defer(BrowserGlue.installMasterDetailSplitter())
      _        <- Sync.defer(BrowserGlue.installArtworkFileBridge(appI18n))
      _        <- I18n.let(appI18n.handle) {
        for
          state <- BackofficeState.init(
            client = client,
            i18n = appI18n,
            initialRoute = initialRoute,
            onRouteChange = r => BrowserGlue.syncHash(AdminRoute.toHash(r, prefix = "#")),
            onLanguagePersist = BrowserGlue.persistLanguage,
            theme = Some(themeCtl)
          )
          _ <- Sync.defer {
            BrowserGlue.onHashChange { hash =>
              AdminRoute.fromHash(hash, requireAdminPrefix = false).foreach { nextRoute =>
                BrowserGlue.runI18nFiber(appI18n)(state.navigate(nextRoute, syncHash = false))
              }
            }
          }
          ui <- BackofficeApp.render(state, onBackToStorefront = None)
          _  <- UI.runMount(ui, "#app-root")
          _  <- Async.never
        yield ()
      }
    yield ()
  }
