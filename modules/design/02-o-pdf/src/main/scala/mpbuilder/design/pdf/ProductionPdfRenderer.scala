package mpbuilder.design.pdf

import zio.*
import mpbuilder.design.*
import mpbuilder.platform.pdf.*
import mpbuilder.shared.BlobStorage
import java.nio.file.{Files, Path}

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

  override def render(req: RenderProductionPdfRequest): IO[String, List[RenderedPdfFile]] =
    if config.mode == PdfEngineMode.Stub then StubPdfRenderer.render(req)
    else
      val iccPath  = resolveIccPath(req.profile.colorProfile)
      val iccBytes = iccPath.flatMap(p => scala.util.Try(Files.readAllBytes(p)).toOption)

      req.profile.packaging match
        case OutputPackaging.CutOnly =>
          // Cut-only outputs need zero artwork rendering or CMYK conversion.
          ZIO
            .attemptBlocking(
              VectorCutAndSpotStamper.packageProductionFiles(req, artworkPdfBytes = None, iccBytes = iccBytes)
            )
            .mapError(ex => s"Cut-only PDF generation failed: ${ex.getMessage}")

        case _ =>
          for
            resolvedAssets <- loadReferencedAssets(req)
            files          <- ZIO.acquireReleaseWith(
              ZIO.attemptBlocking(Files.createTempDirectory("printcraft-pdf-job-")).orDie
            )(workDir => ZIO.succeedBlocking(deleteTempDir(workDir))) { workDir =>
              (for
                stage1Bytes <- renderStage1Artwork(req, resolvedAssets, workDir)
                stage2Bytes <- convertStage2Cmyk(req, stage1Bytes, workDir, iccPath)
                packaged    <- ZIO
                  .attemptBlocking(
                    VectorCutAndSpotStamper.packageProductionFiles(
                      req,
                      artworkPdfBytes = Some(stage2Bytes),
                      iccBytes = iccBytes
                    )
                  )
                  .mapError(ex => s"PDFBox post-processing failed: ${ex.getMessage}")
              yield packaged).catchAllDefect(ex => ZIO.fail(s"PDF rendering panicked: ${ex.getMessage}"))
            }
          yield files

  private def loadReferencedAssets(
      req: RenderProductionPdfRequest
  ): IO[String, Map[AssetId, ResolvedAsset]] =
    val usedIds = req.snapshot.document.usedAssetIds
    val entries = req.assets.filter { case (id, _) => usedIds.contains(id) }.toList
    ZIO
      .foreach(entries) { case (assetId, record) =>
        blobs
          .open(record.storageKey)
          .mapError(e => s"Failed to read design asset ${assetId.value} (${record.storageKey.value}): $e")
          .flatMap {
            case None =>
              ZIO.fail(s"Design asset ${assetId.value} missing from blob storage (${record.storageKey.value})")
            case Some(blob) =>
              BlobStorage
                .collect(blob.body)
                .mapError(e => s"Failed to stream design asset ${assetId.value}: $e")
                .map(bytes => assetId -> ResolvedAsset(record.format.mimeType, bytes))
          }
      }
      .map(_.toMap)

  private def renderStage1Artwork(
      req: RenderProductionPdfRequest,
      assets: Map[AssetId, ResolvedAsset],
      workDir: Path
  ): IO[String, Array[Byte]] =
    def runChromium: IO[String, Array[Byte]] =
      for
        htmlFile <- ZIO.succeedBlocking(
          DesignHtmlComposer.composeToDirectory(
            snapshot = req.snapshot,
            assets = assets,
            workDir = workDir,
            fontsDir = config.fontsDir,
            allowRemoteFonts = config.allowRemoteFonts
          )
        )
        outPdf = workDir.resolve("stage1-artwork.pdf")
        _     <- htmlPrinter.renderHtml(htmlFile, outPdf).mapError(e => s"[${e.stage}] ${e.message}")
        bytes <- ZIO.succeedBlocking(Files.readAllBytes(outPdf))
      yield bytes

    def runPureJvm: IO[String, Array[Byte]] =
      ZIO
        .attemptBlocking(PureJvmArtworkRenderer.renderArtworkPdf(req.snapshot, assets, config.fontsDir))
        .mapError(ex => s"Pure-JVM artwork rendering failed: ${ex.getMessage}")

    config.mode match
      case PdfEngineMode.Chromium => runChromium
      case PdfEngineMode.JvmOnly  => runPureJvm
      case PdfEngineMode.Auto     =>
        htmlPrinter.isAvailable.flatMap {
          case true  => runChromium
          case false => runPureJvm
        }
      case PdfEngineMode.Stub => runPureJvm

  private def convertStage2Cmyk(
      req: RenderProductionPdfRequest,
      stage1Bytes: Array[Byte],
      workDir: Path,
      iccPath: Option[Path]
  ): IO[String, Array[Byte]] =
    if req.profile.colorProfile == ColorProfile.PreserveRgb then ZIO.succeed(stage1Bytes)
    else
      cmykConverter.isAvailable.flatMap {
        case true =>
          val inPdf  = workDir.resolve("stage1-input.pdf")
          val outPdf = workDir.resolve("stage2-cmyk.pdf")
          val pdfX4  = req.profile.pdfStandard == PdfStandard.PdfX4
          for
            _ <- ZIO.succeedBlocking(Files.write(inPdf, stage1Bytes))
            _ <- cmykConverter.convertToCmyk(inPdf, outPdf, iccPath, pdfX4).mapError(e => s"[${e.stage}] ${e.message}")
            bytes <- ZIO.succeedBlocking(Files.readAllBytes(outPdf))
          yield bytes
        case false if config.requireGhostscript =>
          ZIO.fail(
            s"Ghostscript is required for ${req.profile.colorProfile} CMYK conversion (PDF_REQUIRE_GHOSTSCRIPT=true) but `gs` was not found"
          )
        case false =>
          ZIO.succeed(stage1Bytes)
      }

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
