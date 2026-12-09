package mpbuilder.backoffice
package http.api

import mpbuilder.api.ApiConventions
import mpbuilder.artwork.{PartNumber, UploadId}
import mpbuilder.design.{ProductionFileRole, ProductionOutputId}

/** URL layout of the role-based Staff Backoffice BFF (`/api/v1/admin`), shared by the kyo-http routes
  * (`02-i-http`) and the HTTP clients (`modules/ui-http-client`). Every endpoint except login requires
  * `Authorization: Bearer <staff SessionToken>`; role checks are enforced by `BackofficeFacade`.
  */
object BackofficeApi:
  val Base: String                    = s"/api/${ApiConventions.apiVersion}/admin"
  def seg(raw: String): String        = ApiConventions.segment(raw)
  def path(segments: String*): String = (Base +: segments).mkString("/")

  /** Prefix of the part URLs of a staged upload sent through the API: `PUT {uploadParts(id)}{n}`. */
  def uploadParts(id: UploadId): String = path("uploads", seg(id.value), "parts") + "/"

  /** Where part `part` of a staged upload is `PUT` when it travels through the API. */
  def uploadPart(id: UploadId, part: PartNumber): String = uploadParts(id) + part.value

  /** Staff-authenticated download URL for a generated manufacturing PDF file. */
  def productionFileDownload(outputId: ProductionOutputId, role: ProductionFileRole): String =
    path("production-outputs", seg(outputId.value), "files", seg(role.toString))

  object Tags:
    val Auth       = "Backoffice · Auth"
    val Dashboard  = "Backoffice · Dashboard"
    val Orders     = "Backoffice · Order Intake"
    val Artwork    = "Backoffice · Artwork Review"
    val Production = "Backoffice · Manufacturing PDFs"
    val Catalog    = "Backoffice · Catalog Manager"
    val Pricing    = "Backoffice · Pricing Manager"
    val Customers  = "Backoffice · Customers"
    val Staff      = "Backoffice · Staff Directory"
    val Settings   = "Backoffice · Store Settings"
