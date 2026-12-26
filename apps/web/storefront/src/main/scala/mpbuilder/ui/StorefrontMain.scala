package mpbuilder.ui

import cats.effect.{IO, IOApp}
import mpbuilder.httpclient.{ApiBase, HttpClients}
import mpbuilder.ui.shared.files.PickedFileRegistry
import mpbuilder.ui.storefront.{StorefrontBoot, StorefrontPorts}

/** Production storefront (`/`) over the HTTP API; "Admin" links the separate backoffice page at `admin/`. */
object StorefrontMain extends IOApp.Simple:

  def run: IO[Unit] = {
    val base = ApiBase.fromPage
    StorefrontBoot
      .run(
        StorefrontPorts(
          facade = HttpClients.storefront(base),
          uploads = HttpClients.storefrontUploads(base, PickedFileRegistry.slicer),
          blobLinks = HttpClients.blobLinks(base),
          apiBaseUrl = Some(base),
          networkActivity = Some(HttpClients.activity)
        ),
        adminHref = Some("admin/")
      )
      .useForever
  }
