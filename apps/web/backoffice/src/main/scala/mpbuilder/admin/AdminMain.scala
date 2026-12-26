package mpbuilder.admin

import cats.effect.{IO, IOApp}
import mpbuilder.httpclient.{ApiBase, HttpClients}
import mpbuilder.ui.shared.files.PickedFileRegistry

/** Production staff backoffice (`/admin/`) over the HTTP API. */
object AdminMain extends IOApp.Simple:

  def run: IO[Unit] = {
    val base = ApiBase.fromPage
    BackofficeBoot
      .run(
        BackofficePorts(
          facade = HttpClients.backoffice(base),
          uploads = HttpClients.backofficeUploads(base, PickedFileRegistry.slicer),
          blobLinks = HttpClients.blobLinks(base),
          networkActivity = Some(HttpClients.activity)
        ),
        storefrontHref = Some("../")
      )
      .useForever
  }
