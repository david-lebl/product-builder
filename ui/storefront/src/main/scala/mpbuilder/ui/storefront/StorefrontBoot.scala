package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.HtmlElement
import mpbuilder.identity.SessionToken
import mpbuilder.shared.{Currency, Language}
import mpbuilder.ui.browser.BrowserGlue.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.ThemeController
import mpbuilder.ui.storefront.i18n.StorefrontTranslations
import org.scalajs.dom

import scala.concurrent.{ExecutionContext, Future}

/** Boots the storefront in the browser: `#/…` hash routing, language / session persistence, the Design Studio
  * iframe. [[run]] is the whole production page; the unified static demo composes [[state]] and [[view]] with the
  * backoffice on one page.
  */
object StorefrontBoot:

  /** Storefront session token (guest or signed-in), so a reload resumes the same cart, drafts and sign-in. The
    * Design Studio reads the same key to sync designs under the shopper's session.
    */
  private val SessionStorageKey = "mpbuilder.session"

  /** Relative path of the Design Studio page (`apps/web/studio`), deployed next to the storefront. */
  val DesignStudioHref = "editor/index.html"

  def initialRoute: AppRoute = AppRoute.fromHash(dom.window.location.hash).getOrElse(AppRoute.Catalog)

  private def savedSession: Option[SessionToken] =
    try Option(dom.window.localStorage.getItem(SessionStorageKey)).flatMap(SessionToken(_).toOption)
    catch case _: Throwable => None

  private def persistSession(token: SessionToken): Unit =
    try dom.window.localStorage.setItem(SessionStorageKey, token.value)
    catch case _: Throwable => ()

  /** The storefront state, mirroring its route into `location.hash` and persisting language and session. */
  def state(
      ports: StorefrontPorts,
      appI18n: AppI18n[Language],
      themeCtl: ThemeController,
      initialRoute: AppRoute
  )(using UiScope, ExecutionContext): Future[StorefrontState] =
    StorefrontState.init(
      client = ports.client,
      i18n = appI18n,
      initialCurrency = Currency.CZK,
      initialRoute = initialRoute,
      onRouteChange = r => syncHash(AppRoute.toHash(r)),
      onLanguagePersist = persistLanguage,
      savedSession = savedSession,
      onSessionPersist = persistSession,
      theme = Some(themeCtl),
      demoOtpCode = ports.demoOtpCode
    )(ports.uploads, ports.blobLinks)

  /** Follows a `hashchange` to a storefront route (back/forward, typed URL); other hashes are ignored. */
  def followHash(state: StorefrontState, hash: String)(using ExecutionContext): Future[Unit] =
    AppRoute.fromHash(hash) match
      case Some(route) => state.navigate(route, syncHash = false).map(_ => state.refreshOrders)
      case None        => Future.unit

  /** The storefront page UI, with "Design online" opening the Design Studio in an iframe. */
  def view(
      state: StorefrontState,
      ports: StorefrontPorts,
      appI18n: AppI18n[Language],
      adminHref: Option[String],
      showDemoNote: Boolean
  ): HtmlElement =
    StorefrontApp.render(
      state,
      adminHref = adminHref,
      onDesignOnline = Some(DesignStudioFrame.open(state, appI18n, ports.apiBaseUrl)),
      designStudioHref = Some(DesignStudioHref),
      networkActivity = ports.networkActivity,
      showDemoNote = showDemoNote
    )

  /** The standalone storefront page, mounted at `#app-root`. `adminHref` links the staff backoffice. */
  def run(ports: StorefrontPorts, adminHref: Option[String]): Unit =
    import scala.concurrent.ExecutionContext.Implicits.global
    // The page's loads live in this scope for as long as the page is open.
    given UiScope = new UiScope
    guardBoot {
      val appI18n  = StorefrontTranslations.init(detectInitialLanguage)
      val themeCtl = installPage(appI18n, StorefrontTheme.pageCss, StorefrontTheme.pageDocumentCss)
      state(ports, appI18n, themeCtl, initialRoute).map { sfState =>
        onHashChange(hash => followHash(sfState, hash))
        mount("#app-root", view(sfState, ports, appI18n, adminHref, showDemoNote = false))
      }
    }
end StorefrontBoot
