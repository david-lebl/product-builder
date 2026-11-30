package mpbuilder.shared

import kyo.*
import kyo.test.*

class BlobStorageSpec extends Test[Any]:

  private val bytes = Chunk.from("%PDF-1.7 tiny".getBytes("UTF-8"))

  /** Every known format up to the adapter max, for tests about URL handling rather than validation. */
  private val anyFormat: IngestRules =
    val all = UploadRules(FileFormat.values.toSet, BlobStorage.DefaultMaxBytes)
    IngestRules(all, all)

  "Blob storage & artwork ingest (Phase 5)" - {
    "pure SHA-256 matches FIPS 180-4 test vectors" in {
      assert(Sha256.hex(Array.emptyByteArray) == "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855")
      assert(Sha256.hex("abc".getBytes("UTF-8")) == "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
      assert(Sha256.hex("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq".getBytes("UTF-8")) ==
          "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1")
    }

    "data URLs decode (base64 and percent-encoded) and round-trip" in {
      val encoded = DataUrl.encode("application/pdf", bytes)
      assert(DataUrl.decode(encoded) == Right(DecodedDataUrl("application/pdf", bytes)))
      assert(DataUrl.decode("data:,Hello%2C%20World") == Right(DecodedDataUrl("text/plain", Chunk.from("Hello, World".getBytes("UTF-8")))))
      assert(DataUrl.decode("https://example.com/x.pdf").isLeft)
      assert(DataUrl.decode("data:image/png;base64,@@@").isLeft)
    }

    "storage keys reject traversal and absolute paths" in {
      assert(BlobStorage.validateKey("uploads/ord-1/art-2-flyer.pdf").isRight)
      assert(BlobStorage.validateKey("../secret").isLeft)
      assert(BlobStorage.validateKey("/etc/passwd").isLeft)
      assert(BlobStorage.validateKey("a//b").isLeft)
      assert(BlobStorage.validateKey("a/./b").isLeft)
    }

    "in-memory adapter stores, enforces max size, and deletes" in {
      for
        store <- BlobStorage.inMemory(publicBaseUrl = Some("/api/v1/blobs"), maxBytes = 64)
        meta  <- store.put("drafts/s1/a.pdf", bytes, "application/pdf")
        back  <- store.get("drafts/s1/a.pdf")
        big   <- store.put("drafts/s1/big.bin", Chunk.fill(65)(1.toByte), "application/octet-stream").either
        _     <- store.delete("drafts/s1/a.pdf")
        gone  <- store.get("drafts/s1/a.pdf")
      yield {
        assert(meta.publicUrl.contains("/api/v1/blobs/drafts/s1/a.pdf"))
        assert(meta.sizeBytes == bytes.size.toLong)
        assert(back.map(_.bytes).contains(bytes))
        assert(big == Left(BlobError.TooLarge(65, 64)))
        assert(gone.isEmpty)
      }
    }

    "ingest moves data URLs into storage; public URLs replace inline payloads, blob: passes, external links fail" in {
      val dataUrl = DataUrl.encode("application/pdf", bytes)
      for
        served   <- BlobStorage.inMemory(publicBaseUrl = Some("/api/v1/blobs"))
        browser  <- BlobStorage.inMemory()
        a        <- BlobIngest.ingest(served, "uploads/o/a.pdf", Some(dataUrl), Some(dataUrl), anyFormat)
        b        <- BlobIngest.ingest(browser, "uploads/o/b.pdf", Some(dataUrl), None, anyFormat)
        c        <- BlobIngest.ingest(served, "uploads/o/c.pdf", Some("blob:https://shop.example/1234"), None, anyFormat)
        ext      <- Abort.run[BlobError](BlobIngest.ingest(served, "uploads/o/d.pdf", Some("https://cdn.example/c.pdf"), None, anyFormat))
        stored   <- served.get("uploads/o/a.pdf")
      yield {
        assert(ext == Result.fail(BlobError.UrlNotAllowed("https")))
        assert(a.downloadUrl.contains("/api/v1/blobs/uploads/o/a.pdf"))
        assert(a.previewUrl == a.downloadUrl)
        assert(a.checksumSha256.contains(Sha256.hex(bytes.toArray)))
        assert(a.sizeBytes.contains(bytes.size.toLong))
        assert(stored.isDefined)
        assert(b.downloadUrl.contains(dataUrl))
        // browser in-memory mode keeps the original data URL
        assert(b.checksumSha256.isDefined)
        assert(c == IngestedAsset(Some("blob:https://shop.example/1234"), None, None, None))
        assert(a.format.contains(FileFormat.Pdf))
      }
    }

    "file formats are sniffed from content, never from the declared type" in {
      def b(xs: Int*): Chunk[Byte]  = Chunk.from(xs.map(_.toByte).toArray)
      def t(text: String): Chunk[Byte] = Chunk.from(text.getBytes("UTF-8"))
      assert(FileFormat.sniff(bytes).contains(FileFormat.Pdf))
      assert(FileFormat.sniff(t("garbage\n%PDF-1.4")).contains(FileFormat.Pdf))
      assert(FileFormat.sniff(b(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0)).contains(FileFormat.Png))
      assert(FileFormat.sniff(b(0xff, 0xd8, 0xff, 0xe0)).contains(FileFormat.Jpeg))
      assert(FileFormat.sniff(t("II*\u0000rest")).contains(FileFormat.Tiff))
      assert(FileFormat.sniff(t("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ")).contains(FileFormat.Webp))
      assert(FileFormat.sniff(t("8BPS..")).contains(FileFormat.Psd))
      assert(FileFormat.sniff(t("%!PS-Adobe-3.0 EPSF-3.0")).contains(FileFormat.Eps))
      assert(FileFormat.sniff(t("\uFEFF<?xml version=\"1.0\"?>\n<svg xmlns=\"http://www.w3.org/2000/svg\"/>")).contains(FileFormat.Svg))
      assert(FileFormat.sniff(t("<!doctype html><html><script>alert(1)</script>")).isEmpty)
      assert(FileFormat.sniff(b(0x50, 0x4b, 0x03, 0x04)).isEmpty) // ZIP archives are never a known format
      assert(FileFormat.fromId("JPG").contains(FileFormat.Jpeg))
    }

    "SVG safety check rejects scriptable documents but allows escaped text and data images" in {
      def t(text: String): Chunk[Byte] = Chunk.from(text.getBytes("UTF-8"))
      assert(FileFormat.checkSvgSafety(t("""<svg><text>&lt;script&gt; one=1 javascript: tips</text><image href="data:image/png;base64,AA"/></svg>""")).isRight)
      assert(FileFormat.checkSvgSafety(t("""<svg><foreignObject><div xmlns="http://www.w3.org/1999/xhtml" style="font-size:12pt">Hi</div></foreignObject></svg>""")).isRight)
      assert(FileFormat.checkSvgSafety(t("<svg><script>alert(1)</script></svg>")).isLeft)
      assert(FileFormat.checkSvgSafety(t("""<svg onload="alert(1)"/>""")).isLeft)
      assert(FileFormat.checkSvgSafety(t("<svg><rect\n\tonclick='x()'/></svg>")).isLeft)
      assert(FileFormat.checkSvgSafety(t("""<svg><a href="JavaScript:alert(1)">x</a></svg>""")).isLeft)
      assert(FileFormat.checkSvgSafety(t("""<!DOCTYPE svg [<!ENTITY x "y">]><svg/>""")).isLeft)
      assert(FileFormat.checkSvgSafety(t("""<svg><iframe src="x"/></svg>""")).isLeft)
      assert(FileFormat.checkSvgSafety(t("""<svg><image href="data:text/html;base64,AA"/></svg>""")).isLeft)
    }

    "ingest rules enforce formats, sizes and preview limits, store the detected MIME and clean up on rejection" in {
      val pdfOnly = IngestRules(
        original = UploadRules(Set(FileFormat.Pdf, FileFormat.Svg), maxBytes = 64),
        preview = UploadRules(Set(FileFormat.Png), maxBytes = 16),
      )
      val html    = DataUrl.encode("application/pdf", Chunk.from("<html><script>x</script></html>".getBytes("UTF-8")))
      val pdfUrl  = DataUrl.encode("text/html", bytes) // lies about its type: stored as application/pdf anyway
      val bigPdf  = DataUrl.encode("application/pdf", Chunk.from(("%PDF-1.7 " + "x" * 200).getBytes("UTF-8")))
      val evilSvg = DataUrl.encode("image/svg+xml", Chunk.from("""<svg onload="alert(1)"/>""".getBytes("UTF-8")))
      val pngUrl  = DataUrl.encode("image/png", Chunk.from(Array(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a).map(_.toByte)) ++ Chunk.fill(20)(0.toByte))
      for
        store   <- BlobStorage.inMemory(publicBaseUrl = Some("/api/v1/blobs"))
        ok      <- BlobIngest.ingest(store, "u/ok.pdf", Some(pdfUrl), None, pdfOnly)
        okMeta  <- store.get("u/ok.pdf")
        wrong   <- Abort.run[BlobError](BlobIngest.ingest(store, "u/html.pdf", Some(html), None, pdfOnly))
        big     <- Abort.run[BlobError](BlobIngest.ingest(store, "u/big.pdf", Some(bigPdf), None, pdfOnly))
        svg     <- Abort.run[BlobError](BlobIngest.ingest(store, "u/evil.svg", Some(evilSvg), None, pdfOnly))
        bigPrev <- Abort.run[BlobError](BlobIngest.ingest(store, "u/withprev.pdf", Some(pdfUrl), Some(pngUrl), pdfOnly))
        orphan  <- store.get("u/withprev.pdf")
      yield {
        assert(ok.format.contains(FileFormat.Pdf))
        assert(okMeta.map(_.meta.mimeType).contains("application/pdf"))
        assert(wrong == Result.fail(BlobError.UnsupportedFormat(None, List("pdf", "svg"))))
        assert(big.failure.exists(_.isInstanceOf[BlobError.TooLarge]))
        assert(svg.failure.exists(_.isInstanceOf[BlobError.UnsafeContent]))
        assert(bigPrev.failure.exists(_.isInstanceOf[BlobError.TooLarge]))
        // the rejected preview must not leave the already stored original behind
        assert(orphan.isEmpty)
      }
    }

    "in-memory id sequence is monotonic" in {
      for
        seq <- IdSequence.inMemory(41)
        a   <- seq.next
        b   <- seq.next
      yield {
        assert(a == 42L)
        assert(b == 43L)
      }
    }
  }
