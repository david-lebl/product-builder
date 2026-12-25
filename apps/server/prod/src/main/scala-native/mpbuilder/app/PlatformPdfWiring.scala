package mpbuilder.app

import mpbuilder.design.{PdfRenderer, StubPdfRenderer}
import mpbuilder.platform.config.EnvReader
import mpbuilder.shared.BlobStorage

/** Scala Native PDF wiring: uses cross-platform [[StubPdfRenderer]] (JVM PDFBox pipeline skipped on Native). */
object PlatformPdfWiring:
  type PdfConfig = Unit

  val defaultPdfConfig: PdfConfig = ()

  def pdfConfigReader: EnvReader[PdfConfig] = EnvReader.succeed(())

  def makeRenderer(blobs: BlobStorage, cfg: PdfConfig): PdfRenderer =
    StubPdfRenderer
