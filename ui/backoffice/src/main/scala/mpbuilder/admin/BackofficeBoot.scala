package mpbuilder.admin

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import kyo.{Signal as _, Var as _, *}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.admin.i18n.AdminTranslations
import mpbuilder.admin.state.{AdminRoute, BackofficeState}
import mpbuilder.admin.theme.AdminTheme
import mpbuilder.shared.Language
import mpbuilder.ui.browser.BrowserGlue.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.ThemeController
import org.scalajs.dom

/** Boots the staff backoffice in the browser: hash routing, language / staff-session persistence and file downloads.
  * [[run]] is the whole production page (`/admin/`, routes `#/orders`, …); the unified static demo composes
  * [[state]] with the storefront on one page (routes `#/admin/orders`, …).
  */
object BackofficeBoot:

  /** The backoffice state, mirroring its route into `location.hash` under `hashPrefix` (`#` standalone, `#/admin`
    * in the unified demo) and persisting language and staff session.
    */
  def state(
      ports: BackofficePorts,
      appI18n: AppI18n[Language],
      themeCtl: ThemeController,
      initialRoute: AdminRoute,
      hashPrefix: String,
      onDataMutated: () => Unit < Async = () => Kyo.unit,
      loadRouteData: Boolean = true
  ): BackofficeState < (Async & Scope) =
    BackofficeState.init(
      client = ports.facade,
      i18n = appI18n,
      initialRoute = initialRoute,
      onRouteChange = r => syncHash(AdminRoute.toHash(r, prefix = hashPrefix)),
      onLanguagePersist = persistLanguage,
      onDataMutated = onDataMutated,
      theme = Some(themeCtl),
      savedSession = savedAdminSession,
      onSessionPersist = persistAdminSession,
      onDownloadBytes = triggerBinaryDownload,
      loadRouteData = loadRouteData
    )(ports.uploads, ports.blobLinks)

  /** The standalone backoffice page, mounted at `#app-root`. `storefrontHref` adds a "back to the shop" link. */
  def run(ports: BackofficePorts, storefrontHref: Option[String]): Unit < (Async & Scope) =
    def routeOf(hash: String) = AdminRoute.fromHash(hash, requireAdminPrefix = false)
    guardBoot {
      for
        appI18n  <- AdminTranslations.init(detectInitialLanguage)
        themeCtl <- installPage(appI18n, AdminTheme.pageCss, AdminTheme.pageDocumentCss)
        _        <- {
          for
            boState <- state(
              ports,
              appI18n,
              themeCtl,
              routeOf(dom.window.location.hash).getOrElse(AdminRoute.Dashboard),
              hashPrefix = "#"
            )
            _ <- onHashChange { hash =>
              routeOf(hash) match
                case Some(route) => (boState.navigate(route, syncHash = false))
                case None        => Kyo.unit
            }
            ui <- BackofficeApp.render(
              boState,
              onBackToStorefront = storefrontHref.map(href => () => Sync.defer(dom.window.location.assign(href))),
              networkActivity = ports.networkActivity.map(mpbuilder.ui.shared.files.NetworkSignals.inFlight)
            )
            _ <- mount(ui, "#app-root")
            _ <- Async.never
          yield ()
        }
      yield ()
    }
end BackofficeBoot
