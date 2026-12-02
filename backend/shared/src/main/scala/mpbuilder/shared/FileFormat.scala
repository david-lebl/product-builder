package mpbuilder.shared

import java.nio.charset.StandardCharsets
import kyo.Chunk

/** Supported artwork & preview file formats identified by magic bytes / content inspection. */
enum FileFormat(val mimeType: String, val inlineSafe: Boolean):
  case Pdf  extends FileFormat("application/pdf", inlineSafe = true)
  case Png  extends FileFormat("image/png", inlineSafe = true)
  case Jpeg extends FileFormat("image/jpeg", inlineSafe = true)
  case Webp extends FileFormat("image/webp", inlineSafe = true)
  case Tiff extends FileFormat("image/tiff", inlineSafe = false)
  case Svg  extends FileFormat("image/svg+xml", inlineSafe = false)
  case Eps  extends FileFormat("application/postscript", inlineSafe = false)
  case Psd  extends FileFormat("image/vnd.adobe.photoshop", inlineSafe = false)

object FileFormat:

  private val PdfHeaderWindow = 1024
  private val PngMagic        =
    Array(0x89.toByte, 0x50.toByte, 0x4e.toByte, 0x47.toByte, 0x0d.toByte, 0x0a.toByte, 0x1a.toByte, 0x0a.toByte)
  private val JpegMagic      = Array(0xff.toByte, 0xd8.toByte, 0xff.toByte)
  private val PdfMagic       = "%PDF-".getBytes(StandardCharsets.US_ASCII)
  private val RiffMagic      = "RIFF".getBytes(StandardCharsets.US_ASCII)
  private val WebpMagic      = "WEBP".getBytes(StandardCharsets.US_ASCII)
  private val PsdMagic       = "8BPS".getBytes(StandardCharsets.US_ASCII)
  private val TiffLe         = Array(0x49.toByte, 0x49.toByte, 0x2a.toByte, 0x00.toByte)
  private val TiffBe         = Array(0x4d.toByte, 0x4d.toByte, 0x00.toByte, 0x2a.toByte)
  private val BigTiffLe      = Array(0x49.toByte, 0x49.toByte, 0x2b.toByte, 0x00.toByte)
  private val BigTiffBe      = Array(0x4d.toByte, 0x4d.toByte, 0x00.toByte, 0x2b.toByte)
  private val BinaryEpsMagic = Array(0xc5.toByte, 0xd0.toByte, 0xd3.toByte, 0xc6.toByte)
  private val AsciiEpsPrefix = "%!PS-Adobe-"

  private val StandardXmlEntities = Set("amp", "lt", "gt", "quot", "apos")

  private val ScriptPattern       = "(?is)<\\s*(?:[a-z0-9_-]+:)?script(?:[\\s>/]|$)".r
  private val EntityDeclPattern   = "(?is)<!\\s*(?:ENTITY|DOCTYPE)\\b".r
  private val NamedEntityPattern  = "(?i)&([a-z][a-z0-9._-]*);".r
  private val EmbeddedTagPattern  = "(?is)<\\s*(?:[a-z0-9_-]+:)?(?:iframe|embed|object)(?:[\\s>/]|$)".r
  private val EventHandlerPattern = "(?is)(?:^|[\\s/>\"'])on[a-z][a-z0-9_-]*\\s*=".r
  private val NumericHexEntity    = "&#x([0-9a-fA-F]+);".r
  private val NumericDecEntity    = "&#([0-9]+);".r
  private val AttrValuePattern    = "(?s)\"([^\"]*)\"|'([^']*)'".r

  def detect(bytes: Chunk[Byte]): Option[FileFormat] =
    detect(bytes.toArray)

  def detect(bytes: Array[Byte]): Option[FileFormat] =
    if bytes.isEmpty then None
    else if startsWith(bytes, 0, PngMagic) then Some(FileFormat.Png)
    else if startsWith(bytes, 0, JpegMagic) then Some(FileFormat.Jpeg)
    else if bytes.length >= 12 && startsWith(bytes, 0, RiffMagic) && startsWith(bytes, 8, WebpMagic) then
      Some(FileFormat.Webp)
    else if isTiff(bytes) then Some(FileFormat.Tiff)
    else if isPsd(bytes) then Some(FileFormat.Psd)
    else if startsWith(bytes, 0, BinaryEpsMagic) then Some(FileFormat.Eps)
    else if indexOf(bytes, PdfMagic, math.min(bytes.length, PdfHeaderWindow)) >= 0 then Some(FileFormat.Pdf)
    else if isAsciiEps(bytes) then Some(FileFormat.Eps)
    else if isSvg(bytes) then Some(FileFormat.Svg)
    else None

  /** Rejects SVGs with active content, XML entities, embedded HTML elements, event handlers, or dangerous URLs. */
  def validateSvgSafety(bytes: Chunk[Byte]): Either[String, Unit] =
    validateSvgSafety(bytes.toArray)

  def validateSvgSafety(bytes: Array[Byte]): Either[String, Unit] =
    if bytes.exists(_ == 0.toByte) then Left("SVG contains NUL bytes")
    else
      val raw = new String(bytes, StandardCharsets.UTF_8)
      if ScriptPattern.findFirstIn(raw).isDefined then Left("SVG contains disallowed <script> element")
      else if EntityDeclPattern.findFirstIn(raw).isDefined then
        Left("SVG contains disallowed DOCTYPE or ENTITY declaration")
      else if hasCustomNamedEntity(raw) then Left("SVG contains disallowed named XML entity")
      else if EmbeddedTagPattern.findFirstIn(raw).isDefined then
        Left("SVG contains disallowed <iframe>, <embed>, or <object> element")
      else if EventHandlerPattern.findFirstIn(raw).isDefined then
        Left("SVG contains disallowed inline on*= event handler")
      else if hasDangerousScheme(raw) then Left("SVG contains disallowed javascript: or data:text/ reference")
      else Right(())

  private def hasCustomNamedEntity(text: String): Boolean =
    NamedEntityPattern.findAllMatchIn(text).exists(m => !StandardXmlEntities.contains(m.group(1).toLowerCase))

  private def hasDangerousScheme(raw: String): Boolean =
    def normalize(s: String): String =
      decodeNumericEntities(s).filterNot(c => c.isWhitespace || c < ' ').toLowerCase

    def checkValue(v: String): Boolean =
      val norm = normalize(v)
      norm.contains("javascript:") || norm.contains("data:text/")

    val inAttrs = AttrValuePattern.findAllMatchIn(raw).exists { m =>
      val v = Option(m.group(1)).getOrElse(m.group(2))
      checkValue(v)
    }
    inAttrs || {
      val normWhole = normalize(raw)
      normWhole.contains("javascript:") || normWhole.contains("data:text/")
    }

  private def decodeNumericEntities(input: String): String =
    val hexDecoded = NumericHexEntity.replaceAllIn(
      input,
      m =>
        scala.util
          .Try(Integer.parseInt(m.group(1), 16))
          .toOption
          .filter(cp => cp > 0 && Character.isValidCodePoint(cp))
          .map(cp => java.util.regex.Matcher.quoteReplacement(new String(Character.toChars(cp))))
          .getOrElse("")
    )
    NumericDecEntity.replaceAllIn(
      hexDecoded,
      m =>
        scala.util
          .Try(Integer.parseInt(m.group(1), 10))
          .toOption
          .filter(cp => cp > 0 && Character.isValidCodePoint(cp))
          .map(cp => java.util.regex.Matcher.quoteReplacement(new String(Character.toChars(cp))))
          .getOrElse("")
    )

  private def startsWith(haystack: Array[Byte], offset: Int, needle: Array[Byte]): Boolean =
    if offset < 0 || offset + needle.length > haystack.length then false
    else
      var i = 0
      while i < needle.length && haystack(offset + i) == needle(i) do i += 1
      i == needle.length

  private def indexOf(haystack: Array[Byte], needle: Array[Byte], limit: Int): Int =
    val end = limit - needle.length
    var i   = 0
    while i <= end do
      if startsWith(haystack, i, needle) then return i
      i += 1
    -1

  private def isTiff(bytes: Array[Byte]): Boolean =
    startsWith(bytes, 0, TiffLe) || startsWith(bytes, 0, TiffBe) ||
      startsWith(bytes, 0, BigTiffLe) || startsWith(bytes, 0, BigTiffBe)

  private def isPsd(bytes: Array[Byte]): Boolean =
    bytes.length >= 6 && startsWith(bytes, 0, PsdMagic) &&
      bytes(4) == 0.toByte && (bytes(5) == 1.toByte || bytes(5) == 2.toByte)

  private def isAsciiEps(bytes: Array[Byte]): Boolean =
    val head = stripLeadingBomAndWs(new String(bytes, 0, math.min(bytes.length, 256), StandardCharsets.UTF_8))
    head.startsWith(AsciiEpsPrefix)

  private def isSvg(bytes: Array[Byte]): Boolean =
    if bytes.exists(_ == 0.toByte) then false
    else
      val head = new String(bytes, 0, math.min(bytes.length, 8192), StandardCharsets.UTF_8)
      val root = skipXmlPreamble(head)
      if root.length >= 4 && root.substring(0, 4).equalsIgnoreCase("<svg") then
        root.length == 4 || root.charAt(4).isWhitespace || root.charAt(4) == '>' || root.charAt(4) == '/'
      else false

  private def stripLeadingBomAndWs(s: String): String =
    val noBom = if s.startsWith("\uFEFF") then s.substring(1) else s
    var idx   = 0
    while idx < noBom.length && noBom.charAt(idx).isWhitespace do idx += 1
    noBom.substring(idx)

  @scala.annotation.tailrec
  private def skipXmlPreamble(raw: String): String =
    val s = stripLeadingBomAndWs(raw)
    if s.startsWith("<?") then
      val end = s.indexOf("?>")
      if end >= 0 then skipXmlPreamble(s.substring(end + 2)) else ""
    else if s.startsWith("<!--") then
      val end = s.indexOf("-->")
      if end >= 0 then skipXmlPreamble(s.substring(end + 3)) else ""
    else s
