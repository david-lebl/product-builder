package mpbuilder.ui

import kyo.*
import kyo.UI.*
import mpbuilder.admin.{BackofficeApp, BackofficeBoot, BackofficePorts}
import mpbuilder.admin.i18n.AdminTranslations
import mpbuilder.admin.state.AdminRoute
import mpbuilder.admin.theme.AdminTheme
import mpbuilder.customers.CompanyRegistry
import mpbuilder.customers.ares.AresCompanyRegistry
import mpbuilder.customers.demo.SampleCompanyRegistry
import mpbuilder.design.core.ProductionPdfDispatcher
import mpbuilder.notifications.templates.{BrandingSettings, EmailNotificationRenderer}
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.ui.browser.{BrowserBlobStore, PickedFileRegistry}
import mpbuilder.ui.browser.BrowserGlue.*
import mpbuilder.ui.configurator.i18n.ConfiguratorTranslations
import mpbuilder.ui.shared.files.UploadTransport
import mpbuilder.ui.shared.i18n.Languages
import mpbuilder.ui.storefront.{AppRoute, StorefrontBoot, StorefrontPorts, StorefrontState, StorefrontTheme}
import mpbuilder.ui.storefront.assistant.{AssistantSetup, ScriptedAssistant}
import mpbuilder.ui.storefront.i18n.StorefrontTranslations
import org.scalajs.dom

/** Static GitHub Pages demo: Storefront (`#/catalog`, …) AND Staff Backoffice (`#/admin/…`) on one page over ONE
  * in-memory `SampleShowcaseRuntime`, so storefront orders land immediately in staff order intake and backoffice
  * changes (catalog, promos, B2B approvals, delivery settings) show in the storefront live.
  */
object Main extends KyoApp:

  private enum AppMode:
    case Storefront, Admin

  /** Company autofill: demo companies first, then the real ARES straight from the browser (ARES answers with
    * `Access-Control-Allow-Origin: *`), cached for the page's lifetime.
    */
  private def demoCompanyRegistry: CompanyRegistry < Sync =
    CompanyRegistry.cached(CompanyRegistry.orElse(SampleCompanyRegistry.registry, AresCompanyRegistry()))

  /** One in-memory runtime whose files live in the page as JS `Blob`s (linked by object URLs), with the
    * manufacturing-PDF queue drained in the background.
    */
  private def bootShowcase: (StorefrontPorts, BackofficePorts) < Async =
    for
      registry <- demoCompanyRegistry
      blobs    <- BrowserBlobStore.init
      rt       <- SampleShowcaseRuntime.make(
        companyRegistry = registry,
        blobStorage = blobs,
        // The demo's e-mails (logged to the console) link back to this page: guest orders to `#/order/<key>`.
        notificationRenderer = new EmailNotificationRenderer(
          BrandingSettings(storefrontUrl = Some(dom.window.location.href.takeWhile(_ != '#')))
        )
      )
      _ <- Fiber.initUnscoped(ProductionPdfDispatcher.loop(rt.production, 2.seconds)).unit
    yield (
      StorefrontPorts(
        rt.storefront,
        UploadTransport.ofStorefront(rt.storefront, PickedFileRegistry.slicer),
        blobs,
        demoOtpCode = rt.otpInbox.codeFor,
        // Phase 1 of the storefront assistant: a scripted demo over the in-memory facade (real validation & prices),
        // open to guests (no sign-in required).
        assistant = Some(AssistantSetup(ScriptedAssistant(rt.storefront)))
      ),
      BackofficePorts(rt.backoffice, UploadTransport.ofBackoffice(rt.backoffice, PickedFileRegistry.slicer), blobs)
    )

  run {
    val initialHash       = dom.window.location.hash
    val initialAdminRoute = AdminRoute.fromHash(initialHash, requireAdminPrefix = true)
    val initialMode       = if initialAdminRoute.isDefined then AppMode.Admin else AppMode.Storefront

    guardBoot {
      for
        ports <- bootShowcase
        (sfPorts, boPorts) = ports
        appI18n <- Languages.init(
          detectInitialLanguage,
          ConfiguratorTranslations.bundles,
          StorefrontTranslations.bundles,
          AdminTranslations.bundles
        )
        themeCtl <- installPage(
          appI18n,
          StorefrontTheme.pageStylesheet ++ AdminTheme.adminOnlyStylesheet,
          StorefrontTheme.pageDocumentCss + AdminTheme.documentCss
        )
        modeRef <- Signal.initRef[AppMode](initialMode)
        // Backoffice → storefront catalog refresh; set once both states exist (they boot concurrently).
        sfHolder <- AtomicRef.init[Option[StorefrontState]](None)
        _        <- I18n.let(appI18n.handle) {
          for
            states <- Async.zip(
              StorefrontBoot.state(sfPorts, appI18n, themeCtl, StorefrontBoot.initialRoute),
              BackofficeBoot.state(
                boPorts,
                appI18n,
                themeCtl,
                initialAdminRoute.getOrElse(AdminRoute.Dashboard),
                hashPrefix = "#/admin",
                onDataMutated = () =>
                  sfHolder.get.map {
                    case Some(sf) => sf.refreshCatalog
                    case None     => Kyo.unit
                  },
                // Staff data loads on the first switch into #/admin, never ahead of the storefront.
                loadRouteData = initialMode == AppMode.Admin
              )
            )
            (sfState, boState) = states
            _ <- sfHolder.set(Some(sfState))
            backToStorefront: (() => Unit < Async) = () =>
              for
                _ <- modeRef.set(AppMode.Storefront)
                _ <- sfState.refreshCatalog
                r <- sfState.route.get
                _ <- sfState.navigate(r, syncHash = true)
                _ <- sfState.refreshOrders
              yield ()
            // `#/admin/…` switches to the backoffice (the storefront's "Admin" link is `#/admin`), anything else
            // back to the storefront.
            _ <- onHashChange { hash =>
              I18n.let(appI18n.handle) {
                AdminRoute.fromHash(hash, requireAdminPrefix = true) match
                  case Some(adminRoute) =>
                    modeRef.set(AppMode.Admin).andThen(boState.navigate(adminRoute, syncHash = false))
                  case None if AppRoute.fromHash(hash).isDefined =>
                    modeRef.set(AppMode.Storefront).andThen(StorefrontBoot.followHash(sfState, hash))
                  case None => Kyo.unit
              }
            }
            sfUi <- StorefrontBoot.view(sfState, sfPorts, appI18n, adminHref = Some("#/admin"), showDemoNote = true)
            boUi <- BackofficeApp.render(boState, onBackToStorefront = Some(backToStorefront))
            rootUi = modeRef.render {
              case AppMode.Storefront => sfUi
              case AppMode.Admin      => boUi
            }
            _ <- UI.runMount(rootUi, "#app-root")
            _ <- Async.never
          yield ()
        }
      yield ()
    }
  }
