package mpbuilder.admin

import mpbuilder.ui.theme.{AppTheme, ThemeController}
import kyo.*
import mpbuilder.admin.i18n.AdminTranslations
import mpbuilder.admin.port.{BackofficeClient, BackofficeUploads}
import mpbuilder.admin.state.{AdminRoute, BackofficeState}
import mpbuilder.admin.theme.AdminTheme
import mpbuilder.backoffice.BackofficeFacade
import mpbuilder.customers.CompanyRegistry
import mpbuilder.customers.ares.AresCompanyRegistry
import mpbuilder.customers.sample.SampleCompanyRegistry
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.Language
import mpbuilder.ui.browser.{BrowserBlobStore, PickedFileRegistry}
import mpbuilder.ui.browser.BrowserGlue.*
import mpbuilder.ui.files.{BlobLinks, UploadTransport}
import org.scalajs.dom
import scala.scalajs.js

/** Standalone client-side Staff Backoffice SPA powered by Kyo UI + modular Scala 3 backend sample runtime. */
object AdminMain extends KyoApp:


  /** Mode B (network API) when the host page sets `window.__API_BASE_URL__`; otherwise Mode A (static in-memory). */
  private def apiBaseUrl: Option[String] =
    try
      val v = dom.window.asInstanceOf[scala.scalajs.js.Dynamic].selectDynamic("__API_BASE_URL__")
      if scala.scalajs.js.isUndefined(v) || v == null then None else Option(v.toString.trim).filter(_.nonEmpty)
    catch case _: Throwable => None

  /** The backoffice client, how it sends staff uploads, and the blob download links. */
  private final case class Clients(backoffice: BackofficeClient, uploads: UploadTransport, blobLinks: BlobLinks)

  private def bootClients: Clients < Async =
    apiBaseUrl match
      case Some(base) =>
        import mpbuilder.httpclient.HttpClients
        Sync.defer(
          Clients(
            HttpClients.backoffice(base),
            HttpClients.backofficeUploads(base, PickedFileRegistry.slicer),
            HttpClients.blobLinks(base),
          )
        )
      case None => bootInMemoryClients

  /** Company autofill in the static demo: demo companies first, then the real ARES straight from the browser
    * (ARES answers with `Access-Control-Allow-Origin: *`), cached for the page's lifetime.
    */
  private def demoCompanyRegistry: CompanyRegistry < Sync =
    CompanyRegistry.cached(CompanyRegistry.orElse(SampleCompanyRegistry.registry, AresCompanyRegistry()))

  /** The static demo: an in-memory runtime whose files live in the page as JS `Blob`s (linked by object URLs). */
  private def bootInMemoryClients: Clients < Async =
    for
      registry <- demoCompanyRegistry
      blobs    <- BrowserBlobStore.init
      rt       <- SampleShowcaseRuntime.make(companyRegistry = registry, blobStorage = blobs)
      client    = BackofficeClient.fromFacade(rt.backoffice)
    yield Clients(client, BackofficeUploads.inProcess(client, PickedFileRegistry.slicer), blobs)

  /** Installs delegated pointer-drag resizing (plus double-click 50/50 reset) on any
    * Vaadin-style `[data-mp-dt-splitter]` divider inside a `[data-mp-dt-split-root]` container.
    */
  private def installDocumentCss(): Unit =
    val styleEl = dom.document.createElement("style")
    styleEl.textContent = AppTheme.documentCss + AdminTheme.documentCss
    val _ = dom.document.head.appendChild(styleEl)

  run {
    val initialLang  = detectInitialLanguage
    val initialRoute = AdminRoute.fromHash(dom.window.location.hash, requireAdminPrefix = false).getOrElse(AdminRoute.Dashboard)

    guardBoot {
      for
        clients <- bootClients
        appI18n <- AdminTranslations.init(initialLang)
        _       <- UI.runStylesheet(AdminTheme.adminStylesheet)
        _       <- Sync.defer(installDocumentCss())
        _       <- Sync.defer(disableScrollRestoration())
        themeCtl <- ThemeController.init(detectThemeMode, applyTheme)
        _       <- Sync.defer(installMasterDetailSplitter())
        _       <- Sync.defer(installArtworkFileBridge(appI18n))
        _ <- I18n.let(appI18n.handle) {
               for
                 state <- BackofficeState.init(
                            client = clients.backoffice,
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
                          )(clients.uploads, clients.blobLinks)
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
                         onBackToStorefront = None,
                         networkActivity = apiBaseUrl.map(_ => mpbuilder.httpclient.HttpClients.activity.inFlight),
                       )
                 _  <- UI.runMount(ui, "#app-root")
                 _  <- Async.never
               yield ()
             }
      yield ()
    }
  }
