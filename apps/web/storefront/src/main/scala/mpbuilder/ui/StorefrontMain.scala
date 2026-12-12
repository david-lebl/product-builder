package mpbuilder.ui

import zio.*
import mpbuilder.httpclient.{ApiBase, HttpClients, HttpTransport}
import mpbuilder.ui.browser.PickedFileRegistry
import mpbuilder.ui.kit.components.NetworkActivity
import mpbuilder.ui.kit.reactive.UiRuntime
import mpbuilder.ui.storefront.{StorefrontBoot, StorefrontPorts}

/** Production storefront (`/`) over the HTTP API; "Admin" links the separate backoffice page at `admin/`. */
object StorefrontMain:

  def main(args: Array[String]): Unit =
    val base      = ApiBase.fromPage
    val activity  = NetworkActivity.unsafeMake()
    val transport = HttpTransport.tracked(HttpTransport.default, activity.started, activity.finished)
    val ports     = StorefrontPorts(
      facade = HttpClients.storefront(base, transport),
      uploads = HttpClients.storefrontUploads(base, PickedFileRegistry.slicer),
      blobLinks = HttpClients.blobLinks(base),
      apiBaseUrl = Some(base),
      networkActivity = Some(activity.inFlight)
    )
    // The page's loads live in this scope for as long as the page is open.
    UiRuntime.run(ZIO.scoped(StorefrontBoot.run(ports, adminHref = Some("admin/")) *> ZIO.never))
