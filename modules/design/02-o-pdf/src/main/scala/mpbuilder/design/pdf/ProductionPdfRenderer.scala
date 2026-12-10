package mpbuilder.design.pdf

import kyo.*
import mpbuilder.design.*
import mpbuilder.platform.pdf.*
import mpbuilder.shared.{App, BlobStorage}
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

  override def render(req: RenderProductionPdfRequest): List[RenderedPdfFile] < (App & Abort[String]) =
    if config.mode == PdfEngineMode.Stub then StubPdfRenderer.render(req)
    else
      val iccPath  = resolveIccPath(req.profile.colorProfile)
      val iccBytes = iccPath.flatMap(p => scala.util.Try(Files.readAllBytes(p)).toOption)

      req.profile.packaging match
        case OutputPackaging.CutOnly =>
          // Cut-only outputs need zero artwork rendering or CMYK conversion.
          Abort
            .run[Throwable](
              Sync.defer(
                VectorCutAndSpotStamper.packageProductionFiles(req, artworkPdfBytes = None, iccBytes = iccBytes)
              )
            )
            .flatMap {
              case Result.Success(files) => Kyo.lift(files)
              case Result.Failure(ex)    => Abort.fail(s"Cut-only PDF generation failed: ${ex.getMessage}")
              case Result.Panic(ex)      => Abort.fail(s"Cut-only PDF generation failed: ${ex.getMessage}")
            }

        case _ =>
          for
            resolvedAssets <- loadReferencedAssets(req)
            workDir        <- Sync.defer(Files.createTempDirectory("printcraft-pdf-job-"))
            outcome        <- Abort.run[String] {
              for
                stage1Bytes <- renderStage1Artwork(req, resolvedAssets, workDir)
                stage2Bytes <- convertStage2Cmyk(req, stage1Bytes, workDir, iccPath)
                packaged    <- Abort
                  .run[Throwable](
                    Sync.defer(
                      VectorCutAndSpotStamper.packageProductionFiles(
                        req,
                        artworkPdfBytes = Some(stage2Bytes),
                        iccBytes = iccBytes
                      )
                    )
                  )
                  .flatMap {
                    case Result.Success(files) => Kyo.lift(files)
                    case Result.Failure(ex)    => Abort.fail(s"PDFBox post-processing failed: ${ex.getMessage}")
                    case Result.Panic(ex)      => Abort.fail(s"PDFBox post-processing failed: ${ex.getMessage}")
                  }
              yield packaged
            }
            _     <- Sync.defer(deleteTempDir(workDir))
            files <- outcome match
              case Result.Success(f)   => Kyo.lift(f)
              case Result.Failure(err) => Abort.fail(err)
              case Result.Panic(ex)    => Abort.fail(s"PDF rendering panicked: ${ex.getMessage}")
          yield files

  private def loadReferencedAssets(
      req: RenderProductionPdfRequest
  ): Map[AssetId, ResolvedAsset] < (Async & Abort[String]) =
    val usedIds = req.snapshot.document.usedAssetIds
    val entries = req.assets.filter { case (id, _) => usedIds.contains(id) }.toList
    Kyo
      .foreach(entries) { case (assetId, record) =>
        blobs
          .open(record.storageKey)
          .mapAbort(e => s"Failed to read design asset ${assetId.value} (${record.storageKey.value}): $e")
          .flatMap {
            case None =>
              Abort.fail(s"Design asset ${assetId.value} missing from blob storage (${record.storageKey.value})")
            case Some(blob) =>
              BlobStorage
                .collect(blob.body)
                .mapAbort(e => s"Failed to stream design asset ${assetId.value}: $e")
                .map(bytes => assetId -> ResolvedAsset(record.format.mimeType, bytes))
          }
      }
      .map(_.toMap)

  private def renderStage1Artwork(
      req: RenderProductionPdfRequest,
      assets: Map[AssetId, ResolvedAsset],
      workDir: Path
  ): Array[Byte] < (Async & Abort[String]) =
    def runChromium: Array[Byte] < (Async & Abort[String]) =
      for
        htmlFile <- Sync.defer(
          DesignHtmlComposer.composeToDirectory(
            snapshot = req.snapshot,
            assets = assets,
            workDir = workDir,
            fontsDir = config.fontsDir,
            allowRemoteFonts = config.allowRemoteFonts
          )
        )
        outPdf = workDir.resolve("stage1-artwork.pdf")
        _     <- htmlPrinter.renderHtml(htmlFile, outPdf).mapAbort(e => s"[${e.stage}] ${e.message}")
        bytes <- Sync.defer(Files.readAllBytes(outPdf))
      yield bytes

    def runPureJvm: Array[Byte] < (Async & Abort[String]) =
      Abort
        .run[Throwable](Sync.defer(PureJvmArtworkRenderer.renderArtworkPdf(req.snapshot, assets, config.fontsDir)))
        .flatMap {
          case Result.Success(bytes) => Kyo.lift(bytes)
          case Result.Failure(ex)    => Abort.fail(s"Pure-JVM artwork rendering failed: ${ex.getMessage}")
          case Result.Panic(ex)      => Abort.fail(s"Pure-JVM artwork rendering failed: ${ex.getMessage}")
        }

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
  ): Array[Byte] < (Async & Abort[String]) =
    if req.profile.colorProfile == ColorProfile.PreserveRgb then Kyo.lift(stage1Bytes)
    else
      cmykConverter.isAvailable.flatMap {
        case true =>
          val inPdf  = workDir.resolve("stage1-input.pdf")
          val outPdf = workDir.resolve("stage2-cmyk.pdf")
          val pdfX4  = req.profile.pdfStandard == PdfStandard.PdfX4
          for
            _ <- Sync.defer(Files.write(inPdf, stage1Bytes))
            _ <- cmykConverter.convertToCmyk(inPdf, outPdf, iccPath, pdfX4).mapAbort(e => s"[${e.stage}] ${e.message}")
            bytes <- Sync.defer(Files.readAllBytes(outPdf))
          yield bytes
        case false if config.requireGhostscript =>
          Abort.fail(
            s"Ghostscript is required for ${req.profile.colorProfile} CMYK conversion (PDF_REQUIRE_GHOSTSCRIPT=true) but `gs` was not found"
          )
        case false =>
          Kyo.lift(stage1Bytes)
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
