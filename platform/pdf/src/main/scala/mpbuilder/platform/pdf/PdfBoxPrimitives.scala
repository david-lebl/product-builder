package mpbuilder.platform.pdf

import org.apache.pdfbox.cos.{COSArray, COSDictionary, COSFloat, COSInteger, COSName}
import org.apache.pdfbox.multipdf.LayerUtility
import org.apache.pdfbox.pdmodel.{PDDocument, PDDocumentInformation, PDPage, PDPageContentStream}
import org.apache.pdfbox.pdmodel.common.{PDMetadata, PDRectangle}
import org.apache.pdfbox.pdmodel.graphics.color.{PDColor, PDDeviceCMYK, PDSeparation}
import org.apache.pdfbox.pdmodel.graphics.optionalcontent.{PDOptionalContentGroup, PDOptionalContentProperties}
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import org.apache.pdfbox.pdmodel.font.{PDType1Font, Standard14Fonts}
import org.apache.pdfbox.util.Matrix
import java.io.{ByteArrayInputStream, ByteArrayOutputStream}
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Calendar

/** Reusable Apache PDFBox 3.x prepress primitives:
  *   - Exact PDF `/Separation` spot color spaces with CMYK alternate tint transforms
  *   - `/Separation /All` registration color for crop & registration marks
  *   - `PDExtendedGraphicsState` overprint (`OP=true`, `op=true`, `OPM=1`)
  *   - PDF Optional Content Groups (OCG layers) with marked content (`BMC /OC ... EMC`)
  *   - Exact `MediaBox` / `BleedBox` / `TrimBox` geometry & Form XObject page shifting for press marks
  *   - PDF/X-4 & PDF/X-1a OutputIntent + XMP metadata
  */
object PdfBoxPrimitives:

  val MmToPt: Double = 72.0 / 25.4

  def mmToPt(mm: Double): Float = (mm * MmToPt).toFloat

  /** Creates a spec-compliant PDF `/Separation` spot color space using a Type 2 exponential CMYK tint function:
    * `[/Separation /<spotName> /DeviceCMYK << /FunctionType 2 /Domain [0 1] /C0 [0 0 0 0] /C1 [c m y k] /N 1 >>]`.
    */
  def createSeparationColorSpace(
      spotName: String,
      c: Double,
      m: Double,
      y: Double,
      k: Double
  ): PDSeparation =
    val arr = new COSArray()
    arr.add(COSName.SEPARATION)
    arr.add(COSName.getPDFName(spotName))
    arr.add(COSName.DEVICECMYK)

    val fn = new COSDictionary()
    fn.setInt(COSName.FUNCTION_TYPE, 2)
    val domain = new COSArray()
    domain.add(COSInteger.ZERO)
    domain.add(COSInteger.ONE)
    fn.setItem(COSName.DOMAIN, domain)

    val c0 = new COSArray()
    c0.add(new COSFloat(0f))
    c0.add(new COSFloat(0f))
    c0.add(new COSFloat(0f))
    c0.add(new COSFloat(0f))
    fn.setItem(COSName.C0, c0)

    val c1 = new COSArray()
    c1.add(new COSFloat(clamp01(c)))
    c1.add(new COSFloat(clamp01(m)))
    c1.add(new COSFloat(clamp01(y)))
    c1.add(new COSFloat(clamp01(k)))
    fn.setItem(COSName.C1, c1)

    fn.setFloat(COSName.N, 1.0f)
    arr.add(fn)
    new PDSeparation(arr)

  /** Standard `/Separation /All` registration color (prints on every plate; used for crop & registration marks). */
  def createRegistrationColorSpace(): PDSeparation =
    createSeparationColorSpace("All", 1.0, 1.0, 1.0, 1.0)

  /** 100% solid tint `PDColor` in a `/Separation` color space. */
  def fullTint(sep: PDSeparation): PDColor =
    new PDColor(Array(1.0f), sep)

  /** Creates an Extended Graphics State enabling stroke/fill overprint and OPM=1 (nonzero overprint mode).
    * Essential so cut lines and white ink underprints never knock out underlying CMYK artwork.
    */
  def createOverprintState(strokeOverprint: Boolean, fillOverprint: Boolean): PDExtendedGraphicsState =
    val gs = new PDExtendedGraphicsState()
    gs.setStrokingOverprintControl(strokeOverprint)
    gs.setNonStrokingOverprintControl(fillOverprint)
    gs.setOverprintMode(1)
    gs

  /** Gets or creates a visible Optional Content Group (PDF layer) named `layerName` in `doc`'s catalog. */
  def ensureOcgLayer(doc: PDDocument, layerName: String): PDOptionalContentGroup =
    val catalog = doc.getDocumentCatalog
    val props   = Option(catalog.getOCProperties).getOrElse {
      val p = new PDOptionalContentProperties()
      catalog.setOCProperties(p)
      p
    }
    Option(props.getGroup(layerName)).getOrElse {
      val g = new PDOptionalContentGroup(layerName)
      props.addGroup(g)
      props.setGroupEnabled(g, true)
      g
    }

  /** Sets `MediaBox`, `CropBox`, `BleedBox`, and `TrimBox` on a page (all in PDF points, origin bottom-left). */
  def setPageBoxes(
      page: PDPage,
      mediaBox: PDRectangle,
      bleedBox: PDRectangle,
      trimBox: PDRectangle
  ): Unit =
    page.setMediaBox(mediaBox)
    page.setCropBox(mediaBox)
    page.setBleedBox(bleedBox)
    page.setTrimBox(trimBox)

  /** Copies every page from `srcDoc` into a new `PDDocument` with `MediaBox` expanded by `marginPt` on all 4 sides,
    * centering each original page's content cleanly via a Form XObject so original fonts, vectors, and CMYK images
    * stay untouched.
    */
  def expandPagesForMarks(
      srcDoc: PDDocument,
      targetMediaBox: PDRectangle,
      shiftXPt: Float,
      shiftYPt: Float
  ): PDDocument =
    val dst   = new PDDocument()
    val util  = new LayerUtility(dst)
    val count = srcDoc.getNumberOfPages
    var i     = 0
    while i < count do
      val page = new PDPage(targetMediaBox)
      dst.addPage(page)
      val form = util.importPageAsForm(srcDoc, i)
      val cs   = new PDPageContentStream(dst, page, PDPageContentStream.AppendMode.APPEND, true, true)
      try
        cs.saveGraphicsState()
        cs.transform(Matrix.getTranslateInstance(shiftXPt, shiftYPt))
        cs.drawForm(form)
        cs.restoreGraphicsState()
      finally cs.close()
      i += 1
    dst

  /** Draws industry-standard prepress marks (crop marks, bleed marks, registration targets, and optional slug text)
    * in `/Separation /All` registration color inside a dedicated `Marks` OCG layer.
    */
  def drawPressMarks(
      doc: PDDocument,
      page: PDPage,
      bleedBox: PDRectangle,
      trimBox: PDRectangle,
      cropMarks: Boolean,
      bleedMarks: Boolean,
      registrationMarks: Boolean,
      slugText: Option[String]
  ): Unit =
    if !cropMarks && !bleedMarks && !registrationMarks && slugText.isEmpty then ()
    else
      val group = ensureOcgLayer(doc, "Marks")
      val reg   = createRegistrationColorSpace()
      val cs    = new PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true)
      try
        cs.beginMarkedContent(COSName.OC, group)
        cs.saveGraphicsState()
        cs.setStrokingColor(fullTint(reg))
        cs.setNonStrokingColor(fullTint(reg))
        cs.setLineWidth(0.25f)

        val offset = mmToPt(3.0)
        val length = mmToPt(5.0)
        val tlX    = trimBox.getLowerLeftX
        val tlY    = trimBox.getUpperRightY
        val trX    = trimBox.getUpperRightX
        val trY    = trimBox.getUpperRightY
        val blX    = trimBox.getLowerLeftX
        val blY    = trimBox.getLowerLeftY
        val brX    = trimBox.getUpperRightX
        val brY    = trimBox.getLowerLeftY

        def line(x1: Float, y1: Float, x2: Float, y2: Float): Unit =
          cs.moveTo(x1, y1)
          cs.lineTo(x2, y2)
          cs.stroke()

        if cropMarks then
          // Top-left
          line(tlX - offset - length, tlY, tlX - offset, tlY)
          line(tlX, tlY + offset, tlX, tlY + offset + length)
          // Top-right
          line(trX + offset, trY, trX + offset + length, trY)
          line(trX, trY + offset, trX, trY + offset + length)
          // Bottom-left
          line(blX - offset - length, blY, blX - offset, blY)
          line(blX, blY - offset - length, blX, blY - offset)
          // Bottom-right
          line(brX + offset, brY, brX + offset + length, brY)
          line(brX, brY - offset - length, brX, brY - offset)

        if bleedMarks then
          val bOff = mmToPt(1.5)
          val bLen = mmToPt(3.5)
          val bLx  = bleedBox.getLowerLeftX
          val bRx  = bleedBox.getUpperRightX
          val bBy  = bleedBox.getLowerLeftY
          val bTy  = bleedBox.getUpperRightY
          line(bLx - bOff - bLen, bTy, bLx - bOff, bTy)
          line(bRx + bOff, bTy, bRx + bOff + bLen, bTy)
          line(bLx - bOff - bLen, bBy, bLx - bOff, bBy)
          line(bRx + bOff, bBy, bRx + bOff + bLen, bBy)

        if registrationMarks then
          val r       = mmToPt(1.8)
          val arm     = mmToPt(3.0)
          val dist    = mmToPt(5.5)
          val midX    = (blX + brX) / 2f
          val midY    = (blY + tlY) / 2f
          val targets = List(
            (midX, tlY + dist),
            (midX, blY - dist),
            (blX - dist, midY),
            (brX + dist, midY)
          )
          val k = (r * 0.55228475).toFloat
          targets.foreach { (cx, cy) =>
            // Crosshair
            line(cx - arm, cy, cx + arm, cy)
            line(cx, cy - arm, cx, cy + arm)
            // Circle via 4 cubics
            cs.moveTo(cx, cy + r)
            cs.curveTo(cx + k, cy + r, cx + r, cy + k, cx + r, cy)
            cs.curveTo(cx + r, cy - k, cx + k, cy - r, cx, cy - r)
            cs.curveTo(cx - k, cy - r, cx - r, cy - k, cx - r, cy)
            cs.curveTo(cx - r, cy + k, cx - k, cy + r, cx, cy + r)
            cs.closeAndStroke()
          }

        slugText.foreach { text =>
          val safe = text.map(c => if c >= 32 && c <= 126 then c else ' ')
          val font = new PDType1Font(Standard14Fonts.FontName.HELVETICA)
          cs.beginText()
          cs.setFont(font, 6.0f)
          cs.newLineAtOffset(blX, blY - mmToPt(6.5))
          cs.showText(safe)
          cs.endText()
        }

        cs.restoreGraphicsState()
        cs.endMarkedContent()
      finally cs.close()

  /** Stamps PDF/X version, `Trapped=/False`, XMP `GTS_PDFXVersion`, and optional ICC `PDOutputIntent`. */
  def stampPdfXMetadata(
      doc: PDDocument,
      pdfXVersion: Option[String],
      title: String,
      outputConditionId: String,
      outputConditionInfo: String,
      iccBytes: Option[Array[Byte]]
  ): Unit =
    val version = pdfXVersion match
      case Some("PDF/X-4")       => 1.6f
      case Some("PDF/X-1a:2001") => 1.4f
      case _                     => 1.7f
    doc.setVersion(version)

    val info = Option(doc.getDocumentInformation).getOrElse(new PDDocumentInformation())
    info.setTitle(title)
    info.setCreator("PrintCraft Studio")
    info.setProducer("PrintCraft Studio PDF Engine (Apache PDFBox)")
    info.setTrapped("False")
    val nowCal = Calendar.getInstance()
    if info.getCreationDate == null then info.setCreationDate(nowCal)
    info.setModificationDate(nowCal)
    pdfXVersion.foreach(v => info.setCustomMetadataValue("GTS_PDFXVersion", v))
    doc.setDocumentInformation(info)

    val isoNow  = DateTimeFormatter.ISO_INSTANT.format(Instant.now())
    val pdfxTag =
      pdfXVersion.map(v => s"<pdfxid:GTS_PDFXVersion>${escapeXml(v)}</pdfxid:GTS_PDFXVersion>").getOrElse("")
    val xmpPacket =
      s"""<?xpacket begin="\ufeff" id="W5M0MpCehiHzreSzNTczkc9d"?>
         |<x:xmpmeta xmlns:x="adobe:ns:meta/">
         |  <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
         |    <rdf:Description rdf:about=""
         |      xmlns:dc="http://purl.org/dc/elements/1.1/"
         |      xmlns:xmp="http://ns.adobe.com/xap/1.0/"
         |      xmlns:pdf="http://ns.adobe.com/pdf/1.3/"
         |      xmlns:pdfxid="http://www.npes.org/pdfx/ns/id/">
         |      <dc:title><rdf:Alt><rdf:li xml:lang="x-default">${escapeXml(title)}</rdf:li></rdf:Alt></dc:title>
         |      <xmp:CreatorTool>PrintCraft Studio</xmp:CreatorTool>
         |      <xmp:CreateDate>$isoNow</xmp:CreateDate>
         |      <xmp:ModifyDate>$isoNow</xmp:ModifyDate>
         |      <pdf:Producer>PrintCraft Studio PDF Engine</pdf:Producer>
         |      <pdf:Trapped>False</pdf:Trapped>
         |      $pdfxTag
         |    </rdf:Description>
         |  </rdf:RDF>
         |</x:xmpmeta>
         |<?xpacket end="w"?>""".stripMargin

    val meta = new PDMetadata(doc)
    meta.importXMPMetadata(xmpPacket.getBytes(StandardCharsets.UTF_8))
    doc.getDocumentCatalog.setMetadata(meta)

    // Attach OutputIntent when ICC profile bytes are provided (or write standard GTS_PDFX OutputIntent metadata).
    iccBytes.foreach { bytes =>
      val intent = new org.apache.pdfbox.pdmodel.graphics.color.PDOutputIntent(doc, new ByteArrayInputStream(bytes))
      intent.setInfo(outputConditionInfo)
      intent.setOutputCondition(outputConditionInfo)
      intent.setOutputConditionIdentifier(outputConditionId)
      intent.setRegistryName("http://www.color.org")
      doc.getDocumentCatalog.addOutputIntent(intent)
    }

  /** Serializes a `PDDocument` to an in-memory byte array. */
  def toBytes(doc: PDDocument): Array[Byte] =
    val out = new ByteArrayOutputStream(32 * 1024)
    doc.save(out)
    out.toByteArray

  private def clamp01(v: Double): Float =
    math.max(0.0, math.min(1.0, v)).toFloat

  private def escapeXml(s: String): String =
    s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
