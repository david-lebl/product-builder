package mpbuilder.ui

import kyo.*
import mpbuilder.ui.shared.KyoOps.*
import mpbuilder.httpclient.{ApiBase, HttpClients}
import mpbuilder.ui.browser.PickedFileRegistry
import mpbuilder.ui.storefront.{StorefrontBoot, StorefrontPorts}

/** Production storefront (`/`) over the HTTP API; "Admin" links the separate backoffice page at `admin/`. */
object StorefrontMain extends KyoApp:

  run {
    val base = ApiBase.fromPage
    StorefrontBoot.run(
      StorefrontPorts(
        facade = HttpClients.storefront(base),
        uploads = HttpClients.storefrontUploads(base, PickedFileRegistry.slicer),
        blobLinks = HttpClients.blobLinks(base),
        apiBaseUrl = Some(base),
        networkActivity = Some(HttpClients.activity.inFlight)
      ),
      adminHref = Some("admin/")
    )
  }
