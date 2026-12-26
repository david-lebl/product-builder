package mpbuilder.design.pdf

import kyo.*
import mpbuilder.design.*
import mpbuilder.platform.pdf.*
import mpbuilder.shared.BlobStorage

/** Stubbed manufacturing PDF renderer for Scala Native — delegates to [[StubPdfRenderer]]. */
final class ProductionPdfRenderer(
    @annotation.unused blobs: BlobStorage,
    @annotation.unused config: PdfRendererConfig = PdfRendererConfig(),
    @annotation.unused htmlPrinterOverride: Option[HtmlToPdfRenderer] = None,
    @annotation.unused cmykConverterOverride: Option[CmykPdfConverter] = None
) extends PdfRenderer:

  override def render(req: RenderProductionPdfRequest): List[RenderedPdfFile] < (Async & Abort[String]) =
    StubPdfRenderer.render(req)
