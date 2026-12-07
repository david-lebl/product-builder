package mpbuilder.ui

import kyo.*
import mpbuilder.httpclient.StorefrontHttpClients
import mpbuilder.identity.{OtpChallengeId, OtpCode}
import mpbuilder.ui.browser.BrowserGlue

/** Production HTTP Storefront SPA (`#/catalog`, `#/builder`, `#/checkout`, `#/account`).
  *
  * Always talks to the backend HTTP API (using `window.__API_BASE_URL__`, defaulting to `"/"` for same-origin
  * reverse proxies such as Caddy) with zero dependency on `backend.sample`. Staff Backoffice lives in its own
  * standalone bundle (`ui-admin`, linked at `admin/index.html`).
  */
object Main extends KyoApp:

  private val noDemoOtp: OtpChallengeId => Option[OtpCode] < Async = _ => None

  run {
    val base = BrowserGlue.apiBaseUrl.getOrElse("/")
    StorefrontBoot.runStorefront(
      bootClient = Sync.defer((StorefrontHttpClients.storefront(base), noDemoOtp)),
      networkActivity = Some(StorefrontHttpClients.activity.inFlight),
    )
  }
