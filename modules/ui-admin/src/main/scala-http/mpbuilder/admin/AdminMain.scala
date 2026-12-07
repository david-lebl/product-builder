package mpbuilder.admin

import kyo.*
import mpbuilder.httpclient.BackofficeHttpClients
import mpbuilder.ui.browser.BrowserGlue

/** Production HTTP Staff Backoffice SPA (`out/site/admin/`).
  *
  * Always talks to the backend HTTP API (using `window.__API_BASE_URL__`, defaulting to `"/"` for same-origin
  * reverse proxies such as Caddy) with zero dependency on `backend.sample`.
  */
object AdminMain extends KyoApp:

  run {
    val base = BrowserGlue.apiBaseUrl.getOrElse("/")
    AdminBoot.runBackoffice(
      bootClient = Sync.defer(BackofficeHttpClients.backoffice(base)),
      networkActivity = Some(BackofficeHttpClients.activity.inFlight),
    )
  }
