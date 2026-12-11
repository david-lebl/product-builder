package mpbuilder.shared

import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.testkit.*

class FileFormatSpec extends CESpec:

  private val bytes = fs2.Chunk.array("%PDF-1.7 tiny".getBytes("UTF-8"))

  "Uploaded file formats" - {
    "file formats are sniffed from content, never from the declared type" in {
      def b(xs: Int*): fs2.Chunk[Byte]     = fs2.Chunk.array(xs.map(_.toByte).toArray)
      def t(text: String): fs2.Chunk[Byte] = fs2.Chunk.array(text.getBytes("UTF-8"))
      assert(FileFormat.sniff(bytes).contains(FileFormat.Pdf))
      assert(FileFormat.sniff(t("garbage\n%PDF-1.4")).contains(FileFormat.Pdf))
      assert(FileFormat.sniff(b(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0)).contains(FileFormat.Png))
      assert(FileFormat.sniff(b(0xff, 0xd8, 0xff, 0xe0)).contains(FileFormat.Jpeg))
      assert(FileFormat.sniff(t("II*\u0000rest")).contains(FileFormat.Tiff))
      assert(FileFormat.sniff(t("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ")).contains(FileFormat.Webp))
      assert(FileFormat.sniff(t("8BPS..")).contains(FileFormat.Psd))
      assert(FileFormat.sniff(t("%!PS-Adobe-3.0 EPSF-3.0")).contains(FileFormat.Eps))
      assert(
        FileFormat
          .sniff(t("\uFEFF<?xml version=\"1.0\"?>\n<svg xmlns=\"http://www.w3.org/2000/svg\"/>"))
          .contains(FileFormat.Svg)
      )
      assert(FileFormat.sniff(t("<!doctype html><html><script>alert(1)</script>")).isEmpty)
      assert(FileFormat.sniff(b(0x50, 0x4b, 0x03, 0x04)).isEmpty) // ZIP archives are never a known format
      assert(FileFormat.fromId("JPG").contains(FileFormat.Jpeg))
    }

    "SVG safety check rejects scriptable documents but allows escaped text and data images" in {
      def t(text: String): fs2.Chunk[Byte] = fs2.Chunk.array(text.getBytes("UTF-8"))
      assert(
        FileFormat
          .checkSvgSafety(
            t(
              """<svg><text>&lt;script&gt; one=1 javascript: tips</text><image href="data:image/png;base64,AA"/></svg>"""
            )
          )
          .isRight
      )
      assert(
        FileFormat
          .checkSvgSafety(
            t(
              """<svg><foreignObject><div xmlns="http://www.w3.org/1999/xhtml" style="font-size:12pt">Hi</div></foreignObject></svg>"""
            )
          )
          .isRight
      )
      assert(FileFormat.checkSvgSafety(t("<svg><script>alert(1)</script></svg>")).isLeft)
      assert(FileFormat.checkSvgSafety(t("""<svg onload="alert(1)"/>""")).isLeft)
      assert(FileFormat.checkSvgSafety(t("<svg><rect\n\tonclick='x()'/></svg>")).isLeft)
      assert(FileFormat.checkSvgSafety(t("""<svg><a href="JavaScript:alert(1)">x</a></svg>""")).isLeft)
      assert(FileFormat.checkSvgSafety(t("""<!DOCTYPE svg [<!ENTITY x "y">]><svg/>""")).isLeft)
      assert(FileFormat.checkSvgSafety(t("""<svg><iframe src="x"/></svg>""")).isLeft)
      assert(FileFormat.checkSvgSafety(t("""<svg><image href="data:text/html;base64,AA"/></svg>""")).isLeft)
    }
  }
