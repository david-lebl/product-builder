package mpbuilder.design.pdf

import kyo.*
import kyo.test.*
import mpbuilder.design.*
import mpbuilder.platform.pdf.*
import mpbuilder.shared.*
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.graphics.color.PDSeparation
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import java.time.Instant
import scala.jdk.CollectionConverters.*

class ProductionPdfRendererSpec extends Test[Any]:

  private val ctxEn = TemplateContext(Language.En, 2027)

  /** Minimal valid 1x1 RGB PNG for testing embedded image rendering. */
  private val samplePng: Array[Byte] = Array[Byte](
    0x89.toByte,
    0x50,
    0x4e,
    0x47,
    0x0d,
    0x0a,
    0x1a,
    0x0a,
    0x00,
    0x00,
    0x00,
    0x0d,
    0x49,
    0x48,
    0x44,
    0x52,
    0x00,
    0x00,
    0x00,
    0x01,
    0x00,
    0x00,
    0x00,
    0x01,
    0x08,
    0x02,
    0x00,
    0x00,
    0x00,
    0x90.toByte,
    0x77,
    0x53,
    0xde.toByte,
    0x00,
    0x00,
    0x00,
    0x0c,
    0x49,
    0x44,
    0x41,
    0x54,
    0x08,
    0xd7.toByte,
    0x63,
    0xf8.toByte,
    0xcf.toByte,
    0xc0.toByte,
    0x00,
    0x00,
    0x03,
    0x01,
    0x01,
    0x00,
    0x18,
    0xdd.toByte,
    0x8d.toByte,
    0xb0.toByte,
    0x00,
    0x00,
    0x00,
    0x00,
    0x49,
    0x45,
    0x4e,
    0x44,
    0xae.toByte,
    0x42,
    0x60,
    0x82.toByte
  )

  private def makeSnapshot(
      doc: DesignDocument,
      name: String = "Test Design",
      orderId: String = "ord-pdf-1"
  ): DesignSnapshot =
    DesignSnapshot(
      id = DesignSnapshotId.unsafe("snap-1"),
      designId = DesignId.unsafe("des-1"),
      sourceRevision = 3L,
      name = name,
      document = doc,
      orderId = OrderId.unsafe(orderId),
      lineIndex = 0,
      componentKey = ComponentKey.Main,
      artworkId = ArtworkId.unsafe("art-1"),
      createdAt = Instant.parse("2026-12-08T12:00:00Z")
    )

  private final case class PdfInspection(
      pageCount: Int,
      version: Float,
      mediaBoxMm: (Double, Double),
      bleedBoxMm: (Double, Double),
      trimBoxMm: (Double, Double),
      ocgLayers: Set[String],
      spotColors: Set[String],
      hasOverprint: Boolean,
      imageCount: Int,
      xmp: String,
      trapped: String
  )

  private def inspectPdf(bytes: Array[Byte]): PdfInspection =
    val doc = Loader.loadPDF(bytes)
    try
      val page   = doc.getPage(0)
      val ptToMm = 25.4 / 72.0
      val ocgs   = Option(doc.getDocumentCatalog.getOCProperties)
        .map(_.getGroupNames.toSet)
        .getOrElse(Set.empty)
      val spots     = scala.collection.mutable.Set.empty[String]
      var overprint = false
      var imgCount  = 0
      var i         = 0
      while i < doc.getNumberOfPages do
        val res = doc.getPage(i).getResources
        res.getColorSpaceNames.asScala.foreach { n =>
          res.getColorSpace(n) match
            case s: PDSeparation => spots += s.getColorantName
            case _               => ()
        }
        res.getExtGStateNames.asScala.foreach { n =>
          val st = res.getExtGState(n)
          if st.getStrokingOverprintControl && st.getNonStrokingOverprintControl && st.getOverprintMode == 1 then
            overprint = true
        }
        res.getXObjectNames.asScala.foreach { n =>
          res.getXObject(n) match
            case _: PDImageXObject => imgCount += 1
            case _                 => ()
        }
        i += 1
      val xmp = Option(doc.getDocumentCatalog.getMetadata)
        .map(m => new String(m.toByteArray, StandardCharsets.UTF_8))
        .getOrElse("")
      PdfInspection(
        pageCount = doc.getNumberOfPages,
        version = doc.getVersion,
        mediaBoxMm = (page.getMediaBox.getWidth * ptToMm, page.getMediaBox.getHeight * ptToMm),
        bleedBoxMm = (page.getBleedBox.getWidth * ptToMm, page.getBleedBox.getHeight * ptToMm),
        trimBoxMm = (page.getTrimBox.getWidth * ptToMm, page.getTrimBox.getHeight * ptToMm),
        ocgLayers = ocgs,
        spotColors = spots.toSet,
        hasOverprint = overprint,
        imageCount = imgCount,
        xmp = xmp,
        trapped = Option(doc.getDocumentInformation.getTrapped).getOrElse("")
      )
    finally doc.close()

  "ProductionPdfRenderer (Phase 2)" - {
    "Mimaki RasterLink CombinedPdf stamps exact TrimBox/BleedBox, CutContourThru /Separation spot, OCG & overprint" in {
      val sticker = DesignTemplates.blank(ctxEn, DesignProductKind.Sticker)
      CallContext.asSystem("test") {
        for
          blobs <- BlobStorage.inMemory
          renderer = new ProductionPdfRenderer(blobs, PdfRendererConfig(mode = PdfEngineMode.JvmOnly))
          files <- renderer.render(
            RenderProductionPdfRequest(
              snapshot = makeSnapshot(sticker, "Round Die-Cut Sticker"),
              profile = ProductionProfiles.MimakiRasterLink,
              assets = Map.empty
            )
          )
        yield
          assert(files.size == 1 && files.head.role == ProductionFileRole.Combined)
          val info = inspectPdf(files.head.bytes.toArray)
          assert(info.pageCount == 1 && info.version == 1.6f)
          assert(math.abs(info.trimBoxMm._1 - 80.0) < 0.05 && math.abs(info.trimBoxMm._2 - 80.0) < 0.05)
          assert(math.abs(info.bleedBoxMm._1 - 84.0) < 0.05 && math.abs(info.bleedBoxMm._2 - 84.0) < 0.05)
          assert(math.abs(info.mediaBoxMm._1 - 84.0) < 0.05 && math.abs(info.mediaBoxMm._2 - 84.0) < 0.05)
          assert(info.spotColors.contains("CutContourThru"))
          assert(info.ocgLayers.contains("CutContourThru"))
          assert(info.hasOverprint)
          assert(info.xmp.contains("PDF/X-4") && info.trapped == "False")
      }
    }

    "Summa GoSign Split produces box-matched Print PDF (zero cut spots) and Cut PDF (Kiss-cut + Thru-cut backing OCGs)" in {
      val baseSticker = DesignTemplates.blank(ctxEn, DesignProductKind.Sticker)
      val kissCut     = baseSticker.copy(
        format = baseSticker.format.copy(
          cut = Some(CutSpec(CutKind.KissCut, CutShape.Star(5, 0.45), BorderFill.Material, backingPaddingMm = 6.0))
        )
      )
      CallContext.asSystem("test") {
        for
          blobs <- BlobStorage.inMemory
          renderer = new ProductionPdfRenderer(blobs, PdfRendererConfig(mode = PdfEngineMode.JvmOnly))
          files <- renderer.render(
            RenderProductionPdfRequest(
              snapshot = makeSnapshot(kissCut, "Kiss-Cut Star"),
              profile = ProductionProfiles.SummaGoSignSplit,
              assets = Map.empty
            )
          )
        yield
          assert(files.map(_.role) == List(ProductionFileRole.Print, ProductionFileRole.Cut))
          val printInfo = inspectPdf(files(0).bytes.toArray)
          val cutInfo   = inspectPdf(files(1).bytes.toArray)
          // Exact 1:1 box match between Print and Cut PDFs (80 + 2*6 = 92 mm backing liner!)
          assert(math.abs(printInfo.mediaBoxMm._1 - 92.0) < 0.05)
          assert(math.abs(printInfo.mediaBoxMm._1 - cutInfo.mediaBoxMm._1) < 0.01)
          assert(math.abs(printInfo.mediaBoxMm._2 - cutInfo.mediaBoxMm._2) < 0.01)
          assert(math.abs(printInfo.trimBoxMm._1 - cutInfo.trimBoxMm._1) < 0.01)
          assert(math.abs(printInfo.bleedBoxMm._1 - cutInfo.bleedBoxMm._1) < 0.01)
          // Print PDF must have ZERO cut spot colors or cut OCGs
          assert(printInfo.spotColors.isEmpty && printInfo.ocgLayers.isEmpty)
          // Cut PDF has both Kiss-cut and Thru-cut (backing liner) spots & OCGs with overprint
          assert(cutInfo.spotColors == Set("Kiss-cut", "Thru-cut"))
          assert(cutInfo.ocgLayers == Set("Kiss-cut", "Thru-cut"))
          assert(cutInfo.hasOverprint)
      }
    }

    "Roland VersaWorks stamps PerfCutContour and choked RDG_WHITE overprint layer when includeWhiteUnderprint = true" in {
      val sticker = DesignTemplates.blank(ctxEn, DesignProductKind.Sticker)
      CallContext.asSystem("test") {
        for
          blobs <- BlobStorage.inMemory
          renderer = new ProductionPdfRenderer(blobs, PdfRendererConfig(mode = PdfEngineMode.JvmOnly))
          files <- renderer.render(
            RenderProductionPdfRequest(
              snapshot = makeSnapshot(sticker, "Clear Vinyl Sticker"),
              profile = ProductionProfiles.RolandVersaWorks,
              assets = Map.empty,
              includeWhiteUnderprint = true
            )
          )
        yield
          val info = inspectPdf(files.head.bytes.toArray)
          assert(info.spotColors == Set("PerfCutContour", "RDG_WHITE"))
          assert(info.ocgLayers == Set("PerfCutContour", "RDG_WHITE"))
          assert(info.hasOverprint)
      }
    }

    "GenericPressPdfX4 renders multi-page Business Card with expanded MediaBox, centered Trim/Bleed & /Separation /All crop marks" in {
      val card = DesignTemplates.instantiate(DesignTemplates.find("bc-classic").get, ctxEn)
      CallContext.asSystem("test") {
        for
          blobs <- BlobStorage.inMemory
          renderer = new ProductionPdfRenderer(blobs, PdfRendererConfig(mode = PdfEngineMode.JvmOnly))
          files <- renderer.render(
            RenderProductionPdfRequest(
              snapshot = makeSnapshot(card, "Business Card"),
              profile = ProductionProfiles.GenericPressPdfX4,
              assets = Map.empty
            )
          )
        yield
          assert(files.size == 1 && files.head.role == ProductionFileRole.Print)
          val info = inspectPdf(files.head.bytes.toArray)
          assert(info.pageCount == card.pages.size)
          // 85 + 2*3 bleed = 91 mm; + 2*10 mm mark margin = 111 mm
          assert(math.abs(info.trimBoxMm._1 - 85.0) < 0.05 && math.abs(info.trimBoxMm._2 - 55.0) < 0.05)
          assert(math.abs(info.bleedBoxMm._1 - 91.0) < 0.05 && math.abs(info.bleedBoxMm._2 - 61.0) < 0.05)
          assert(math.abs(info.mediaBoxMm._1 - 111.0) < 0.05 && math.abs(info.mediaBoxMm._2 - 81.0) < 0.05)
          assert(info.ocgLayers.contains("Marks") && info.spotColors.contains("All"))
          // PrintOnly press profile must never emit cut spots
          assert(!info.spotColors.contains("CutContour"))
      }
    }

    "embeds uploaded BlobStorage photo originals into the rendered PDF" in {
      val digest   = Sha256.digest(samplePng)
      val key      = DesignAssetArea.assetKey(digest).toOption.get
      val aid      = AssetId.unsafe("img-photo-1")
      val imgAsset = ImageAsset(
        id = aid,
        fileName = "logo.png",
        mimeType = "image/png",
        pixelWidth = 1,
        pixelHeight = 1,
        sizeBytes = samplePng.length.toLong,
        sha256 = Some(digest.value),
        storage = AssetStorage.Uploaded(key.value)
      )
      val baseDoc = DesignTemplates.blank(ctxEn, DesignProductKind.Flyer)
      val el      = DesignElement(
        id = ElementId.unsafe("el-img"),
        frame = Placement(10, 10, 60, 60),
        content = ElementContent.Image(Some(aid))
      )
      val doc = baseDoc.copy(
        assets = Vector(imgAsset),
        pages = Vector(baseDoc.pages.head.copy(elements = Vector(el)))
      )
      val record = DesignAssetRecord(
        id = aid,
        sha256 = digest,
        storageKey = key,
        fileName = NonEmptyString.unsafe("logo.png"),
        format = FileFormat.Png,
        pixelWidth = 1,
        pixelHeight = 1,
        size = ByteSize.fromBytes(samplePng.length.toLong),
        createdAt = Instant.EPOCH
      )
      // Use a zero-marks PrintOnly profile so the embedded PDImageXObject sits directly on page 0 resources.
      val noMarksPrint = ProductionProfiles.GenericPressPdfX4.copy(marks = ProductionMarks())
      CallContext.asSystem("test") {
        for
          blobs <- BlobStorage.inMemory
          _     <- blobs.put(key, MediaType.Png, BlobStorage.streamOf(samplePng)).orPanic
          renderer = new ProductionPdfRenderer(blobs, PdfRendererConfig(mode = PdfEngineMode.JvmOnly))
          files <- renderer.render(
            RenderProductionPdfRequest(
              snapshot = makeSnapshot(doc, "Photo Flyer"),
              profile = noMarksPrint,
              assets = Map(aid -> record)
            )
          )
        yield
          val info = inspectPdf(files.head.bytes.toArray)
          assert(info.imageCount == 1)
      }
    }

    "invokes Stage 2 CMYK converter strictly BEFORE Stage 3 spot stamping and skips it for PreserveRgb & CutOnly" in {
      val sticker = DesignTemplates.blank(ctxEn, DesignProductKind.Sticker)
      CallContext.asSystem("test") {
        for
          blobs              <- BlobStorage.inMemory
          callsRef           <- AtomicRef.init(0)
          sawSpotInStage2Ref <- AtomicRef.init(false)
          fakeGs = new CmykPdfConverter:
            override def isAvailable: Boolean < Sync = true
            override def convertToCmyk(
                inputPdf: Path,
                outputPdf: Path,
                iccProfilePath: Option[Path],
                pdfX4: Boolean
            ): Unit < (Async & Abort[PdfError]) =
              for
                _       <- callsRef.update(_ + 1)
                hasSpot <- Sync.defer {
                  val bytes = Files.readAllBytes(inputPdf)
                  val _     = Files.write(outputPdf, bytes)
                  inspectPdf(bytes).spotColors.nonEmpty
                }
                _ <- sawSpotInStage2Ref.set(hasSpot)
              yield ()

          renderer = new ProductionPdfRenderer(
            blobs,
            PdfRendererConfig(mode = PdfEngineMode.JvmOnly),
            cmykConverterOverride = Some(fakeGs)
          )
          // 1) RasterLink (Fogra51) -> invokes Stage 2 BEFORE Stage 3 stamps CutContourThru
          rlFiles <- renderer.render(
            RenderProductionPdfRequest(makeSnapshot(sticker), ProductionProfiles.MimakiRasterLink, Map.empty)
          )
          calls1  <- callsRef.get
          sawSpot <- sawSpotInStage2Ref.get
          // 2) CutOnly profile -> skips Stage 2 completely
          cutOnlyProfile = ProductionProfiles.SummaGoSignSplit.copy(packaging = OutputPackaging.CutOnly)
          cutFiles <- renderer.render(RenderProductionPdfRequest(makeSnapshot(sticker), cutOnlyProfile, Map.empty))
          calls2   <- callsRef.get
          // 3) PreserveRgb -> skips Stage 2 completely
          rgbProfile = ProductionProfiles.GenericPressPdfX4.copy(colorProfile = ColorProfile.PreserveRgb)
          _      <- renderer.render(RenderProductionPdfRequest(makeSnapshot(sticker), rgbProfile, Map.empty))
          calls3 <- callsRef.get
        yield
          assert(calls1 == 1 && !sawSpot)
          assert(inspectPdf(rlFiles.head.bytes.toArray).spotColors.contains("CutContourThru"))
          assert(cutFiles.map(_.role) == List(ProductionFileRole.Cut) && calls2 == 1)
          assert(calls3 == 1)
      }
    }

    "fails cleanly when requireGhostscript = true and Ghostscript is unavailable" in {
      val unavailableGs = new CmykPdfConverter:
        override def isAvailable: Boolean < Sync = false
        override def convertToCmyk(i: Path, o: Path, icc: Option[Path], x4: Boolean): Unit < (Async & Abort[PdfError]) =
          Abort.fail(PdfError("missing", PdfStage.ColorConversion))

      val sticker = DesignTemplates.blank(ctxEn, DesignProductKind.Sticker)
      CallContext.asSystem("test") {
        for
          blobs <- BlobStorage.inMemory
          renderer = new ProductionPdfRenderer(
            blobs,
            PdfRendererConfig(mode = PdfEngineMode.JvmOnly, requireGhostscript = true),
            cmykConverterOverride = Some(unavailableGs)
          )
          res <- Abort.run[String](
            renderer.render(
              RenderProductionPdfRequest(makeSnapshot(sticker), ProductionProfiles.MimakiRasterLink, Map.empty)
            )
          )
        yield res match
          case Result.Failure(msg) => assert(msg.contains("Ghostscript"))
          case other               => fail(s"Expected failure when Ghostscript is required, got: $other")
      }
    }

    "renders through real headless Chrome + PDFBox Stage 3 when Chrome/Chromium is available on the host" in {
      val cfg     = PdfRendererConfig(mode = PdfEngineMode.Chromium)
      val printer = new ChromiumProcessPrinter(cfg)
      CallContext.asSystem("test") {
        for
          blobs     <- BlobStorage.inMemory
          available <- printer.isAvailable
          assertion <-
            if !available then Kyo.lift(succeed)
            else
              val card     = DesignTemplates.instantiate(DesignTemplates.find("bc-classic").get, ctxEn)
              val sticker  = DesignTemplates.blank(ctxEn, DesignProductKind.Sticker)
              val renderer = new ProductionPdfRenderer(blobs, cfg)
              for
                cardFiles <- renderer.render(
                  RenderProductionPdfRequest(
                    snapshot = makeSnapshot(card, "Chrome Card"),
                    profile = ProductionProfiles.GenericPressPdfX4,
                    assets = Map.empty
                  )
                )
                stickerFiles <- renderer.render(
                  RenderProductionPdfRequest(
                    snapshot = makeSnapshot(sticker, "Chrome Sticker"),
                    profile = ProductionProfiles.MimakiRasterLink,
                    assets = Map.empty,
                    includeWhiteUnderprint = true
                  )
                )
              yield
                val cardInfo    = inspectPdf(cardFiles.head.bytes.toArray)
                val stickerInfo = inspectPdf(stickerFiles.head.bytes.toArray)
                assert(cardFiles.size == 1 && cardInfo.pageCount == card.pages.size)
                assert(math.abs(cardInfo.trimBoxMm._1 - 85.0) < 0.05 && math.abs(cardInfo.trimBoxMm._2 - 55.0) < 0.05)
                assert(
                  math.abs(cardInfo.mediaBoxMm._1 - 111.0) < 0.05 && math.abs(cardInfo.mediaBoxMm._2 - 81.0) < 0.05
                )
                assert(cardInfo.ocgLayers.contains("Marks") && cardInfo.spotColors.contains("All"))
                assert(cardInfo.xmp.contains("PDF/X-4"))
                assert(stickerFiles.size == 1 && stickerInfo.spotColors == Set("CutContourThru", "White"))
                assert(stickerInfo.ocgLayers == Set("CutContourThru", "White") && stickerInfo.hasOverprint)
        yield assertion
      }
    }
  }
