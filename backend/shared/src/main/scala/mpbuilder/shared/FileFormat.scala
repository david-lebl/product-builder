package mpbuilder.shared

import kyo.*

import java.nio.charset.StandardCharsets

// ── Uploaded file formats (detected from content, never from the client's MIME claim) ──

/** File formats the platform can recognise from their leading bytes.
  *
  * `inlineSafe` = may be displayed inline by the browser when served with this exact type (raster images cannot
  * run script; PDF viewers sandbox document JavaScript away from the page origin).
  *
  * Which of them are *accepted* is configuration (see `ArtworkStoragePolicy`); a format missing from this enum
  * (archives, HTML, executables, …) can never be accepted. The canonical [[mimeType]] is what we store and serve,
  * so a client cannot make us serve e.g. `text/html` by declaring it.
  */
enum FileFormat(val id: String, val mediaType: MediaType, val extension: String, val inlineSafe: Boolean) derives CanEqual:
  case Pdf  extends FileFormat("pdf", MediaType.Pdf, "pdf", true)
  case Tiff extends FileFormat("tiff", MediaType.Tiff, "tif", false)
  case Png  extends FileFormat("png", MediaType.Png, "png", true)
  case Jpeg extends FileFormat("jpeg", MediaType.Jpeg, "jpg", true)
  case Webp extends FileFormat("webp", MediaType.Webp, "webp", true)
  /** Vector proofs (Design Studio). Scriptable, so it is content-checked on ingest and never served inline. */
  case Svg  extends FileFormat("svg", MediaType.Svg, "svg", false)
  case Eps  extends FileFormat("eps", MediaType.PostScript, "eps", false)
  case Psd  extends FileFormat("psd", MediaType.Photoshop, "psd", false)

  /** The canonical media type as a string (e.g. a `Content-Type` header value). */
  def mimeType: String = mediaType.value

object FileFormat:

  private val byId: Map[String, FileFormat] =
    values.map(f => f.id -> f).toMap ++ Map("jpg" -> Jpeg, "tif" -> Tiff, "ps" -> Eps)

  def fromId(raw: String): Option[FileFormat] = byId.get(raw.trim.toLowerCase)

  def fromMediaType(mediaType: MediaType): Option[FileFormat] = values.find(_.mediaType == mediaType)

  /** Bytes [[sniff]] needs to recognise every format. */
  val SniffBytes: Int = 4096

  /** Detects the format from magic bytes. `None` = unknown / not a supported format. */
  def sniff(bytes: Chunk[Byte]): Option[FileFormat] =
    def at(offset: Int, sig: Int*): Boolean =
      bytes.size >= offset + sig.size && sig.indices.forall(i => (bytes(offset + i) & 0xff) == sig(i))
    def ascii(offset: Int, s: String): Boolean = at(offset, s.map(_.toInt)*)

    if at(0, 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a) then Some(Png)
    else if at(0, 0xff, 0xd8, 0xff) then Some(Jpeg)
    else if ascii(0, "II*\u0000") || ascii(0, "MM\u0000*") then Some(Tiff)
    else if ascii(0, "RIFF") && ascii(8, "WEBP") then Some(Webp)
    else if ascii(0, "8BPS") then Some(Psd)
    else if ascii(0, "%!PS-Adobe") || at(0, 0xc5, 0xd0, 0xd3, 0xc6) then Some(Eps)
    // PDF readers accept the header anywhere in the first 1 KiB.
    else if headText(bytes, 1024).contains("%PDF-") then Some(Pdf)
    else if looksLikeSvg(bytes) then Some(Svg)
    else None

  private def headText(bytes: Chunk[Byte], max: Int): String =
    new String(bytes.take(max).toArray, StandardCharsets.ISO_8859_1)

  private def looksLikeSvg(bytes: Chunk[Byte]): Boolean =
    val head = new String(bytes.take(4096).toArray, StandardCharsets.UTF_8).stripPrefix("\uFEFF").trim.toLowerCase
    (head.startsWith("<svg") || head.startsWith("<?xml") || head.startsWith("<!--") || head.startsWith("<!doctype svg")) &&
    head.contains("<svg")

  // Attribute checks only look inside tags (`<…>`): escaped user text (`&lt;`) never matches them.
  private val ScriptPatterns: List[(scala.util.matching.Regex, String)] = List(
    "<script".r                                  -> "contains a <script> element",
    "<!entity".r                                 -> "declares XML entities",
    "<(iframe|embed|object)[\\s>/]".r            -> "embeds external documents",
    "<[a-z][^>]*javascript:".r                   -> "contains a javascript: URL",
    "<[a-z][^>]*[\\s/\"']on[a-z]+\\s*=".r        -> "contains an inline event handler",
    "<[a-z][^>]*=\\s*[\"']?\\s*data:text/".r     -> "references a text/html data URL",
  )

  /** Rejects SVG documents that could execute script when opened directly. Defence in depth: blobs are also
    * served as attachments with a sandboxing CSP.
    */
  def checkSvgSafety(bytes: Chunk[Byte]): Either[String, Unit] =
    val text = new String(bytes.toArray, StandardCharsets.UTF_8).toLowerCase
    ScriptPatterns.collectFirst { case (re, why) if re.findFirstIn(text).isDefined => why }.toLeft(())
