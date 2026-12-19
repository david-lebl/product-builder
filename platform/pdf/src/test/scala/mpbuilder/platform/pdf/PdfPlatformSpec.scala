package mpbuilder.platform.pdf

import mpbuilder.testkit.*
import mpbuilder.platform.pdf.PdfBoxPrimitives.*
import org.apache.pdfbox.Loader
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.pdmodel.{PDDocument, PDPage, PDPageContentStream}
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.graphics.color.PDSeparation
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import scala.jdk.CollectionConverters.*

class PdfPlatformSpec extends OxSpec:

  "PdfBoxPrimitives & platform PDF helpers" - {
    "creates /Separation spot color, overprint ExtGState, OCG layer, press marks and PDF/X-4 XMP metadata" in {
      val doc   = new PDDocument()
      val bytes =
        try
          val mediaBox = new PDRectangle(0f, 0f, mmToPt(104.0), mmToPt(104.0))
          val bleedBox = new PDRectangle(mmToPt(10.0), mmToPt(10.0), mmToPt(84.0), mmToPt(84.0))
          val trimBox  = new PDRectangle(mmToPt(12.0), mmToPt(12.0), mmToPt(80.0), mmToPt(80.0))
          val page     = new PDPage(mediaBox)
          doc.addPage(page)
          setPageBoxes(page, mediaBox, bleedBox, trimBox)

          val sep   = createSeparationColorSpace("CutContour", 0.0, 1.0, 0.0, 0.0)
          val gs    = createOverprintState(strokeOverprint = true, fillOverprint = true)
          val layer = ensureOcgLayer(doc, "CutContour")
          val cs    = new PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true)
          try
            cs.beginMarkedContent(COSName.OC, layer)
            cs.setGraphicsStateParameters(gs)
            cs.setStrokingColor(fullTint(sep))
            cs.setLineWidth(0.25f)
            cs.addRect(trimBox.getLowerLeftX, trimBox.getLowerLeftY, trimBox.getWidth, trimBox.getHeight)
            cs.stroke()
            cs.endMarkedContent()
          finally cs.close()

          drawPressMarks(
            doc = doc,
            page = page,
            bleedBox = bleedBox,
            trimBox = trimBox,
            cropMarks = true,
            bleedMarks = true,
            registrationMarks = true,
            slugText = Some("ORD-1 | Page 1/1")
          )
          stampPdfXMetadata(
            doc = doc,
            pdfXVersion = Some("PDF/X-4"),
            title = "Test Sticker",
            outputConditionId = "FOGRA51",
            outputConditionInfo = "PSO Coated v3 (FOGRA51)",
            iccBytes = None
          )
          toBytes(doc)
        finally doc.close()

      val parsed = Loader.loadPDF(bytes)
      try
        val page      = parsed.getPage(0)
        val ocgNames  = parsed.getDocumentCatalog.getOCProperties.getGroupNames.toList
        val res       = page.getResources
        val spotNames = res.getColorSpaceNames.asScala.toList.flatMap { name =>
          res.getColorSpace(name) match
            case s: PDSeparation => Some(s.getColorantName)
            case _               => None
        }
        val hasOverprint = res.getExtGStateNames.asScala.exists { name =>
          val st = res.getExtGState(name)
          st.getStrokingOverprintControl && st.getNonStrokingOverprintControl && st.getOverprintMode == 1
        }
        val xmp = new String(parsed.getDocumentCatalog.getMetadata.toByteArray, StandardCharsets.UTF_8)

        assert(parsed.getVersion == 1.6f)
        assert(math.abs(page.getTrimBox.getWidth - mmToPt(80.0)) < 0.02f)
        assert(math.abs(page.getBleedBox.getWidth - mmToPt(84.0)) < 0.02f)
        assert(math.abs(page.getMediaBox.getWidth - mmToPt(104.0)) < 0.02f)
        assert(ocgNames.contains("CutContour") && ocgNames.contains("Marks"))
        assert(spotNames.contains("CutContour") && spotNames.contains("All"))
        assert(hasOverprint)
        assert(xmp.contains("PDF/X-4") && parsed.getDocumentInformation.getTrapped == "False")
      finally parsed.close()
    }

    "GhostscriptProcessConverter.resolveIccProfile matches standard FOGRA51 / FOGRA39 / SWOP filenames" in {
      val dir = Files.createTempDirectory("icc-test-")
      try
        val f51 = dir.resolve("PSOcoated_v3.icc")
        val _   = Files.write(f51, Array[Byte](1, 2, 3))
        assert(GhostscriptProcessConverter.resolveIccProfile(Some(dir), "Fogra51").contains(f51))
        assert(GhostscriptProcessConverter.resolveIccProfile(Some(dir), "Fogra39").isEmpty)
        assert(GhostscriptProcessConverter.resolveIccProfile(None, "Fogra51").isEmpty)
      finally ProcessRunner.deleteRecursively(dir)
    }

    "Chromium detection skips a snap placeholder stub and takes the next binary that really reports a version" in {
      val dir                                = Files.createTempDirectory("chrome-probe-test-")
      def script(name: String, body: String) =
        val p = dir.resolve(name)
        val _ = Files.writeString(p, s"#!/bin/sh\n$body\n")
        val _ = p.toFile.setExecutable(true)
        p
      try
        val stub = script(
          "chromium-browser",
          """echo "Command '$0' requires the chromium snap to be installed."; exit 1"""
        )
        val stubExit0 = script("chromium-lies", """echo "Please install it with: snap install chromium"""")
        val real      = script("chromium", """echo "Chromium 131.0.6778.85 built on Debian GNU/Linux 13 (trixie)"""")
        def find(candidates: List[java.nio.file.Path]) =
          ProcessRunner.findWorkingExecutable(
            configured = None,
            names = Nil,
            extraPaths = candidates,
            probeArgs = List("--version"),
            accept = out => ChromiumProcessPrinter.VersionLine.findFirstIn(out).isDefined
          )
        assert(find(List(stub, stubExit0)).isEmpty)
        assert(find(List(stub, stubExit0, real)).contains(real))
        // An explicitly configured binary is taken as is (a misconfiguration fails loudly at render time).
        assert(
          ProcessRunner
            .findWorkingExecutable(Some(stub), Nil, Nil, List("--version"), _ => false)
            .contains(stub)
        )
      finally ProcessRunner.deleteRecursively(dir)
    }
  }
