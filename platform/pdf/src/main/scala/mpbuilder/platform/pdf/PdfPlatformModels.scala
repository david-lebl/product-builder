package mpbuilder.platform.pdf

import kyo.*
import java.nio.file.Path

enum PdfStage derives CanEqual:
  case HtmlRender
  case ColorConversion
  case PostProcess

final case class PdfError(
    message: String,
    stage: PdfStage,
    permanent: Boolean = false
) derives CanEqual

/** Which PDF rendering engine backend to use for generating manufacturing PDFs. */
enum PdfEngineMode derives CanEqual:
  case Auto
  case Chromium
  case JvmOnly
  case Stub

/** Domain-agnostic configuration for the manufacturing PDF pipeline.
  * On the Scala Native branch, PDF rendering delegates to `StubPdfRenderer`.
  */
final case class PdfRendererConfig(
    mode: PdfEngineMode = PdfEngineMode.Auto,
    chromeBin: Option[Path] = None,
    gsBin: Option[Path] = None,
    iccDir: Option[Path] = None,
    fontsDir: Option[Path] = None,
    requireGhostscript: Boolean = false,
    allowRemoteFonts: Boolean = false,
    timeoutSeconds: Int = 60
) derives CanEqual

/** Stage 1 outbound port: converts a composed multi-page print HTML document into an RGB vector PDF. */
trait HtmlToPdfRenderer:
  def isAvailable: Boolean < Sync
  def renderHtml(htmlFile: Path, outputPdf: Path): Unit < (Async & Abort[PdfError])

/** Stage 2 outbound port: converts an RGB PDF to press DeviceCMYK using an ICC output profile. */
trait CmykPdfConverter:
  def isAvailable: Boolean < Sync
  def convertToCmyk(
      inputPdf: Path,
      outputPdf: Path,
      iccProfilePath: Option[Path],
      pdfX4: Boolean
  ): Unit < (Async & Abort[PdfError])
