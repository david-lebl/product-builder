package mpbuilder.admin

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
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
      onDataMutated: () => IO[Unit] = () => IO.unit,
      loadRouteData: Boolean = true
  ): Resource[IO, BackofficeState] =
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
  def run(ports: BackofficePorts, storefrontHref: Option[String]): Resource[IO, Unit] =
    def routeOf(hash: String) = AdminRoute.fromHash(hash, requireAdminPrefix = false)
    guardBoot {
      for
        appI18n  <- Resource.eval(AdminTranslations.init(detectInitialLanguage))
        themeCtl <- Resource.eval(installPage(appI18n, AdminTheme.pageCss, AdminTheme.pageDocumentCss))
        boState  <- state(
          ports,
          appI18n,
          themeCtl,
          routeOf(dom.window.location.hash).getOrElse(AdminRoute.Dashboard),
          hashPrefix = "#"
        )
        _ <- Resource.eval(onHashChange { hash =>
          routeOf(hash) match
            case Some(route) => boState.navigate(route, syncHash = false)
            case None        => IO.unit
        })
        ui <- Resource.eval(
          BackofficeApp.render(
            boState,
            onBackToStorefront = storefrontHref.map(href => () => IO(dom.window.location.assign(href))),
            networkActivity = ports.networkActivity.map(mpbuilder.ui.shared.files.NetworkSignals.inFlight)
          )
        )
        _ <- Resource.eval(mount(ui, "#app-root"))
      yield ()
    }
end BackofficeBoot
