package mpbuilder.design.pdf

import mpbuilder.design.*
import mpbuilder.platform.pdf.*
import mpbuilder.shared.*
import java.nio.file.{Files, Path}
import scala.util.control.NonFatal

/** JVM manufacturing PDF renderer implementing [[mpbuilder.design.PdfRenderer]].
  *
  * Runs the 3-stage prepress pipeline:
  *   1. **Stage 1 (Artwork PDF)**: Headless Chrome/Chromium via [[HtmlToPdfRenderer]] over [[DesignHtmlComposer]]
  *      (pixel-exact `<foreignObject>` typography & full-res assets), or [[PureJvmArtworkRenderer]] when Chromium
  *      is unavailable / `PdfEngineMode.JvmOnly` is selected.
  *   2. **Stage 2 (CMYK / ICC Conversion)**: Ghostscript via [[CmykPdfConverter]] when `colorProfile != PreserveRgb`
  *      and `gs` is installed (or fails explicitly when `requireGhostscript = true`).
  *   3. **Stage 3 (Prepress Boxes, Spot Cut/White Layers, OCGs, Marks & Packaging)**: Apache PDFBox 3.x via
  *      [[VectorCutAndSpotStamper]], strictly AFTER CMYK conversion so `/Separation` spots and `OP=true` overprint
  *      flags are preserved intact.
  */
final class ProductionPdfRenderer(
    blobs: BlobStorage,
    config: PdfRendererConfig = PdfRendererConfig(),
    htmlPrinterOverride: Option[HtmlToPdfRenderer] = None,
    cmykConverterOverride: Option[CmykPdfConverter] = None
) extends PdfRenderer:

  private val htmlPrinter: HtmlToPdfRenderer =
    htmlPrinterOverride.getOrElse(new ChromiumProcessPrinter(config))

  private val cmykConverter: CmykPdfConverter =
    cmykConverterOverride.getOrElse(new GhostscriptProcessConverter(config))

  override def render(req: RenderProductionPdfRequest): Either[String, List[RenderedPdfFile]] =
    if config.mode == PdfEngineMode.Stub then StubPdfRenderer.render(req)
    else
      val iccPath  = resolveIccPath(req.profile.colorProfile)
      val iccBytes = iccPath.flatMap(p => scala.util.Try(Files.readAllBytes(p)).toOption)

      req.profile.packaging match
        case OutputPackaging.CutOnly =>
          // Cut-only outputs need zero artwork rendering or CMYK conversion.
          try Right(VectorCutAndSpotStamper.packageProductionFiles(req, artworkPdfBytes = None, iccBytes = iccBytes))
          catch case NonFatal(ex) => Left(s"Cut-only PDF generation failed: ${ex.getMessage}")

        case _ =>
          either {
            val resolvedAssets = loadReferencedAssets(req).ok
            val workDir        = Files.createTempDirectory("printcraft-pdf-job-")
            try
              val stage1Bytes = renderStage1Artwork(req, resolvedAssets, workDir).ok
              val stage2Bytes = convertStage2Cmyk(req, stage1Bytes, workDir, iccPath).ok
              try
                VectorCutAndSpotStamper.packageProductionFiles(
                  req,
                  artworkPdfBytes = Some(stage2Bytes),
                  iccBytes = iccBytes
                )
              catch case NonFatal(ex) => Effects.fail(s"PDFBox post-processing failed: ${ex.getMessage}")
            catch
              case b: scala.util.boundary.Break[?] => throw b
              case NonFatal(ex)                    => Effects.fail(s"PDF rendering panicked: ${ex.getMessage}")
            finally deleteTempDir(workDir)
          }

  private def loadReferencedAssets(
      req: RenderProductionPdfRequest
  ): Either[String, Map[AssetId, ResolvedAsset]] =
    val usedIds = req.snapshot.document.usedAssetIds
    val entries = req.assets.filter { case (id, _) => usedIds.contains(id) }.toList
    Effects
      .traverse(entries) { case (assetId, record) =>
        either[String, (AssetId, ResolvedAsset)] {
          val blob = blobs
            .open(record.storageKey)
            .mapError(e => s"Failed to read design asset ${assetId.value} (${record.storageKey.value}): $e")
            .ok
            .orFail(s"Design asset ${assetId.value} missing from blob storage (${record.storageKey.value})")
          val bytes = BlobStorage
            .collect(blob.body)
            .mapError(e => s"Failed to stream design asset ${assetId.value}: $e")
            .ok
          assetId -> ResolvedAsset(record.format.mimeType, bytes)
        }
      }
      .map(_.toMap)

  private def renderStage1Artwork(
      req: RenderProductionPdfRequest,
      assets: Map[AssetId, ResolvedAsset],
      workDir: Path
  ): Either[String, Array[Byte]] =
    def runChromium: Either[String, Array[Byte]] =
      either {
        val htmlFile = DesignHtmlComposer.composeToDirectory(
          snapshot = req.snapshot,
          assets = assets,
          workDir = workDir,
          fontsDir = config.fontsDir,
          allowRemoteFonts = config.allowRemoteFonts
        )
        val outPdf = workDir.resolve("stage1-artwork.pdf")
        htmlPrinter.renderHtml(htmlFile, outPdf).mapError(e => s"[${e.stage}] ${e.message}").ok
        Files.readAllBytes(outPdf)
      }

    def runPureJvm: Either[String, Array[Byte]] =
      try Right(PureJvmArtworkRenderer.renderArtworkPdf(req.snapshot, assets, config.fontsDir))
      catch case NonFatal(ex) => Left(s"Pure-JVM artwork rendering failed: ${ex.getMessage}")

    config.mode match
      case PdfEngineMode.Chromium => runChromium
      case PdfEngineMode.JvmOnly  => runPureJvm
      case PdfEngineMode.Auto     => if htmlPrinter.isAvailable then runChromium else runPureJvm
      case PdfEngineMode.Stub     => runPureJvm

  private def convertStage2Cmyk(
      req: RenderProductionPdfRequest,
      stage1Bytes: Array[Byte],
      workDir: Path,
      iccPath: Option[Path]
  ): Either[String, Array[Byte]] =
    if req.profile.colorProfile == ColorProfile.PreserveRgb then Right(stage1Bytes)
    else if cmykConverter.isAvailable then
      either {
        val inPdf  = workDir.resolve("stage1-input.pdf")
        val outPdf = workDir.resolve("stage2-cmyk.pdf")
        val pdfX4  = req.profile.pdfStandard == PdfStandard.PdfX4
        val _      = Files.write(inPdf, stage1Bytes)
        cmykConverter.convertToCmyk(inPdf, outPdf, iccPath, pdfX4).mapError(e => s"[${e.stage}] ${e.message}").ok
        Files.readAllBytes(outPdf)
      }
    else if config.requireGhostscript then
      Left(
        s"Ghostscript is required for ${req.profile.colorProfile} CMYK conversion (PDF_REQUIRE_GHOSTSCRIPT=true) but `gs` was not found"
      )
    else Right(stage1Bytes)

  private def resolveIccPath(colorProfile: ColorProfile): Option[Path] =
    colorProfile match
      case ColorProfile.PreserveRgb => None
      case other                    => GhostscriptProcessConverter.resolveIccProfile(config.iccDir, other.toString)

  private def deleteTempDir(root: Path): Unit =
    if Files.exists(root) then
      val stream = Files.walk(root)
      try
        stream.sorted(java.util.Comparator.reverseOrder()).forEach { p =>
          val _ = scala.util.Try(Files.deleteIfExists(p))
        }
      finally stream.close()
