package mpbuilder.storefront
package http.api

import mpbuilder.api.ApiConventions
import mpbuilder.artwork.{PartNumber, UploadId}
import mpbuilder.design.AssetId

/** URL layout of the customer-facing Storefront BFF (`/api/v1/storefront`), shared by the kyo-http
  * routes (`02-i-http`) and the HTTP clients (`modules/ui-http-client`).
  */
object StorefrontApi:
  val Base: String                    = s"/api/${ApiConventions.apiVersion}/storefront"
  def seg(raw: String): String        = ApiConventions.segment(raw)
  def path(segments: String*): String = (Base +: segments).mkString("/")

  /** Prefix of the part URLs of a staged upload sent through the API: `PUT {uploadParts(id)}{n}`. */
  def uploadParts(id: UploadId): String = path("uploads", seg(id.value), "parts") + "/"

  /** Where part `part` of a staged upload is `PUT` when it travels through the API. */
  def uploadPart(id: UploadId, part: PartNumber): String = uploadParts(id) + part.value

  /** Authenticated download URL of an owned Design Studio photo asset. */
  def designAssetDownload(assetId: AssetId): String = path("designs", "assets", seg(assetId.value))

  /** Header carrying a guest order link's secret on the `/order-link` routes. A header rather than a path segment,
    * so the secret stays out of URLs (access logs, proxies).
    */
  val OrderKeyHeader: String = "X-Order-Key"

  object Tags:
    val Catalog  = "Storefront · Catalog & Product Builder"
    val Auth     = "Storefront · Session & Authentication"
    val Cart     = "Storefront · Cart"
    val Registry = "Storefront · Company Registry"
    val Checkout = "Storefront · Checkout"
    val Me       = "Storefront · My Account"
    val Link     = "Storefront · Guest Order Link"
    val Artwork  = "Storefront · Artwork"
    val Designs  = "Storefront · Design Studio"
