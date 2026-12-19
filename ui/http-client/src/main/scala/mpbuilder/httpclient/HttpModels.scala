package mpbuilder.httpclient

import java.nio.charset.StandardCharsets

/** A request body: text (JSON) or raw binary octets (upload parts). */
enum RequestBody derives CanEqual:
  case Text(text: String)
  case Bytes(bytes: Array[Byte])

/** Shared response and failure value types re-exported on the platform `HttpTransport` and `BinaryUpload` companions. */
object HttpModels:

  /** A response of any status (non-2xx responses are returned, not raised), its body read as UTF-8 text. */
  final case class Response(status: Int, body: String, headers: Seq[(String, String)] = Nil):
    def isSuccess: Boolean = status >= 200 && status < 300

  /** A response of any status whose body is raw bytes (authenticated file downloads). */
  final case class BinaryResponse(
      status: Int,
      contentType: Option[String],
      contentDisposition: Option[String],
      bytes: Array[Byte],
      headers: Seq[(String, String)] = Nil
  ):
    def isSuccess: Boolean                = status >= 200 && status < 300
    def bodyUtf8: String                  = new String(bytes, StandardCharsets.UTF_8)
    def allHeaders: Seq[(String, String)] =
      if headers.nonEmpty then headers
      else contentType.map("Content-Type" -> _).toSeq ++ contentDisposition.map("Content-Disposition" -> _).toSeq

  /** The exchange did not complete: no response was received (worth retrying). */
  final case class NetworkFailure(detail: String) derives CanEqual

  /** Extracts the filename from a `Content-Disposition` header value. */
  def fileNameOf(contentDisposition: Option[String]): Option[String] =
    contentDisposition.flatMap { cd =>
      val idx = cd.indexOf("filename=")
      if idx < 0 then None
      else Some(cd.substring(idx + 9).trim.stripPrefix("\"").takeWhile(c => c != '"' && c != ';')).filter(_.nonEmpty)
    }
