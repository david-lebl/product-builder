package mpbuilder.design.pdf

import scala.collection.immutable.ArraySeq
import mpbuilder.design.*
import mpbuilder.platform.pdf.PdfBoxPrimitives
import mpbuilder.platform.pdf.PdfBoxPrimitives.*
import mpbuilder.shared.NonEmptyString
import org.apache.pdfbox.Loader
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.pdmodel.{PDDocument, PDPage, PDPageContentStream}
import org.apache.pdfbox.pdmodel.common.PDRectangle

/** Stage 3 prepress post-processor (Apache PDFBox 3.x): stamps exact PDF page boxes (`MediaBox`, `BleedBox`,
  * `TrimBox`), RIP-specific `/Separation` spot colors & named OCG layers (`CutContour`, `Kiss-cut`, `Thru-cut`,
  * `PerfCutContour`, `RDG_WHITE`, etc.) with overprint (`OP=true, op=true, OPM=1`), optional white-ink choke,
  * press marks (`/Separation /All`), PDF/X-4 metadata, and Combined vs. Split Print+Cut packaging.
  *
  * Runs strictly AFTER Stage 2 (Ghostscript CMYK) so spot colors and overprint flags are never flattened or
  * converted to CMYK process ink.
  */
object VectorCutAndSpotStamper:

  private val PressMarkMarginMm: Double = 10.0

  final case class PageGeometry(
      viewBox: Rect,
      markMarginMm: Double,
      mediaBox: PDRectangle,
      bleedBox: PDRectangle,
      trimBox: PDRectangle
  ):
    /** Converts design trim-relative mm `(xMm, yMm)` (origin = trim top-left, Y-down) to PDF pt (bottom-left, Y-up). */
    def pdfX(xMm: Double): Float = mmToPt(markMarginMm + (xMm - viewBox.x))
    def pdfY(yMm: Double): Float = mmToPt(markMarginMm + (viewBox.height - (yMm - viewBox.y)))

  def computePageGeometry(format: DesignFormat, marks: ProductionMarks): PageGeometry =
    val vb     = DesignSvg.viewBox(format, clipToTrim = false)
    val margin =
      if marks.cropMarks || marks.bleedMarks || marks.registrationMarks || marks.pageInfoSlug then PressMarkMarginMm
      else 0.0
    val mediaW = mmToPt(vb.width + 2.0 * margin)
    val mediaH = mmToPt(vb.height + 2.0 * margin)

    def toX(xMm: Double): Float = mmToPt(margin + (xMm - vb.x))
    def toY(yMm: Double): Float = mmToPt(margin + (vb.height - (yMm - vb.y)))

    val mediaBox = new PDRectangle(0f, 0f, mediaW, mediaH)
    val bleedBox = new PDRectangle(
      toX(format.bleedBox.x),
      toY(format.bleedBox.y + format.bleedBox.height),
      mmToPt(format.bleedBox.width),
      mmToPt(format.bleedBox.height)
    )
    val trimBox = new PDRectangle(
      toX(0.0),
      toY(format.trimHeightMm),
      mmToPt(format.trimWidthMm),
      mmToPt(format.trimHeightMm)
    )
    PageGeometry(vb, margin, mediaBox, bleedBox, trimBox)

  /** Packages the final manufacturing PDF file(s) according to `req.profile.packaging`. */
  def packageProductionFiles(
      req: RenderProductionPdfRequest,
      artworkPdfBytes: Option[Array[Byte]],
      iccBytes: Option[Array[Byte]]
  ): List[RenderedPdfFile] =
    val doc     = req.snapshot.document
    val profile = req.profile
    val geom    = computePageGeometry(doc.format, profile.marks)
    val base    = s"${req.snapshot.orderId.value}-${sanitizeSlug(req.snapshot.name)}-${profile.id.value}"

    def makeName(role: ProductionFileRole, singleFile: Boolean): NonEmptyString =
      val suffix = if singleFile then "" else s"-${role.fileSlug}"
      NonEmptyString.unsafe(s"$base$suffix.pdf")

    profile.packaging match
      case OutputPackaging.CombinedPdf =>
        val raw   = artworkPdfBytes.getOrElse(throw new IllegalStateException("CombinedPdf requires artwork bytes"))
        val bytes = stampArtworkPdf(raw, req, geom, stampCuts = profile.supportsCutPaths, iccBytes = iccBytes)
        List(
          RenderedPdfFile(
            ProductionFileRole.Combined,
            makeName(ProductionFileRole.Combined, singleFile = true),
            ArraySeq.unsafeWrapArray(bytes)
          )
        )

      case OutputPackaging.PrintOnly =>
        val raw   = artworkPdfBytes.getOrElse(throw new IllegalStateException("PrintOnly requires artwork bytes"))
        val bytes = stampArtworkPdf(raw, req, geom, stampCuts = false, iccBytes = iccBytes)
        List(
          RenderedPdfFile(
            ProductionFileRole.Print,
            makeName(ProductionFileRole.Print, singleFile = true),
            ArraySeq.unsafeWrapArray(bytes)
          )
        )

      case OutputPackaging.CutOnly =>
        val bytes = buildCutOnlyPdf(req, geom, iccBytes)
        List(
          RenderedPdfFile(
            ProductionFileRole.Cut,
            makeName(ProductionFileRole.Cut, singleFile = true),
            ArraySeq.unsafeWrapArray(bytes)
          )
        )

      case OutputPackaging.SeparatePrintAndCut =>
        val raw =
          artworkPdfBytes.getOrElse(throw new IllegalStateException("SeparatePrintAndCut requires artwork bytes"))
        val printBytes = stampArtworkPdf(raw, req, geom, stampCuts = false, iccBytes = iccBytes)
        val cutBytes   = buildCutOnlyPdf(req, geom, iccBytes)
        List(
          RenderedPdfFile(
            ProductionFileRole.Print,
            makeName(ProductionFileRole.Print, singleFile = false),
            ArraySeq.unsafeWrapArray(printBytes)
          ),
          RenderedPdfFile(
            ProductionFileRole.Cut,
            makeName(ProductionFileRole.Cut, singleFile = false),
            ArraySeq.unsafeWrapArray(cutBytes)
          )
        )

  /** Post-processes an artwork PDF in-place (or shifted for press marks), stamping boxes, optional White underprint,
    * optional RIP spot cut contours, press marks, and PDF/X metadata.
    */
  private def stampArtworkPdf(
      artworkBytes: Array[Byte],
      req: RenderProductionPdfRequest,
      geom: PageGeometry,
      stampCuts: Boolean,
      iccBytes: Option[Array[Byte]]
  ): Array[Byte] =
    val srcDoc = Loader.loadPDF(artworkBytes)
    val doc    =
      try
        if geom.markMarginMm > 0.0 then
          val shiftPt = mmToPt(geom.markMarginMm)
          PdfBoxPrimitives.expandPagesForMarks(srcDoc, geom.mediaBox, shiftPt, shiftPt)
        else srcDoc
      catch
        case t: Throwable =>
          srcDoc.close()
          throw t

    try
      if doc ne srcDoc then srcDoc.close()

      val totalPages = doc.getNumberOfPages
      val format     = req.snapshot.document.format
      val profile    = req.profile

      var pageIdx = 0
      while pageIdx < totalPages do
        val page = doc.getPage(pageIdx)
        setPageBoxes(page, geom.mediaBox, geom.bleedBox, geom.trimBox)

        if req.includeWhiteUnderprint then stampWhiteUnderprint(doc, page, format, profile, geom)

        if stampCuts then stampCutContours(doc, page, format, profile, geom)

        val slug =
          if profile.marks.pageInfoSlug then
            Some(
              f"${req.snapshot.orderId.value} | ${profile.id.value} | Page ${pageIdx + 1}/$totalPages | Trim ${format.trimWidthMm}%.1fx${format.trimHeightMm}%.1fmm"
            )
          else None

        drawPressMarks(
          doc = doc,
          page = page,
          bleedBox = geom.bleedBox,
          trimBox = geom.trimBox,
          cropMarks = profile.marks.cropMarks,
          bleedMarks = profile.marks.bleedMarks,
          registrationMarks = profile.marks.registrationMarks,
          slugText = slug
        )
        pageIdx += 1

      stampMetadata(doc, req, iccBytes)
      toBytes(doc)
    finally doc.close()

  /** Builds a standalone vector Cut PDF with the exact same page count & `MediaBox`/`BleedBox`/`TrimBox` as the
    * matching Print PDF, containing only RIP-named OCG layers and `/Separation` spot cut contours.
    */
  def buildCutOnlyPdf(
      req: RenderProductionPdfRequest,
      geom: PageGeometry,
      iccBytes: Option[Array[Byte]]
  ): Array[Byte] =
    val doc     = new PDDocument()
    val format  = req.snapshot.document.format
    val profile = req.profile
    try
      val pageCount = math.max(1, req.snapshot.document.pages.size)
      var pageIdx   = 0
      while pageIdx < pageCount do
        val page = new PDPage(geom.mediaBox)
        doc.addPage(page)
        setPageBoxes(page, geom.mediaBox, geom.bleedBox, geom.trimBox)
        stampCutContours(doc, page, format, profile, geom)
        pageIdx += 1
      stampMetadata(doc, req, iccBytes)
      toBytes(doc)
    finally doc.close()

  /** Resolves all semantic cut contours present on `format` (primary cut contour + KissCut backing liner). */
  private def activeCutPaths(format: DesignFormat): List[(CutRole, VectorPath)] =
    format.cut match
      case None       => Nil
      case Some(spec) =>
        val primaryRole = spec.kind match
          case CutKind.ThruCut => CutRole.ThruCut
          case CutKind.KissCut => CutRole.KissCut
        val primary = CutGeometry.resolvePath(format).filter(_.nonEmpty).map(p => primaryRole -> p).toList
        val backing = CutGeometry
          .backingRect(format)
          .map(r => CutRole.BackingCut -> VectorPath(Vector(CutGeometry.roundedRect(r, 0.0))))
          .toList
        primary ++ backing

  private def stampCutContours(
      doc: PDDocument,
      page: PDPage,
      format: DesignFormat,
      profile: ProductionProfile,
      geom: PageGeometry
  ): Unit =
    val paths = activeCutPaths(format)
    paths.foreach { case (role, path) =>
      profile.cutMappings.get(role).foreach { spec =>
        val group = ensureOcgLayer(doc, spec.layerName)
        val sep   = createSeparationColorSpace(
          spec.spotColorName,
          spec.previewCmyk.c,
          spec.previewCmyk.m,
          spec.previewCmyk.y,
          spec.previewCmyk.k
        )
        val gs = createOverprintState(strokeOverprint = spec.overprint, fillOverprint = spec.overprint)
        val cs = new PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true)
        try
          cs.beginMarkedContent(COSName.OC, group)
          cs.saveGraphicsState()
          cs.setGraphicsStateParameters(gs)
          cs.setStrokingColor(fullTint(sep))
          cs.setLineWidth(math.max(0.1f, spec.strokeWidthPt.toFloat))
          cs.setLineJoinStyle(1) // round join for smooth cutter motion
          cs.setLineCapStyle(1)
          PureJvmArtworkRenderer.emitVectorPath(cs, path, geom.pdfX, geom.pdfY)
          cs.stroke()
          cs.restoreGraphicsState()
          cs.endMarkedContent()
        finally cs.close()
      }
    }

  private def stampWhiteUnderprint(
      doc: PDDocument,
      page: PDPage,
      format: DesignFormat,
      profile: ProductionProfile,
      geom: PageGeometry
  ): Unit =
    profile.specialInkMappings.get(SpecialInkRole.White).foreach { spec =>
      val basePath = CutGeometry
        .resolvePath(format)
        .filter(_.nonEmpty)
        .getOrElse(VectorPath(Vector(CutGeometry.roundedRect(format.bleedBox, 0.0))))
      val chokedPath =
        if spec.chokeMm > 1e-4 then CutGeometry.insetPath(basePath, spec.chokeMm)
        else basePath
      if chokedPath.nonEmpty then
        val group = ensureOcgLayer(doc, spec.layerName)
        val sep   = createSeparationColorSpace(
          spec.spotColorName,
          spec.previewCmyk.c,
          spec.previewCmyk.m,
          spec.previewCmyk.y,
          spec.previewCmyk.k
        )
        val gs = createOverprintState(strokeOverprint = spec.overprint, fillOverprint = spec.overprint)
        val cs = new PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true)
        try
          cs.beginMarkedContent(COSName.OC, group)
          cs.saveGraphicsState()
          cs.setGraphicsStateParameters(gs)
          cs.setNonStrokingColor(fullTint(sep))
          PureJvmArtworkRenderer.emitVectorPath(cs, chokedPath, geom.pdfX, geom.pdfY)
          cs.fillEvenOdd()
          cs.restoreGraphicsState()
          cs.endMarkedContent()
        finally cs.close()
    }

  private def stampMetadata(
      doc: PDDocument,
      req: RenderProductionPdfRequest,
      iccBytes: Option[Array[Byte]]
  ): Unit =
    val pdfX = req.profile.pdfStandard match
      case PdfStandard.PdfX4  => Some("PDF/X-4")
      case PdfStandard.PdfX1a => Some("PDF/X-1a:2001")
      case PdfStandard.Pdf17  => None
    val (condId, condInfo) = req.profile.colorProfile match
      case ColorProfile.Fogra51     => ("FOGRA51", "PSO Coated v3 (FOGRA51)")
      case ColorProfile.Fogra39     => ("FOGRA39", "ISO Coated v2 (FOGRA39)")
      case ColorProfile.SwopV2      => ("CGATS TR 001", "U.S. Web Coated (SWOP) v2")
      case ColorProfile.PreserveRgb => ("sRGB", "sRGB IEC61966-2.1")
    stampPdfXMetadata(
      doc = doc,
      pdfXVersion = pdfX,
      title = s"${req.snapshot.name} (${req.profile.name})",
      outputConditionId = condId,
      outputConditionInfo = condInfo,
      iccBytes = iccBytes
    )

  private def sanitizeSlug(raw: String): String =
    val s = raw.trim.toLowerCase.replaceAll("[^a-z0-9._-]+", "-").stripPrefix("-").stripSuffix("-")
    if s.isEmpty then "design" else s.take(48)
