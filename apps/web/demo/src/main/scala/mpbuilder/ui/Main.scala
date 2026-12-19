package mpbuilder.ui

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.admin.{BackofficeApp, BackofficeBoot, BackofficePorts}
import mpbuilder.admin.i18n.AdminTranslations
import mpbuilder.admin.state.AdminRoute
import mpbuilder.admin.theme.AdminTheme
import mpbuilder.customers.{CompanyLookupError, CompanyRegistry, RegisteredCompany}
import mpbuilder.customers.ares.{AresCompanyRegistry, PlatformAresHttp}
import mpbuilder.customers.demo.SampleCompanyRegistry
import mpbuilder.design.core.ProductionPdfDispatcher
import mpbuilder.notifications.templates.{BrandingSettings, EmailNotificationRenderer}
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.storefront.StorefrontError
import mpbuilder.ui.browser.{BrowserBlobStore, PickedFileRegistry}
import mpbuilder.ui.browser.BrowserGlue.*
import mpbuilder.ui.configurator.i18n.ConfiguratorTranslations
import mpbuilder.ui.files.{BackofficeClient, StorefrontClient, UploadTransport}
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.shared.i18n.Languages
import mpbuilder.ui.storefront.{AppRoute, StorefrontBoot, StorefrontPorts, StorefrontState, StorefrontTheme}
import mpbuilder.ui.storefront.i18n.StorefrontTranslations
import org.scalajs.dom

import scala.concurrent.{ExecutionContext, Future}

/** Static GitHub Pages demo: Storefront (`#/catalog`, …) AND Staff Backoffice (`#/admin/…`) on one page over ONE
  * in-memory `SampleShowcaseRuntime`, so storefront orders land immediately in staff order intake and backoffice
  * changes (catalog, promos, B2B approvals, delivery settings) show in the storefront live.
  */
object Main:

  private given ExecutionContext = scala.concurrent.ExecutionContext.Implicits.global

  private enum AppMode:
    case Storefront, Admin

  /** Async company autofill for the browser demo: demo companies first, then live ARES via `window.fetch`. */
  private def demoLookupCompany(query: String): Future[Either[StorefrontError, RegisteredCompany]] =
    CompanyRegistry.lookupQuery(SampleCompanyRegistry.registry, query) match
      case Right(found) => Future.successful(Right(found))
      case Left(_)      =>
        val digits = query.filter(_.isDigit)
        if digits.length == 8 then
          PlatformAresHttp.lookupAsync(digits).map {
            case Some(company) => Right(company)
            case None          => Left(StorefrontError.CompanyLookupFailure(CompanyLookupError.NotFound(query)))
          }
        else Future.successful(Left(StorefrontError.CompanyLookupFailure(CompanyLookupError.NotFound(query))))

  /** One in-memory runtime whose files live in the page as JS `Blob`s (linked by object URLs), with the
    * manufacturing-PDF queue drained in the background.
    */
  private def bootShowcase: (StorefrontPorts, BackofficePorts) =
    val registry = CompanyRegistry.cached(SampleCompanyRegistry.registry)
    val blobs    = BrowserBlobStore.init()
    val rt       = SampleShowcaseRuntime.make(
      companyRegistry = registry,
      blobStorage = blobs,
      // The demo's e-mails (logged to the console) link back to this page: guest orders to `#/order/<key>`.
      notificationRenderer = new EmailNotificationRenderer(
        BrandingSettings(storefrontUrl = Some(dom.window.location.href.takeWhile(_ != '#')))
      )
    )
    val _ = dom.window.setInterval(() => ProductionPdfDispatcher.tick(rt.production), 2000.0)
    val sfClient = StorefrontClient.fromSync(rt.storefront, Some(demoLookupCompany))
    val boClient = BackofficeClient.fromSync(rt.backoffice)
    (
      StorefrontPorts(
        sfClient,
        UploadTransport.ofStorefront(sfClient, PickedFileRegistry.slicer),
        blobs,
        demoOtpCode = id => rt.otpInbox.codeFor(id)
      ),
      BackofficePorts(boClient, UploadTransport.ofBackoffice(boClient, PickedFileRegistry.slicer), blobs)
    )

  def main(args: Array[String]): Unit =
    given UiScope         = new UiScope
    val initialHash       = dom.window.location.hash
    val initialAdminRoute = AdminRoute.fromHash(initialHash, requireAdminPrefix = true)
    val initialMode       = if initialAdminRoute.isDefined then AppMode.Admin else AppMode.Storefront

    guardBoot {
      val (sfPorts, boPorts) = bootShowcase
      val appI18n            = Languages.init(
        detectInitialLanguage,
        ConfiguratorTranslations.bundles,
        StorefrontTranslations.bundles,
        AdminTranslations.bundles
      )
      val themeCtl = installPage(
        appI18n,
        StorefrontTheme.pageCss + "\n" + AdminTheme.css,
        StorefrontTheme.pageDocumentCss + AdminTheme.documentCss
      )
      val modeRef                          = VarRef[AppMode](initialMode)
      var sfHolder: Option[StorefrontState] = None

      val sfFuture = StorefrontBoot.state(sfPorts, appI18n, themeCtl, StorefrontBoot.initialRoute)
      val boFuture = BackofficeBoot.state(
        boPorts,
        appI18n,
        themeCtl,
        initialAdminRoute.getOrElse(AdminRoute.Dashboard),
        hashPrefix = "#/admin",
        onDataMutated = () => sfHolder.foreach(_.refreshCatalog),
        // Staff data loads on the first switch into #/admin, never ahead of the storefront.
        loadRouteData = initialMode == AppMode.Admin
      )

      for
        sfState <- sfFuture
        boState <- boFuture
      yield
        sfHolder = Some(sfState)
        val backToStorefront: () => Any = () =>
          modeRef.set(AppMode.Storefront)
          sfState.refreshCatalog
          val r = sfState.route.get
          sfState.navigate(r, syncHash = true).map(_ => sfState.refreshOrders)
        onHashChange { hash =>
          AdminRoute.fromHash(hash, requireAdminPrefix = true) match
            case Some(adminRoute) =>
              modeRef.set(AppMode.Admin)
              boState.navigate(adminRoute, syncHash = false)
            case None if AppRoute.fromHash(hash).isDefined =>
              modeRef.set(AppMode.Storefront)
              StorefrontBoot.followHash(sfState, hash)
            case None => ()
        }
        val sfUi = StorefrontBoot.view(sfState, sfPorts, appI18n, adminHref = Some("#/admin"), showDemoNote = true)
        val boUi = BackofficeApp.render(boState, onBackToStorefront = Some(backToStorefront))
        mount(
          "#app-root",
          div(
            display.contents,
            child <-- modeRef.signal.map {
              case AppMode.Storefront => sfUi
              case AppMode.Admin      => boUi
            }
          )
        )
    }
