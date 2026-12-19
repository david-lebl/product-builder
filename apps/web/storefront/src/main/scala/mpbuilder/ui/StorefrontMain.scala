package mpbuilder.ui

import mpbuilder.httpclient.{ApiBase, HttpClients, HttpTransport}
import mpbuilder.ui.browser.PickedFileRegistry
import mpbuilder.ui.kit.components.NetworkActivity
import mpbuilder.ui.storefront.{StorefrontBoot, StorefrontPorts}

/** Production storefront (`/`) over the HTTP API; "Admin" links the separate backoffice page at `admin/`. */
object StorefrontMain:

  def main(args: Array[String]): Unit =
    val base      = ApiBase.fromPage
    val activity  = NetworkActivity.make()
    val transport = HttpTransport.tracked(HttpTransport.default, activity.started(), activity.finished())
    val ports     = StorefrontPorts(
      client = HttpClients.storefront(base, transport),
      uploads = HttpClients.storefrontUploads(base, PickedFileRegistry.slicer),
      blobLinks = HttpClients.blobLinks(base),
      apiBaseUrl = Some(base),
      networkActivity = Some(activity.inFlight)
    )
    StorefrontBoot.run(ports, adminHref = Some("admin/"))
