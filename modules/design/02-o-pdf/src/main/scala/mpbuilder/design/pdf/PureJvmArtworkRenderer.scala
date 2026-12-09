package mpbuilder.design.pdf

import mpbuilder.design.*
import mpbuilder.platform.pdf.PdfBoxPrimitives.*
import org.apache.pdfbox.pdmodel.{PDDocument, PDPage, PDPageContentStream}
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.{PDFont, PDType0Font, PDType1Font, Standard14Fonts}
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import org.apache.pdfbox.util.Matrix
import java.awt.Color
import java.nio.file.{Files, Path}
import java.text.Normalizer

/** Pure-JVM Stage 1 artwork PDF renderer built directly on Apache PDFBox 3.x.
  *
  * Used automatically when headless Chromium is unavailable or when `PdfEngineMode.JvmOnly` is selected.
  * Emits clean multi-page vector + embedded-image artwork (without cut lines — Stage 3 stamps all RIP-specific
  * `/Separation` spot cut contours, white underprint plates, boxes, and press marks identically regardless of Stage 1).
  */
object PureJvmArtworkRenderer:

  private val Kappa = 0.5522847498307936

  def renderArtworkPdf(
      snapshot: DesignSnapshot,
      assets: Map[AssetId, ResolvedAsset],
      fontsDir: Option[Path] = None
  ): Array[Byte] =
    val doc    = snapshot.document
    val format = doc.format
    val vb     = DesignSvg.viewBox(format, clipToTrim = false)
    val pageW  = mmToPt(vb.width)
    val pageH  = mmToPt(vb.height)

    val pdf = new PDDocument()
    try
      val unicodeFont = loadUnicodeFont(pdf, fontsDir)
      val imageCache  = scala.collection.mutable.HashMap.empty[AssetId, Option[PDImageXObject]]

      def loadImage(id: AssetId): Option[PDImageXObject] =
        imageCache.getOrElseUpdate(
          id,
          assets.get(id).flatMap { resolved =>
            scala.util.Try(PDImageXObject.createFromByteArray(pdf, resolved.bytes, id.value)).toOption
          }
        )

      doc.pages.foreach { page =>
        val pdPage = new PDPage(new PDRectangle(0f, 0f, pageW, pageH))
        pdf.addPage(pdPage)
        val cs = new PDPageContentStream(pdf, pdPage)
        try
          def px(xMm: Double): Float = mmToPt(xMm - vb.x)
          def py(yMm: Double): Float = mmToPt(vb.height - (yMm - vb.y))

          // 1. Page background fill across bleedBox
          drawFillRect(cs, format.bleedBox, page.background, px, py)

          // 2. Solid sticker border fill inside cut contour (when configured)
          format.cut match
            case Some(CutSpec(_, _, BorderFill.Solid(c), _)) =>
              CutGeometry.resolvePath(format).filter(_.nonEmpty).foreach { cutPath =>
                cs.saveGraphicsState()
                cs.setNonStrokingColor(toAwtColor(c))
                emitVectorPath(cs, cutPath, px, py)
                cs.fillEvenOdd()
                cs.restoreGraphicsState()
              }
            case _ => ()

          // 3. Elements in z-order
          page.elements.foreach { el =>
            drawElement(pdf, cs, doc, el, px, py, loadImage, unicodeFont)
          }
        finally cs.close()
      }

      toBytes(pdf)
    finally pdf.close()

  private def drawElement(
      pdf: PDDocument,
      cs: PDPageContentStream,
      doc: DesignDocument,
      el: DesignElement,
      px: Double => Float,
      py: Double => Float,
      loadImage: AssetId => Option[PDImageXObject],
      unicodeFont: Option[PDFont]
  ): Unit =
    val fr = el.frame
    cs.saveGraphicsState()

    if el.opacity < 0.999 then
      val gs = new PDExtendedGraphicsState()
      val a  = math.max(0.0, math.min(1.0, el.opacity)).toFloat
      gs.setNonStrokingAlphaConstant(a)
      gs.setStrokingAlphaConstant(a)
      cs.setGraphicsStateParameters(gs)

    if math.abs(fr.rotation) > 1e-4 then
      val cx = px(fr.centerX)
      val cy = py(fr.centerY)
      // SVG clockwise rotation in Y-down == negative angle in PDF Y-up coordinates
      val rad = -math.toRadians(fr.rotation)
      cs.transform(Matrix.getTranslateInstance(cx, cy))
      cs.transform(Matrix.getRotateInstance(rad, 0f, 0f))
      cs.transform(Matrix.getTranslateInstance(-cx, -cy))

    el.content match
      case ElementContent.Shape(kind, fill, stroke, radius) =>
        drawShape(cs, fr, kind, fill, stroke, radius, px, py)

      case img: ElementContent.Image =>
        drawImage(cs, doc, fr, img, px, py, loadImage)

      case ElementContent.Text(text, style) =>
        drawText(cs, fr, text, style, px, py, unicodeFont)

      case ElementContent.Clipart(_, color) =>
        // Minimal vector emblem fallback in pure-JVM mode (Chromium renders full SVG clipart paths).
        val r = math.min(fr.width, fr.height) * 0.42
        cs.setNonStrokingColor(toAwtColor(color))
        emitEllipse(cs, fr.centerX, fr.centerY, r, r, px, py)
        cs.fill()

      case ElementContent.Calendar(spec) =>
        drawCalendar(cs, fr, spec, px, py, unicodeFont)

    cs.restoreGraphicsState()

  private def drawFillRect(
      cs: PDPageContentStream,
      r: Rect,
      fill: Fill,
      px: Double => Float,
      py: Double => Float
  ): Unit = fill match
    case Fill.NoFill   => ()
    case Fill.Solid(c) =>
      cs.saveGraphicsState()
      cs.setNonStrokingColor(toAwtColor(c))
      cs.addRect(px(r.x), py(r.bottom), mmToPt(r.width), mmToPt(r.height))
      cs.fill()
      cs.restoreGraphicsState()
    case Fill.Gradient(from, to, _) =>
      // Smooth 24-band linear interpolation across the box.
      val steps = 24
      cs.saveGraphicsState()
      var i = 0
      while i < steps do
        val t  = i.toDouble / (steps - 1)
        val c  = lerpColor(from, to, t)
        val y0 = r.y + r.height * i / steps
        val h  = r.height / steps + 0.05
        cs.setNonStrokingColor(c)
        cs.addRect(px(r.x), py(y0 + h), mmToPt(r.width), mmToPt(h))
        cs.fill()
        i += 1
      cs.restoreGraphicsState()

  private def drawShape(
      cs: PDPageContentStream,
      fr: Placement,
      kind: ShapeKind,
      fill: Fill,
      stroke: Option[Stroke],
      cornerRadiusMm: Double,
      px: Double => Float,
      py: Double => Float
  ): Unit =
    def emitPath(): Unit = kind match
      case ShapeKind.Rectangle =>
        if cornerRadiusMm <= 1e-4 then cs.addRect(px(fr.x), py(fr.y + fr.height), mmToPt(fr.width), mmToPt(fr.height))
        else emitVectorContour(cs, CutGeometry.roundedRect(fr.rect, cornerRadiusMm), px, py)
      case ShapeKind.Ellipse =>
        emitEllipse(cs, fr.centerX, fr.centerY, fr.width / 2.0, fr.height / 2.0, px, py)
      case ShapeKind.Triangle =>
        cs.moveTo(px(fr.centerX), py(fr.y))
        cs.lineTo(px(fr.x + fr.width), py(fr.y + fr.height))
        cs.lineTo(px(fr.x), py(fr.y + fr.height))
        cs.closePath()
      case ShapeKind.Line =>
        cs.moveTo(px(fr.x), py(fr.centerY))
        cs.lineTo(px(fr.x + fr.width), py(fr.centerY))

    if kind == ShapeKind.Line then
      val s = stroke.getOrElse(Stroke(DesignColor.Ink, 0.5))
      applyStroke(cs, s)
      emitPath()
      cs.stroke()
    else
      val fillColor: Option[Color] = fill match
        case Fill.NoFill            => None
        case Fill.Solid(c)          => Some(toAwtColor(c))
        case Fill.Gradient(a, b, _) => Some(lerpColor(a, b, 0.5))

      (fillColor, stroke) match
        case (Some(fc), Some(s)) =>
          cs.setNonStrokingColor(fc)
          applyStroke(cs, s)
          emitPath()
          cs.fillAndStroke()
        case (Some(fc), None) =>
          cs.setNonStrokingColor(fc)
          emitPath()
          cs.fill()
        case (None, Some(s)) =>
          applyStroke(cs, s)
          emitPath()
          cs.stroke()
        case (None, None) => ()

  private def drawImage(
      cs: PDPageContentStream,
      doc: DesignDocument,
      fr: Placement,
      img: ElementContent.Image,
      px: Double => Float,
      py: Double => Float,
      loadImage: AssetId => Option[PDImageXObject]
  ): Unit =
    for
      id    <- img.asset
      asset <- doc.asset(id)
      xobj  <- loadImage(id)
    do
      val p = DesignGeometry.imagePlacement(fr, img.crop, asset.pixelWidth, asset.pixelHeight)
      cs.saveGraphicsState()
      if img.cornerRadiusMm <= 1e-4 then cs.addRect(px(fr.x), py(fr.y + fr.height), mmToPt(fr.width), mmToPt(fr.height))
      else emitVectorContour(cs, CutGeometry.roundedRect(fr.rect, img.cornerRadiusMm), px, py)
      cs.clip()
      cs.drawImage(xobj, px(fr.x + p.x), py(fr.y + p.y + p.height), mmToPt(p.width), mmToPt(p.height))
      cs.restoreGraphicsState()

    img.stroke.foreach { s =>
      cs.saveGraphicsState()
      applyStroke(cs, s)
      if img.cornerRadiusMm <= 1e-4 then cs.addRect(px(fr.x), py(fr.y + fr.height), mmToPt(fr.width), mmToPt(fr.height))
      else emitVectorContour(cs, CutGeometry.roundedRect(fr.rect, img.cornerRadiusMm), px, py)
      cs.stroke()
      cs.restoreGraphicsState()
    }

  private def drawText(
      cs: PDPageContentStream,
      fr: Placement,
      rawText: String,
      style: TextStyle,
      px: Double => Float,
      py: Double => Float,
      unicodeFont: Option[PDFont]
  ): Unit =
    val text = if style.uppercase then rawText.toUpperCase else rawText
    if text.trim.isEmpty then ()
    else
      val font: PDFont = unicodeFont.getOrElse(standardFontFor(style))
      val fontSizePt   = math.max(4.0, style.sizePt).toFloat
      val maxWidthPt   = math.max(10f, mmToPt(fr.width))
      val leadingPt    = (fontSizePt * math.max(0.9, style.lineHeight)).toFloat
      val lines        = wrapLines(text, font, fontSizePt, maxWidthPt, unicodeFont.isDefined)
      val totalHeight  = lines.size * leadingPt
      val boxHeightPt  = mmToPt(fr.height)
      val startTopOff  = style.verticalAlign match
        case TextVAlign.Top    => 0f
        case TextVAlign.Middle => math.max(0f, (boxHeightPt - totalHeight) / 2f)
        case TextVAlign.Bottom => math.max(0f, boxHeightPt - totalHeight)

      cs.setNonStrokingColor(toAwtColor(style.color))
      lines.zipWithIndex.foreach { case (line, idx) =>
        val safe   = sanitizeForFont(line, unicodeFont.isDefined)
        val lineW  = safeStringWidth(font, safe, fontSizePt)
        val xStart = style.align match
          case TextHAlign.Left | TextHAlign.Justify => px(fr.x)
          case TextHAlign.Center                    => px(fr.x) + (maxWidthPt - lineW) / 2f
          case TextHAlign.Right                     => px(fr.x) + maxWidthPt - lineW
        val yBaseline = py(fr.y) - startTopOff - fontSizePt * 0.85f - idx * leadingPt
        cs.beginText()
        cs.setFont(font, fontSizePt)
        cs.newLineAtOffset(xStart, yBaseline)
        cs.showText(safe)
        cs.endText()
      }

  private def drawCalendar(
      cs: PDPageContentStream,
      fr: Placement,
      spec: CalendarSpec,
      px: Double => Float,
      py: Double => Float,
      unicodeFont: Option[PDFont]
  ): Unit =
    val font     = unicodeFont.getOrElse(new PDType1Font(Standard14Fonts.FontName.HELVETICA))
    val bold     = unicodeFont.getOrElse(new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD))
    val weeks    = CalendarMath.monthGrid(spec)
    val cols     = if spec.showWeekNumbers then 8 else 7
    val rows     = weeks.size + (if spec.showHeader then 1 else 0) + (if spec.showWeekdays then 1 else 0)
    val cellW    = fr.width / cols
    val cellH    = fr.height / math.max(1, rows)
    val fontSize = math.max(5.5, math.min(10.0, cellH * 1.4)).toFloat
    var rowIdx   = 0

    if spec.showHeader then
      val title =
        sanitizeForFont(s"${CalendarMath.monthName(spec.month, spec.language)} ${spec.year}", unicodeFont.isDefined)
      cs.setNonStrokingColor(toAwtColor(spec.headerColor))
      cs.beginText()
      cs.setFont(bold, fontSize * 1.15f)
      cs.newLineAtOffset(px(fr.x + 1.0), py(fr.y + cellH * 0.72))
      cs.showText(title)
      cs.endText()
      rowIdx += 1

    if spec.showWeekdays then
      val colOff = if spec.showWeekNumbers then 1 else 0
      cs.setNonStrokingColor(toAwtColor(spec.mutedColor))
      (0 until 7).foreach { c =>
        val lbl  = CalendarMath.weekdayLabel(spec.weekStart, c, spec.language)
        val safe = sanitizeForFont(lbl, unicodeFont.isDefined)
        cs.beginText()
        cs.setFont(bold, fontSize * 0.85f)
        cs.newLineAtOffset(px(fr.x + (c + colOff) * cellW + 0.8), py(fr.y + (rowIdx + 0.7) * cellH))
        cs.showText(safe)
        cs.endText()
      }
      rowIdx += 1

    weeks.foreach { week =>
      val colOff = if spec.showWeekNumbers then 1 else 0
      week.cells.zipWithIndex.foreach { case (cell, c) =>
        cell.day.foreach { dayNum =>
          val color =
            if cell.weekend || cell.holiday then spec.weekendColor
            else spec.textColor
          cs.setNonStrokingColor(toAwtColor(color))
          cs.beginText()
          cs.setFont(font, fontSize)
          cs.newLineAtOffset(px(fr.x + (c + colOff) * cellW + 0.8), py(fr.y + (rowIdx + 0.7) * cellH))
          cs.showText(dayNum.toString)
          cs.endText()
        }
      }
      rowIdx += 1
    }

  private def applyStroke(cs: PDPageContentStream, s: Stroke): Unit =
    cs.setStrokingColor(toAwtColor(s.color))
    cs.setLineWidth(math.max(0.25f, mmToPt(s.widthMm)))
    s.dash match
      case StrokeDash.Solid  => cs.setLineDashPattern(Array.emptyFloatArray, 0f)
      case StrokeDash.Dashed =>
        val w = mmToPt(s.widthMm)
        cs.setLineDashPattern(Array(w * 4f, w * 2.5f), 0f)
      case StrokeDash.Dotted =>
        val w = mmToPt(s.widthMm)
        cs.setLineDashPattern(Array(w, w * 2f), 0f)

  private def emitEllipse(
      cs: PDPageContentStream,
      cx: Double,
      cy: Double,
      rx: Double,
      ry: Double,
      px: Double => Float,
      py: Double => Float
  ): Unit =
    val kx = rx * Kappa
    val ky = ry * Kappa
    cs.moveTo(px(cx), py(cy - ry))
    cs.curveTo(px(cx + kx), py(cy - ry), px(cx + rx), py(cy - ky), px(cx + rx), py(cy))
    cs.curveTo(px(cx + rx), py(cy + ky), px(cx + kx), py(cy + ry), px(cx), py(cy + ry))
    cs.curveTo(px(cx - kx), py(cy + ry), px(cx - rx), py(cy + ky), px(cx - rx), py(cy))
    cs.curveTo(px(cx - rx), py(cy - ky), px(cx - kx), py(cy - ry), px(cx), py(cy - ry))
    cs.closePath()

  private[pdf] def emitVectorPath(
      cs: PDPageContentStream,
      path: VectorPath,
      px: Double => Float,
      py: Double => Float
  ): Unit =
    path.contours.foreach { c =>
      if c.nonEmpty then emitVectorContour(cs, c, px, py)
    }

  private[pdf] def emitVectorContour(
      cs: PDPageContentStream,
      c: VectorContour,
      px: Double => Float,
      py: Double => Float
  ): Unit =
    cs.moveTo(px(c.start.x), py(c.start.y))
    c.segments.foreach {
      case PathSegment.LineTo(to) =>
        cs.lineTo(px(to.x), py(to.y))
      case PathSegment.CubicTo(c1, c2, to) =>
        cs.curveTo(px(c1.x), py(c1.y), px(c2.x), py(c2.y), px(to.x), py(to.y))
    }
    cs.closePath()

  private def toAwtColor(c: DesignColor): Color =
    new Color(c.red, c.green, c.blue)

  private def lerpColor(a: DesignColor, b: DesignColor, t: Double): Color =
    val r  = math.round(a.red + (b.red - a.red) * t).toInt
    val g  = math.round(a.green + (b.green - a.green) * t).toInt
    val bl = math.round(a.blue + (b.blue - a.blue) * t).toInt
    new Color(math.max(0, math.min(255, r)), math.max(0, math.min(255, g)), math.max(0, math.min(255, bl)))

  private def standardFontFor(style: TextStyle): PDFont =
    val face = FontCatalog.get(style.fontKey)
    val name = (face.category, style.bold, style.italic) match
      case (FontCategory.Serif, true, true)   => Standard14Fonts.FontName.TIMES_BOLD_ITALIC
      case (FontCategory.Serif, true, false)  => Standard14Fonts.FontName.TIMES_BOLD
      case (FontCategory.Serif, false, true)  => Standard14Fonts.FontName.TIMES_ITALIC
      case (FontCategory.Serif, false, false) => Standard14Fonts.FontName.TIMES_ROMAN
      case (FontCategory.Mono, true, true)    => Standard14Fonts.FontName.COURIER_BOLD_OBLIQUE
      case (FontCategory.Mono, true, false)   => Standard14Fonts.FontName.COURIER_BOLD
      case (FontCategory.Mono, false, true)   => Standard14Fonts.FontName.COURIER_OBLIQUE
      case (FontCategory.Mono, false, false)  => Standard14Fonts.FontName.COURIER
      case (_, true, true)                    => Standard14Fonts.FontName.HELVETICA_BOLD_OBLIQUE
      case (_, true, false)                   => Standard14Fonts.FontName.HELVETICA_BOLD
      case (_, false, true)                   => Standard14Fonts.FontName.HELVETICA_OBLIQUE
      case (_, false, false)                  => Standard14Fonts.FontName.HELVETICA
    new PDType1Font(name)

  private def loadUnicodeFont(pdf: PDDocument, fontsDir: Option[Path]): Option[PDFont] =
    val fromDir = fontsDir.filter(Files.isDirectory(_)).flatMap { dir =>
      val stream = Files.list(dir)
      try
        import scala.jdk.CollectionConverters.*
        stream.iterator().asScala.find(p => p.getFileName.toString.toLowerCase.endsWith(".ttf"))
      finally stream.close()
    }
    fromDir.flatMap(p => scala.util.Try(PDType0Font.load(pdf, p.toFile)).toOption)

  private def sanitizeForFont(s: String, unicodeCapable: Boolean): String =
    if unicodeCapable then s.replace('\r', ' ').replace('\t', ' ')
    else
      // Fold diacritics cleanly to WinAnsi ASCII when falling back to Standard14 fonts.
      val folded = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "")
      folded.map(c => if c >= 32 && c <= 126 then c else ' ')

  private def safeStringWidth(font: PDFont, s: String, fontSizePt: Float): Float =
    scala.util.Try(font.getStringWidth(s) / 1000f * fontSizePt).getOrElse(s.length * fontSizePt * 0.5f)

  private def wrapLines(
      text: String,
      font: PDFont,
      fontSizePt: Float,
      maxWidthPt: Float,
      unicodeCapable: Boolean
  ): List[String] =
    text.split("\n", -1).toList.flatMap { para =>
      val words = para.split("\\s+").toList.filter(_.nonEmpty)
      if words.isEmpty then List("")
      else
        val out = scala.collection.mutable.ListBuffer.empty[String]
        val cur = new StringBuilder
        words.foreach { w =>
          val candidate = if cur.isEmpty then w else s"${cur.toString} $w"
          val width     = safeStringWidth(font, sanitizeForFont(candidate, unicodeCapable), fontSizePt)
          if cur.nonEmpty && width > maxWidthPt then
            out += cur.toString
            cur.clear()
            val _ = cur.append(w)
          else
            if cur.nonEmpty then { val _ = cur.append(' ') }
            val _ = cur.append(w)
        }
        if cur.nonEmpty then out += cur.toString
        out.toList
    }
