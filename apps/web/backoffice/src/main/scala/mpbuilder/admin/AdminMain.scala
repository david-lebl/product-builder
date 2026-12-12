package mpbuilder.admin

import zio.*
import mpbuilder.httpclient.{ApiBase, HttpClients, HttpTransport}
import mpbuilder.ui.browser.PickedFileRegistry
import mpbuilder.ui.kit.components.NetworkActivity
import mpbuilder.ui.kit.reactive.UiRuntime

/** Production staff backoffice (`/admin/`) over the HTTP API. */
object AdminMain:

  def main(args: Array[String]): Unit =
    val base      = ApiBase.fromPage
    val activity  = NetworkActivity.unsafeMake()
    val transport = HttpTransport.tracked(HttpTransport.default, activity.started, activity.finished)
    val ports     = BackofficePorts(
      facade = HttpClients.backoffice(base, transport),
      uploads = HttpClients.backofficeUploads(base, PickedFileRegistry.slicer),
      blobLinks = HttpClients.blobLinks(base),
      networkActivity = Some(activity.inFlight)
    )
    // The page's loads live in this scope for as long as the page is open.
    UiRuntime.run(ZIO.scoped(BackofficeBoot.run(ports, storefrontHref = Some("../")) *> ZIO.never))
