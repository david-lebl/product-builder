package mpbuilder.ui

import kyo.*
import kyo.UI.*
import mpbuilder.admin.BackofficeApp
import mpbuilder.admin.i18n.AdminTranslations
import mpbuilder.admin.port.BackofficeClient
import mpbuilder.admin.state.{AdminRoute, BackofficeState}
import mpbuilder.admin.theme.AdminTheme
import mpbuilder.browser.BrowserGlue
import mpbuilder.identity.{OtpChallengeId, OtpCode, SessionToken}
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.{Currency, DesignId}
import mpbuilder.storefront.StorefrontFacade
import mpbuilder.ui.storefront.{AppRoute, StorefrontApp, StorefrontState}
import mpbuilder.ui.theme.{AppTheme, ThemeController}
import org.scalajs.dom
import scala.scalajs.js

/** Unified static client-side Demo SPA hosting BOTH Storefront (`#/catalog`, `#/builder`, ...)
  * AND Staff Backoffice (`#/admin/...`) over ONE shared in-memory `SampleShowcaseRuntime`.
  *
  * Orders placed in the Storefront land immediately in Staff Order Intake, and changes
  * made in Backoffice (order status, promos, B2B approvals, delivery settings) reflect live.
  */
object Main extends KyoApp:

  private val StorefrontSessionStorageKey = "mpbuilder.storefront.sessionToken"

  private enum AppMode:
    case Storefront, Admin

  private def bootSharedClients: (StorefrontFacade, OtpChallengeId => Option[OtpCode] < Async, BackofficeClient) < Async =
    BrowserGlue.apiBaseUrl() match
      case Some(base) =>
        Sync.defer(
          (
            mpbuilder.httpclient.HttpClients.storefront(base),
            (_: OtpChallengeId) => (None: Option[OtpCode] < Async),
            mpbuilder.httpclient.HttpClients.backoffice(base),
          )
        )
      case None => bootInMemoryClients

  private def bootInMemoryClients: (StorefrontFacade, OtpChallengeId => Option[OtpCode] < Async, BackofficeClient) < Async =
    SampleShowcaseRuntime.make().map { rt =>
      (
        rt.storefront,
        rt.otpInbox.codeFor,
        BackofficeClient.fromFacade(rt.backoffice),
      )
    }

  /** "Design online": opens the Design Studio page (`editor/`, a separate Scala.js bundle) in a full-screen
    * iframe and attaches the confirmed design as the component's artwork. The storefront bundle only carries
    * this glue; the protocol is documented in `mpbuilder.editor.EmbedProtocol` (ui-editor).
    */
  private def openDesignStudio(sfState: StorefrontState, appI18n: mpbuilder.ui.i18n.AppI18n)(
      req: mpbuilder.ui.configurator.DesignOnlineRequest
  ): Unit < Async =
    for
      lang     <- appI18n.currentLanguage
      customer <- sfState.session.get.map(_.customer)
      _        <- Sync.defer {
        def enc(v: String): String = js.URIUtils.encodeURIComponent(v)
        val theme                  = Option(dom.document.documentElement.getAttribute("data-theme")).getOrElse("system")
        val cutParam: Option[String] =
          if req.finishIds.exists(_.value.toLowerCase.contains("kiss")) then Some("kiss-cut")
          else if req.finishIds.exists(f =>
              f.value.toLowerCase.contains("die") || f.value.toLowerCase.contains("contour")
            )
          then Some("die-cut")
          else None
        val params = List(
          "embed"     -> "1",
          "v"         -> "1",
          "lang"      -> lang.code,
          "theme"     -> theme,
          "category"  -> req.categoryId.value,
          "component" -> req.componentKey.value,
          "title"     -> s"${req.categoryName} · ${req.componentLabel}",
          "w"         -> req.trimSize.width.value.toString,
          "h"         -> req.trimSize.height.value.toString
        ) ++ req.pageCount.map(p => "pages" -> p.toString) ++
          req.designId.map(d => "design" -> d.value) ++
          cutParam.map(c => "cut" -> c) ++
          customer.map(c => "customer" -> c.id.value)
        val src = "editor/index.html?" + params.map((k, v) => s"$k=${enc(v)}").mkString("&")

        val frame = dom.document.createElement("iframe").asInstanceOf[dom.HTMLIFrameElement]
        frame.src = src
        frame.title = "Design Studio"
        frame.setAttribute("allow", "clipboard-write")
        frame.style.cssText = "position:fixed;inset:0;width:100vw;height:100vh;border:0;z-index:200;background:#F6F7FB"
        val _ = dom.document.body.appendChild(frame)
        dom.document.body.style.overflow = "hidden"

        lazy val listener: js.Function1[dom.MessageEvent, Unit] = (ev: dom.MessageEvent) =>
          if ev.origin == dom.window.location.origin && ev.source == frame.contentWindow then
            val data = ev.data.asInstanceOf[js.Dynamic]
            val kind = if js.isUndefined(data) || data == null then "" else String.valueOf(data.selectDynamic("type"))
            def closeFrame(): Unit =
              dom.window.removeEventListener("message", listener)
              if frame.parentNode != null then { val _ = frame.parentNode.removeChild(frame) }
              dom.document.body.style.overflow = ""
            kind match
              case "mpbuilder.editor.close"    => closeFrame()
              case "mpbuilder.editor.complete" =>
                val d      = data.selectDynamic("design")
                val minDpi = d.selectDynamic("minimumDpi")
                val art    = mpbuilder.ui.configurator.DesignArtwork(
                  designId = DesignId.unsafe(String.valueOf(d.selectDynamic("id"))),
                  name = String.valueOf(d.selectDynamic("name")),
                  proofDataUrl = String.valueOf(d.selectDynamic("proofDataUrl")),
                  minimumDpi =
                    if js.isUndefined(minDpi) || minDpi == null then None else Some(minDpi.asInstanceOf[Double].toInt),
                  bleedMm = d.selectDynamic("bleedMm").asInstanceOf[Double],
                  pageCount = d.selectDynamic("pageCount").asInstanceOf[Double].toInt,
                  trimSize = req.trimSize
                )
                closeFrame()
                BrowserGlue.runI18nFiber(appI18n) {
                  for
                    res <- sfState.configurator.attachDesignArtwork(req.componentKey, art)
                    msg <- appI18n.now(if res.isDefined then "cfg-design-attached-toast"
                    else "cfg-design-attach-failed")
                    _ <- sfState.showToast(msg)
                  yield ()
                }
              case _ => ()
        dom.window.addEventListener("message", listener)
      }
    yield ()

  run {
    val initialLang       = BrowserGlue.detectInitialLanguage
    val initialHash       = BrowserGlue.currentHash
    val initialAdminRoute = AdminRoute.fromHash(initialHash, requireAdminPrefix = true)
    val initialMode       = if initialAdminRoute.isDefined then AppMode.Admin else AppMode.Storefront
    val initialSfRoute    = AppRoute.fromHash(initialHash).getOrElse(AppRoute.Catalog)

    for
      clients <- bootSharedClients
      (sfFacade, demoOtp, boClient) = clients
      appI18n  <- AdminTranslations.init(initialLang)
      _        <- UI.runStylesheet(AdminTheme.adminStylesheet)
      _        <- Sync.defer(BrowserGlue.installDocumentCss(AppTheme.documentCss + AdminTheme.documentCss))
      _        <- Sync.defer(BrowserGlue.disableScrollRestoration())
      themeCtl <- ThemeController.init(BrowserGlue.detectThemeMode, BrowserGlue.applyTheme)
      _        <- Sync.defer(BrowserGlue.installMasterDetailSplitter())
      _        <- Sync.defer(BrowserGlue.installArtworkFileBridge(appI18n))
      modeRef  <- Signal.initRef[AppMode](initialMode)
      _        <- I18n.let(appI18n.handle) {
        for
          sfState <- StorefrontState.init(
            facade = sfFacade,
            i18n = appI18n,
            initialCurrency = Currency.CZK,
            initialRoute = initialSfRoute,
            onRouteChange = r => BrowserGlue.syncHash(AppRoute.toHash(r)),
            onLanguagePersist = BrowserGlue.persistLanguage,
            theme = Some(themeCtl),
            demoOtpLookup = demoOtp,
            loadStoredToken = () => Sync.defer(BrowserGlue.getStorage(StorefrontSessionStorageKey).flatMap(raw => SessionToken(raw).toOption)),
            saveStoredToken = tok => Sync.defer(BrowserGlue.setStorage(StorefrontSessionStorageKey, tok.value)),
          )
          boState <- BackofficeState.init(
            client = boClient,
            i18n = appI18n,
            initialRoute = initialAdminRoute.getOrElse(AdminRoute.Dashboard),
            onRouteChange = r => BrowserGlue.syncHash(AdminRoute.toHash(r, prefix = "#/admin")),
            onLanguagePersist = BrowserGlue.persistLanguage,
            onDataMutated = () => sfState.refreshCatalog,
            theme = Some(themeCtl)
          )
          openAdmin: (() => Unit < Async) = () =>
            for
              _ <- modeRef.set(AppMode.Admin)
              r <- boState.route.get
              _ <- boState.navigate(r, syncHash = true)
            yield ()
          backToStorefront: (() => Unit < Async) = () =>
            for
              _ <- modeRef.set(AppMode.Storefront)
              _ <- sfState.refreshCatalog
              r <- sfState.route.get
              _ <- sfState.navigate(r, syncHash = true)
              _ <- sfState.refreshOrders
            yield ()
          _ <- Sync.defer {
            BrowserGlue.onHashChange { hash =>
              AdminRoute.fromHash(hash, requireAdminPrefix = true) match
                case Some(adminRoute) =>
                  BrowserGlue.runI18nFiber(appI18n) {
                    modeRef.set(AppMode.Admin).andThen(boState.navigate(adminRoute, syncHash = false))
                  }
                case None =>
                  AppRoute.fromHash(hash).foreach { sfRoute =>
                    BrowserGlue.runI18nFiber(appI18n) {
                      modeRef
                        .set(AppMode.Storefront)
                        .andThen(sfState.navigate(sfRoute, syncHash = false))
                        .andThen(sfState.refreshOrders)
                    }
                  }
            }
          }
          sfUi <- StorefrontApp.render(
            sfState,
            onOpenAdmin = Some(openAdmin),
            onDesignOnline = Some(openDesignStudio(sfState, appI18n)),
            designStudioHref = Some("editor/index.html")
          )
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
