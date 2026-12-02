package mpbuilder.shared

import java.nio.charset.StandardCharsets
import kyo.*
import kyo.test.*

class FileFormatSpec extends Test[Any]:

  private def utf8(s: String): Chunk[Byte] = Chunk.from(s.getBytes(StandardCharsets.UTF_8))

  "FileFormat detection" - {
    "detects PDF at offset 0 and within the first 1 KiB, and rejects past 1 KiB" in {
      val atZero = utf8("%PDF-1.7\n...")
      val at512  = Chunk.fill(512)(' '.toByte) ++ utf8("%PDF-1.4\n...")
      val at1019 = Chunk.fill(1019)('A'.toByte) ++ utf8("%PDF-1.5")
      val at1020 = Chunk.fill(1020)('A'.toByte) ++ utf8("%PDF-1.5")
      assert(FileFormat.detect(atZero).contains(FileFormat.Pdf))
      assert(FileFormat.detect(at512).contains(FileFormat.Pdf))
      assert(FileFormat.detect(at1019).contains(FileFormat.Pdf))
      assert(FileFormat.detect(at1020).isEmpty)
      assert(FileFormat.Pdf.mimeType == "application/pdf")
      assert(FileFormat.Pdf.inlineSafe)
    }

    "detects PNG, JPEG, WebP, TIFF, PSD, and binary/ASCII EPS" in {
      val png    = Chunk.from(Array(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00).map(_.toByte))
      val jpg    = Chunk.from(Array(0xff, 0xd8, 0xff, 0xe0).map(_.toByte))
      val webp   = utf8("RIFF") ++ Chunk.fill(4)(0.toByte) ++ utf8("WEBP")
      val tiffLe = Chunk.from(Array(0x49, 0x49, 0x2a, 0x00, 0x08).map(_.toByte))
      val tiffBe = Chunk.from(Array(0x4d, 0x4d, 0x00, 0x2a, 0x08).map(_.toByte))
      val psd    = utf8("8BPS") ++ Chunk.from(Array(0x00, 0x01, 0x00).map(_.toByte))
      val binEps = Chunk.from(Array(0xc5, 0xd0, 0xd3, 0xc6, 0x00).map(_.toByte))
      val ascEps = utf8("%!PS-Adobe-3.0 EPSF-3.0\n%%BoundingBox: 0 0 10 10\n")

      assert(FileFormat.detect(png).contains(FileFormat.Png))
      assert(FileFormat.detect(jpg).contains(FileFormat.Jpeg))
      assert(FileFormat.detect(webp).contains(FileFormat.Webp))
      assert(FileFormat.detect(tiffLe).contains(FileFormat.Tiff))
      assert(FileFormat.detect(tiffBe).contains(FileFormat.Tiff))
      assert(FileFormat.detect(psd).contains(FileFormat.Psd))
      assert(FileFormat.detect(binEps).contains(FileFormat.Eps))
      assert(FileFormat.detect(ascEps).contains(FileFormat.Eps))

      assert(FileFormat.Png.inlineSafe)
      assert(FileFormat.Jpeg.inlineSafe)
      assert(FileFormat.Webp.inlineSafe)
      assert(!FileFormat.Tiff.inlineSafe)
      assert(!FileFormat.Psd.inlineSafe)
      assert(!FileFormat.Eps.inlineSafe)
      assert(!FileFormat.Svg.inlineSafe)
    }

    "detects SVG with optional BOM, XML prolog, and comments, and rejects HTML or arbitrary data" in {
      val plainSvg  = utf8("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 10 10\"/>")
      val prologSvg =
        utf8("\uFEFF  <?xml version=\"1.0\"?>\n<!-- crop marks -->\n<SVG width=\"10\" height=\"10\"></SVG>")
      val htmlWithSvg = utf8("<html><body><svg></svg></body></html>")
      val random      = utf8("hello world")

      assert(FileFormat.detect(plainSvg).contains(FileFormat.Svg))
      assert(FileFormat.detect(prologSvg).contains(FileFormat.Svg))
      assert(FileFormat.detect(htmlWithSvg).isEmpty)
      assert(FileFormat.detect(random).isEmpty)
      assert(FileFormat.detect(Chunk.empty[Byte]).isEmpty)
    }
  }

  "SVG safety validation" - {
    "accepts clean print proof SVGs including standard XML entities and font/stroke attributes" in {
      val safeSvg = utf8(
        """<?xml version="1.0" encoding="UTF-8"?>
          |<svg xmlns="http://www.w3.org/2000/svg" version="1.1" viewBox="0 0 100 100">
          |  <rect x="0" y="0" width="100" height="100" stroke-linejoin="round" stop-opacity="0.5"/>
          |  <text x="10" y="20" font-size="12" dominant-baseline="middle">A &amp; B &lt;3&gt;</text>
          |</svg>""".stripMargin
      )
      assert(FileFormat.validateSvgSafety(safeSvg).isRight)
    }

    "rejects <script>, entities, iframe/embed/object, javascript: URLs, on*= handlers, and data:text/ references" in {
      val scriptTag = utf8("<svg><script>alert(1)</script></svg>")
      val nsScript  = utf8("<svg xmlns:x=\"http://www.w3.org/2000/svg\"><x:script>alert(1)</x:script></svg>")
      val entityDtd = utf8("<!DOCTYPE svg [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]><svg>&xxe;</svg>")
      val customEnt = utf8("<svg><text>&customEntity;</text></svg>")
      val iframeTag = utf8("<svg><foreignObject><iframe src=\"https://evil.example\"/></foreignObject></svg>")
      val embedTag  = utf8("<svg><embed src=\"https://evil.example\"/></svg>")
      val objectTag = utf8("<svg><object data=\"https://evil.example\"/></svg>")
      val jsUrl     = utf8("<svg><a href=\"javascript:alert(1)\"><rect/></a></svg>")
      val obfJsUrl  = utf8("<svg><a href=\"&#x6a;ava\nscript:alert(1)\"><rect/></a></svg>")
      val onLoad    = utf8("<svg onload=\"alert(1)\"></svg>")
      val onSlash   = utf8("<svg><rect/onclick=alert(1)/></svg>")
      val dataText  = utf8("<svg><image href=\"data:text/html,<script>alert(1)</script>\"/></svg>")

      List(
        scriptTag,
        nsScript,
        entityDtd,
        customEnt,
        iframeTag,
        embedTag,
        objectTag,
        jsUrl,
        obfJsUrl,
        onLoad,
        onSlash,
        dataText
      )
        .foreach { bad =>
          assert(FileFormat.validateSvgSafety(bad).isLeft)
        }
    }
  }
