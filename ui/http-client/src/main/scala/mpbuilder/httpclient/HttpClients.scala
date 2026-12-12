package mpbuilder.httpclient

import cats.effect.IO
import mpbuilder.api.BlobPaths
import mpbuilder.backoffice.{BackofficeError, BackofficeFacade}
import mpbuilder.backoffice.http.api.BackofficeApiCodecs.given
import mpbuilder.backoffice.http.api.BackofficeEndpoints
import mpbuilder.storefront.{StorefrontError, StorefrontFacade}
import mpbuilder.storefront.http.api.StorefrontApiCodecs.given
import mpbuilder.storefront.http.api.StorefrontEndpoints
import mpbuilder.ui.ports.{BlobLinks, FileSlicer, NetworkActivity, UploadIssue, UploadTransport}
import sttp.client4.Backend

/** Boot-time factory for the network-backed BFF facades ("Mode B"), built on the shared Tapir endpoints.
  *
  * {{{
  *   val sf = HttpClients.storefront("https://api.printcraft.studio")
  *   StorefrontApp.render(state, networkActivity = Some(HttpClients.activity))
  * }}}
  */
object HttpClients:

  /** Page-wide in-flight request counter shared by every client built with the default backend. */
  val activity: NetworkActivity = new NetworkActivity

  /** The platform sttp4 backend, counted in [[activity]]. */
  def defaultBackend: Backend[IO] = HttpBackend.tracked(HttpBackend.default, activity)

  /** Storefront over HTTP (OTP codes are delivered out-of-band, so there is no demo code lookup). */
  def storefront(baseUrl: String, backend: Backend[IO] = defaultBackend): StorefrontFacade =
    new HttpStorefrontFacade(backend, baseUrl)

  /** Backoffice over HTTP. */
  def backoffice(baseUrl: String, backend: Backend[IO] = defaultBackend): BackofficeFacade =
    new HttpBackofficeFacade(backend, baseUrl)

  /** Shopper uploads to the storefront BFF. Not counted in [[activity]] (uploads report their own progress). */
  def storefrontUploads(
      baseUrl: String,
      slicer: FileSlicer,
      backend: Backend[IO] = HttpBackend.default,
      binary: BinaryUpload = BinaryUpload.default
  ): UploadTransport =
    new HttpUploadTransport[StorefrontError](
      new TapirCaller(backend, baseUrl),
      StorefrontEndpoints.beginUpload,
      binary,
      slicer,
      UploadIssue.fromStorefront
    )

  /** Staff uploads to the backoffice BFF. Not counted in [[activity]] (uploads report their own progress). */
  def backofficeUploads(
      baseUrl: String,
      slicer: FileSlicer,
      backend: Backend[IO] = HttpBackend.default,
      binary: BinaryUpload = BinaryUpload.default
  ): UploadTransport =
    new HttpUploadTransport[BackofficeError](
      new TapirCaller(backend, baseUrl),
      BackofficeEndpoints.beginUpload,
      binary,
      slicer,
      UploadIssue.fromBackoffice
    )

  /** Download links served by the API (`BlobPaths.download`), on the API origin. */
  def blobLinks(baseUrl: String): BlobLinks =
    val root = baseUrl.stripSuffix("/")
    key => Some(root + BlobPaths.download(key))
