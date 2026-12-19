package mpbuilder.admin

import mpbuilder.admin.i18n.AdminTranslations
import mpbuilder.admin.state.{AdminRoute, BackofficeState}
import mpbuilder.admin.theme.AdminTheme
import mpbuilder.shared.Language
import mpbuilder.ui.browser.BrowserGlue.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.UiScope
import mpbuilder.ui.kit.theme.ThemeController
import org.scalajs.dom

import scala.concurrent.{ExecutionContext, Future}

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
      onDataMutated: () => Any = () => (),
      loadRouteData: Boolean = true
  )(using UiScope, ExecutionContext): Future[BackofficeState] =
    BackofficeState.init(
      client = ports.client,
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
    )(ports.uploads, ports.blobs)

  /** The standalone backoffice page, mounted at `#app-root`. `storefrontHref` adds a "back to the shop" link. */
  def run(ports: BackofficePorts, storefrontHref: Option[String])(using UiScope, ExecutionContext): Unit =
    def routeOf(hash: String) = AdminRoute.fromHash(hash, requireAdminPrefix = false)
    guardBoot {
      val appI18n  = AdminTranslations.init(detectInitialLanguage)
      val themeCtl = installPage(appI18n, AdminTheme.pageCss, AdminTheme.pageDocumentCss)
      state(
        ports,
        appI18n,
        themeCtl,
        routeOf(dom.window.location.hash).getOrElse(AdminRoute.Dashboard),
        hashPrefix = "#"
      ).map { boState =>
        onHashChange { hash =>
          routeOf(hash) match
            case Some(route) => boState.navigate(route, syncHash = false)
            case None        => ()
        }
        mount(
          "#app-root",
          BackofficeApp.render(
            boState,
            onBackToStorefront = storefrontHref.map(href => () => dom.window.location.assign(href)),
            networkActivity = ports.networkActivity
          )
        )
      }
    }
end BackofficeBoot
