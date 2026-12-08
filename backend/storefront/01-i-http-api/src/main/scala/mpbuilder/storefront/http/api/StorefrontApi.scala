package mpbuilder.storefront
package http.api

import mpbuilder.api.ApiConventions
import mpbuilder.artwork.{PartNumber, UploadId}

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

  object Tags:
    val Catalog  = "Storefront · Catalog & Product Builder"
    val Auth     = "Storefront · Session & Authentication"
    val Cart     = "Storefront · Cart"
    val Registry = "Storefront · Company Registry"
    val Checkout = "Storefront · Checkout"
    val Me       = "Storefront · My Account"
    val Artwork  = "Storefront · Artwork"
