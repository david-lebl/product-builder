package mpbuilder.httpclient

import kyo.*
import mpbuilder.admin.port.{BackofficeClient, BackofficeUploads}
import mpbuilder.api.BlobPaths
import mpbuilder.backoffice.BackofficeError
import mpbuilder.backoffice.http.api.BackofficeApi
import mpbuilder.backoffice.http.api.BackofficeApiCodecs.given
import mpbuilder.storefront.{StorefrontError, StorefrontFacade}
import mpbuilder.storefront.http.api.StorefrontApi
import mpbuilder.storefront.http.api.StorefrontApiCodecs.given
import mpbuilder.ui.components.NetworkActivity
import mpbuilder.ui.files.{BlobLinks, FileSlicer, UploadIssue, UploadTransport}

/** Boot-time factory for the network-backed Kyo client ports ("Mode B").
  *
  * {{{
  *   val sf = HttpClients.storefront("https://api.printcraft.studio")
  *   StorefrontApp.render(state, networkActivity = Some(HttpClients.activity.inFlight))
  * }}}
  */
object HttpClients:

  /** Page-wide in-flight request counter shared by every client built with the default transport. */
  val activity: NetworkActivity =
    import AllowUnsafe.embrace.danger
    NetworkActivity.unsafeInit()

  /** The platform transport, counted in [[activity]]. */
  def defaultTransport: HttpTransport = HttpTransport.tracked(HttpTransport.default, activity)

  def backofficeFacade(baseUrl: String, transport: HttpTransport = defaultTransport): HttpBackofficeFacade =
    new HttpBackofficeFacade(transport, baseUrl)

  /** Storefront over HTTP (OTP codes are delivered out-of-band, so there is no demo code lookup). */
  def storefront(baseUrl: String, transport: HttpTransport = defaultTransport): StorefrontFacade =
    new HttpStorefrontFacade(transport, baseUrl)

  def backoffice(baseUrl: String, transport: HttpTransport = defaultTransport): BackofficeClient =
    BackofficeClient.fromFacade(backofficeFacade(baseUrl, transport))

  /** Shopper uploads to the storefront BFF. Not counted in [[activity]] (uploads report their own progress). */
  def storefrontUploads(
      baseUrl: String,
      slicer: FileSlicer,
      transport: HttpTransport = HttpTransport.default,
      binary: BinaryUpload = BinaryUpload.default
  ): UploadTransport =
    new HttpUploadTransport[StorefrontError](
      new ApiCaller(transport, baseUrl),
      StorefrontApi.path("uploads"),
      binary,
      slicer,
      UploadIssue.fromStorefront
    )

  /** Staff uploads to the backoffice BFF. Not counted in [[activity]] (uploads report their own progress). */
  def backofficeUploads(
      baseUrl: String,
      slicer: FileSlicer,
      transport: HttpTransport = HttpTransport.default,
      binary: BinaryUpload = BinaryUpload.default
  ): UploadTransport =
    new HttpUploadTransport[BackofficeError](
      new ApiCaller(transport, baseUrl),
      BackofficeApi.path("uploads"),
      binary,
      slicer,
      BackofficeUploads.issueOf
    )

  /** Download links served by the API (`BlobPaths.download`), on the API origin. */
  def blobLinks(baseUrl: String): BlobLinks =
    val root = baseUrl.stripSuffix("/")
    key => Some(root + BlobPaths.download(key))
