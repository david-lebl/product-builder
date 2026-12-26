package mpbuilder.design.pdf

import kyo.*
import kyo.test.*
import mpbuilder.design.*
import mpbuilder.platform.pdf.PdfRendererConfig
import mpbuilder.shared.*

import java.time.Instant

class ProductionPdfRendererSpec extends Test[Any]:
  "ProductionPdfRenderer (Scala Native stub)" - {
    "delegates to StubPdfRenderer and returns a valid PDF header" in {
      val doc  = DesignTemplates.blank(TemplateContext(Language.En, 2027), DesignProductKind.BusinessCard)
      val snap = DesignSnapshot(
        id = DesignSnapshotId.unsafe("snap-1"),
        designId = DesignId.unsafe("design-1"),
        sourceRevision = 1L,
        name = "Card",
        document = doc,
        orderId = OrderId.unsafe("ord-1"),
        lineIndex = 0,
        componentKey = ComponentKey.Main,
        artworkId = ArtworkId.unsafe("art-1"),
        createdAt = Instant.parse("2026-01-01T00:00:00Z")
      )
      val req = RenderProductionPdfRequest(
        snapshot = snap,
        profile = ProductionProfiles.SummaGoSignCombined,
        assets = Map.empty
      )
      for
        blobs <- BlobStorage.inMemory
        renderer = new ProductionPdfRenderer(blobs, PdfRendererConfig())
        files <- renderer.render(req).orPanic
      yield
        assert(files.nonEmpty)
        assert(files.head.bytes.toArray.startsWith("%PDF-".getBytes("US-ASCII")))
    }
  }
