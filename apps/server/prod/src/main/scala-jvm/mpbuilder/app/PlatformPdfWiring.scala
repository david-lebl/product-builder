package mpbuilder.app

import ciris.{ConfigDecoder, ConfigError}
import mpbuilder.design.PdfRenderer
import mpbuilder.design.pdf.ProductionPdfRenderer
import mpbuilder.platform.config.EnvReader
import mpbuilder.platform.pdf.{PdfEngineMode, PdfRendererConfig}
import mpbuilder.shared.BlobStorage

import java.nio.file.{Path, Paths}

/** JVM manufacturing PDF wiring: full Chromium / Ghostscript / PDFBox pipeline. */
object PlatformPdfWiring:
  type PdfConfig = PdfRendererConfig

  val defaultPdfConfig: PdfConfig = PdfRendererConfig()

  private given ConfigDecoder[String, Path] =
    ConfigDecoder[String].mapEither((_, s) =>
      scala.util.Try(Paths.get(s)).toEither.left.map(_ => ConfigError(s"invalid path '$s'"))
    )

  def pdfConfigReader: EnvReader[PdfConfig] =
    val defaults = PdfRendererConfig()
    val mode     = EnvReader.oneOf("PDF_RENDERER", "auto")(
      "auto"     -> PdfEngineMode.Auto,
      "chromium" -> PdfEngineMode.Chromium,
      "jvm"      -> PdfEngineMode.JvmOnly,
      "stub"     -> PdfEngineMode.Stub
    )
    EnvReader.product[PdfRendererConfig](
      (
        mode,
        EnvReader.optional[Path]("CHROME_BIN"),
        EnvReader.optional[Path]("GS_BIN"),
        EnvReader.optional[Path]("PDF_ICC_DIR"),
        EnvReader.optional[Path]("PDF_FONTS_DIR"),
        EnvReader.withDefault("PDF_REQUIRE_GHOSTSCRIPT", defaults.requireGhostscript),
        EnvReader.withDefault("PDF_ALLOW_REMOTE_FONTS", defaults.allowRemoteFonts),
        EnvReader
          .withDefault("PDF_TIMEOUT_SECONDS", defaults.timeoutSeconds)
          .ensure(_ > 0, n => s"Invalid PDF_TIMEOUT_SECONDS '$n' (expected positive integer)")
      )
    )

  def makeRenderer(blobs: BlobStorage, cfg: PdfConfig): PdfRenderer =
    new ProductionPdfRenderer(blobs, cfg)
