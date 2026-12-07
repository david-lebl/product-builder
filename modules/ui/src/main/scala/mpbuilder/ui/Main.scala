package mpbuilder.ui

import kyo.*
import kyo.UI.*
import mpbuilder.customers.CompanyRegistry
import mpbuilder.customers.ares.AresCompanyRegistry
import mpbuilder.customers.sample.SampleCompanyRegistry
import mpbuilder.httpclient.StorefrontHttpClients
import mpbuilder.identity.{OtpChallengeId, OtpCode, SessionToken}
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.{Currency, DesignId, Language}
import mpbuilder.storefront.StorefrontFacade
import mpbuilder.ui.browser.BrowserGlue.*
import mpbuilder.ui.i18n.Translations
import mpbuilder.ui.storefront.{AppRoute, StorefrontApp, StorefrontState}
import mpbuilder.ui.theme.{AppTheme, ThemeController}
import org.scalajs.dom
import scala.scalajs.js

/** Static client-side Storefront SPA (`#/catalog`, `#/builder`, `#/checkout`, `#/account`).
  *
  * Talks to the backend HTTP API when `window.__API_BASE_URL__` is set; otherwise runs against the
  * in-memory `SampleShowcaseRuntime`. Staff Backoffice lives in its own standalone bundle (`ui-admin`,
  * linked at `admin/index.html`).
  */
object Main extends KyoApp:

  /** Storefront session token (guest or signed-in), so a reload resumes the same cart, drafts and sign-in. */
  private val SessionStorageKey = "mpbuilder.session"

  /** Mode B (network API) when the host page sets `window.__API_BASE_URL__`; otherwise Mode A (static in-memory). */
  private def apiBaseUrl: Option[String] =
    try
      val v = dom.window.asInstanceOf[js.Dynamic].selectDynamic("__API_BASE_URL__")
      if js.isUndefined(v) || v == null then None else Option(v.toString.trim).filter(_.nonEmpty)
    catch case _: Throwable => None

  /** The storefront facade and (static demo only) the OTP inbox lookup. */
  private type ClientBundle = (StorefrontFacade, OtpChallengeId => Option[OtpCode] < Async)

  private def bootStorefrontClient: ClientBundle < Async =
    apiBaseUrl match
      case Some(base) =>
        val noDemoOtp: OtpChallengeId => Option[OtpCode] < Async = _ => None
        Sync.defer((StorefrontHttpClients.storefront(base), noDemoOtp))
      case None => bootInMemoryClient

  /** Company autofill in the static demo: demo companies first, then the real ARES straight from the browser
    * (ARES answers with `Access-Control-Allow-Origin: *`), cached for the page's lifetime.
    */
  private def demoCompanyRegistry: CompanyRegistry < Sync =
    CompanyRegistry.cached(CompanyRegistry.orElse(SampleCompanyRegistry.registry, AresCompanyRegistry()))

  private def bootInMemoryClient: ClientBundle < Async =
    demoCompanyRegistry
      .map(registry => SampleShowcaseRuntime.make(companyRegistry = registry))
      .map(rt => (rt.storefront, rt.otpInbox.codeFor))

  private def savedSession: Option[SessionToken] =
    try Option(dom.window.localStorage.getItem(SessionStorageKey)).flatMap(SessionToken(_).toOption)
    catch case _: Throwable => None

  private def persistSession(token: SessionToken): Unit < Sync =
    Sync.defer {
      try dom.window.localStorage.setItem(SessionStorageKey, token.value)
      catch case _: Throwable => ()
    }

  private def persistLanguage(lang: Language): Unit < Sync =
    Sync.defer {
      try dom.window.localStorage.setItem(LangStorageKey, lang.code)
      catch case _: Throwable => ()
    }

  private def installDocumentCss(): Unit =
    val styleEl = dom.document.createElement("style")
    styleEl.textContent = AppTheme.documentCss
    dom.document.head.appendChild(styleEl)

  /** "Design online": opens the Design Studio page (`editor/`, a separate Scala.js bundle) in a full-screen
    * iframe and attaches the confirmed design as the component's artwork. The storefront bundle only carries
    * this glue; the protocol is documented in `mpbuilder.editor.EmbedProtocol` (ui-editor).
    */
  private def openDesignStudio(sfState: StorefrontState, appI18n: mpbuilder.ui.i18n.AppI18n)(
      req: mpbuilder.ui.configurator.DesignOnlineRequest
  ): Unit < Async =
    for
      lang     <- appI18n.currentLanguage
      customer <- sfState.currentCustomer.current
      _ <- Sync.defer {
             import kyo.AllowUnsafe.embrace.danger
             def enc(v: String): String = js.URIUtils.encodeURIComponent(v)
             val theme = Option(dom.document.documentElement.getAttribute("data-theme")).getOrElse("system")
             val cutParam: Option[String] =
               if req.finishIds.exists(_.value.toLowerCase.contains("kiss")) then Some("kiss-cut")
               else if req.finishIds.exists(f => f.value.toLowerCase.contains("die") || f.value.toLowerCase.contains("contour")) then Some("die-cut")
               else None
             val params = List(
               "embed"      -> "1",
               "v"          -> "1",
               "lang"       -> lang.code,
               "theme"      -> theme,
               "category"   -> req.categoryId.value,
               "component"  -> req.componentKey.value,
               "title"      -> s"${req.categoryName} · ${req.componentLabel}",
               "w"          -> req.trimSize.width.value.toString,
               "h"          -> req.trimSize.height.value.toString,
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
             dom.document.body.appendChild(frame)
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
                   case "mpbuilder.editor.close" => closeFrame()
                   case "mpbuilder.editor.complete" =>
                     val d = data.selectDynamic("design")
                     val minDpi = d.selectDynamic("minimumDpi")
                     val art = mpbuilder.ui.configurator.DesignArtwork(
                       designId = DesignId.unsafe(String.valueOf(d.selectDynamic("id"))),
                       name = String.valueOf(d.selectDynamic("name")),
                       proofDataUrl = String.valueOf(d.selectDynamic("proofDataUrl")),
                       minimumDpi = if js.isUndefined(minDpi) || minDpi == null then None else Some(minDpi.asInstanceOf[Double].toInt),
                       bleedMm = d.selectDynamic("bleedMm").asInstanceOf[Double],
                       pageCount = d.selectDynamic("pageCount").asInstanceOf[Double].toInt,
                       trimSize = req.trimSize,
                     )
                     closeFrame()
                     val eff = I18n.let(appI18n.handle) {
                       for
                         res <- sfState.configurator.attachDesignArtwork(req.componentKey, art)
                         msg <- appI18n.now(if res.isDefined then "cfg-design-attached-toast" else "cfg-design-attach-failed")
                         _   <- sfState.showToast(msg)
                       yield ()
                     }
                     val _ = Sync.Unsafe.evalOrThrow(Fiber.initUnscoped(eff))
                   case _ => ()
             dom.window.addEventListener("message", listener)
           }
    yield ()

  run {
    val initialLang    = detectInitialLanguage
    val initialSfRoute = AppRoute.fromHash(dom.window.location.hash).getOrElse(AppRoute.Catalog)

    guardBoot {
      for
        clients <- bootStorefrontClient
        (sfClient, demoOtp) = clients
        appI18n  <- Translations.init(initialLang)
        _        <- UI.runStylesheet(AppTheme.storefrontStylesheet)
        _        <- Sync.defer(installDocumentCss())
        _        <- Sync.defer(disableScrollRestoration())
        themeCtl <- ThemeController.init(detectThemeMode, applyTheme)
        _        <- Sync.defer(installMasterDetailSplitter())
        _        <- Sync.defer(installArtworkFileBridge(appI18n))
        _ <- I18n.let(appI18n.handle) {
               for
                 sfState <- StorefrontState.init(
                              client = sfClient,
                              i18n = appI18n,
                              initialCurrency = Currency.CZK,
                              initialRoute = initialSfRoute,
                              onRouteChange = r =>
                                Sync.defer {
                                  val target = AppRoute.toHash(r)
                                  if dom.window.location.hash != target then
                                    dom.window.location.hash = target
                                  scrollToTop()
                                },
                              onLanguagePersist = persistLanguage,
                              savedSession = savedSession,
                              onSessionPersist = persistSession,
                              theme = Some(themeCtl),
                              demoOtpCode = demoOtp,
                            )
                 _ <- Sync.defer {
                        import kyo.AllowUnsafe.embrace.danger
                        val listener: js.Function1[dom.HashChangeEvent, Unit] = _ =>
                          val hash = dom.window.location.hash
                          scrollToTop()
                          AppRoute.fromHash(hash).foreach { sfRoute =>
                            val eff = I18n.let(appI18n.handle) {
                              sfState.navigate(sfRoute, syncHash = false).andThen(sfState.refreshOrders)
                            }
                            val _ = Sync.Unsafe.evalOrThrow(Fiber.initUnscoped(eff))
                          }
                        dom.window.addEventListener("hashchange", listener)
                      }
                 netActivity = apiBaseUrl.map(_ => StorefrontHttpClients.activity.inFlight)
                 sfUi <- StorefrontApp.render(
                           sfState,
                           adminHref = Some("admin/index.html"),
                           onDesignOnline = Some(openDesignStudio(sfState, appI18n)),
                           designStudioHref = Some("editor/index.html"),
                           networkActivity = netActivity,
                         )
                 _ <- UI.runMount(sfUi, "#app-root")
                 _ <- Async.never
               yield ()
             }
      yield ()
    }
  }
