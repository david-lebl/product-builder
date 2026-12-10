package mpbuilder.admin

import kyo.*
import mpbuilder.ui.shared.KyoOps.*
import mpbuilder.httpclient.{ApiBase, HttpClients}
import mpbuilder.ui.browser.PickedFileRegistry

/** Production staff backoffice (`/admin/`) over the HTTP API. */
object AdminMain extends KyoApp:

  run {
    val base = ApiBase.fromPage
    BackofficeBoot.run(
      BackofficePorts(
        facade = HttpClients.backoffice(base),
        uploads = HttpClients.backofficeUploads(base, PickedFileRegistry.slicer),
        blobLinks = HttpClients.blobLinks(base),
        networkActivity = Some(HttpClients.activity.inFlight)
      ),
      storefrontHref = Some("../")
    )
  }
