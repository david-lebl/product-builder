package mpbuilder.httpclient

import mpbuilder.api.BlobPaths
import mpbuilder.backoffice.{BackofficeError, BackofficeFacade}
import mpbuilder.backoffice.http.api.BackofficeApiCodecs.given
import mpbuilder.backoffice.http.api.BackofficeEndpoints
import mpbuilder.storefront.{StorefrontError, StorefrontFacade}
import mpbuilder.storefront.http.api.StorefrontApiCodecs.given
import mpbuilder.storefront.http.api.StorefrontEndpoints
import mpbuilder.ui.files.{BlobLinks, FileSlicer, UploadIssue, UploadTransport}

/** Boot-time factory for the network-backed BFF facades ("Mode B").
  *
  * {{{
  *   val activity = NetworkActivity.unsafeMake()
  *   val sf       = HttpClients.storefront("https://api.printcraft.studio",
  *     HttpTransport.tracked(HttpTransport.default, activity.started, activity.finished))
  * }}}
  */
object HttpClients:

  /** Storefront over HTTP (OTP codes are delivered out-of-band, so there is no demo code lookup). */
  def storefront(baseUrl: String, transport: HttpTransport = HttpTransport.default): StorefrontFacade =
    new HttpStorefrontFacade(transport, baseUrl)

  /** Backoffice over HTTP. */
  def backoffice(baseUrl: String, transport: HttpTransport = HttpTransport.default): BackofficeFacade =
    new HttpBackofficeFacade(transport, baseUrl)

  /** Shopper uploads to the storefront BFF. Never counted as network activity (uploads report their own progress). */
  def storefrontUploads(
      baseUrl: String,
      slicer: FileSlicer,
      transport: HttpTransport = HttpTransport.default,
      binary: BinaryUpload = BinaryUpload.default
  ): UploadTransport =
    new HttpUploadTransport[StorefrontError](
      new TapirCaller(transport, baseUrl),
      StorefrontEndpoints.beginUpload,
      binary,
      slicer,
      UploadIssue.fromStorefront
    )

  /** Staff uploads to the backoffice BFF. Never counted as network activity (uploads report their own progress). */
  def backofficeUploads(
      baseUrl: String,
      slicer: FileSlicer,
      transport: HttpTransport = HttpTransport.default,
      binary: BinaryUpload = BinaryUpload.default
  ): UploadTransport =
    new HttpUploadTransport[BackofficeError](
      new TapirCaller(transport, baseUrl),
      BackofficeEndpoints.beginUpload,
      binary,
      slicer,
      UploadIssue.fromBackoffice
    )

  /** Download links served by the API (`BlobPaths.download`), on the API origin. */
  def blobLinks(baseUrl: String): BlobLinks =
    val root = baseUrl.stripSuffix("/")
    key => Some(root + BlobPaths.download(key))
