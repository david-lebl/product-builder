package mpbuilder.api

import mpbuilder.shared.BlobKey

/** Error envelope on the wire: a human-readable `message` plus the typed, round-trippable `error`. */
final case class ApiError[E](message: String, error: E)

/** `/healthz` & `/readyz` payload. */
final case class HealthStatus(status: String, storage: String, version: String)

/** Transport-neutral HTTP conventions shared by the server routes (JVM) and the HTTP clients (JVM + JS). */
object ApiConventions:

  val apiVersion = "v1"

  /** Percent-encodes one path segment (ids are validated, but stay safe for any character). */
  def segment(raw: String): String =
    java.net.URLEncoder.encode(raw, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20")

  /** Maps a facade error to its HTTP status by inspecting the (possibly wrapped) error case name.
    *
    * Wrappers of exactly one error (`ArtworkFailure(ArtworkError.FileRejected(ContentRejection.TooLarge(…)))`) are
    * unwrapped down to the innermost cause first.
    */
  def statusOf(error: Product): Int =
    val name   = error.productPrefix
    val nested = error.productIterator.collectFirst {
      case p: Product if error.productArity == 1 && isErrorType(p) => p
    }
    nested match
      case Some(inner) => statusOf(inner)
      case None        =>
        if Set("Unauthenticated", "InvalidCredentials", "SessionExpired", "SessionNotFound", "SessionRevoked").exists(
            name.contains
          )
        then 401
        else if Set(
            "Forbidden",
            "AccessDenied",
            "NotOwned",
            "NotACustomerSession",
            "NotAShopperSession",
            "NotAnEmployeeSession",
            "AccountNotActive"
          ).exists(name.contains)
        then 403
        else if name == "UploadExpired" then 410
        else if name == "TooManyOpenUploads" then 429
        else if name.contains("NotFound") then 404
        else if name.contains("TooLarge") then 413
        else if name == "UnsupportedFormat" then 415
        else if name == "UnsafeContent" then 422
        else if Set(
            "Already",
            "InUse",
            "Conflict",
            "Exists",
            "Locked",
            "NotEditable",
            "PendingAssetUploads",
            "UploadNotReceived",
            "PurposeMismatch",
            "UnexpectedPart",
            "TransferMismatch"
          ).exists(name.contains)
        then 409
        else if Set("StorageUnavailable", "RegistryUnavailable").contains(name) then 503
        else 400

  private def isErrorType(p: Product): Boolean =
    val cls = p.getClass.getName
    cls.contains("Error") || cls.contains("Rejection")

/** URL layout of stored file downloads (`GET /api/v1/blobs/<key>`), shared by the server route and the clients.
  * Download links are always derived from a [[BlobKey]] here, never persisted.
  */
object BlobPaths:
  val Base: String = s"/api/${ApiConventions.apiVersion}/blobs"

  /** Root-relative download URL of the object stored under `key`. */
  def download(key: BlobKey): String =
    key.value.split('/').map(ApiConventions.segment).mkString(s"$Base/", "/", "")
