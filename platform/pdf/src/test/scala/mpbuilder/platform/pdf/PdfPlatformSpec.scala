package mpbuilder.platform.pdf

import kyo.test.*

class PdfPlatformSpec extends Test[Any]:
  "PdfRendererConfig (Scala Native stub)" - {
    "defaults to Auto mode" in {
      val cfg = PdfRendererConfig()
      assert(cfg.mode == PdfEngineMode.Auto)
      assert(cfg.timeoutSeconds == 60)
    }
  }
