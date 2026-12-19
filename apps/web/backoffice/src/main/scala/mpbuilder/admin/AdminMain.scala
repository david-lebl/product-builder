package mpbuilder.admin

import mpbuilder.httpclient.{ApiBase, HttpClients, HttpTransport}
import mpbuilder.ui.browser.PickedFileRegistry
import mpbuilder.ui.kit.components.NetworkActivity
import mpbuilder.ui.kit.reactive.UiScope

import scala.concurrent.ExecutionContext.Implicits.global

/** Production staff backoffice (`/admin/`) over the HTTP API. */
object AdminMain:

  def main(args: Array[String]): Unit =
    given UiScope = new UiScope
    val base      = ApiBase.fromPage
    val activity  = NetworkActivity.make()
    val transport = HttpTransport.tracked(HttpTransport.default, activity.started(), activity.finished())
    val ports     = BackofficePorts(
      client = HttpClients.backoffice(base, transport),
      uploads = HttpClients.backofficeUploads(base, PickedFileRegistry.slicer),
      blobs = HttpClients.blobLinks(base),
      networkActivity = Some(activity.inFlight)
    )
    BackofficeBoot.run(ports, storefrontHref = Some("../"))
