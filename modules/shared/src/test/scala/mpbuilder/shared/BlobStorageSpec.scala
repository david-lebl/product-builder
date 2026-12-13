package mpbuilder.shared

import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.testkit.*

class BlobStorageSpec extends CESpec:

  private def utf8(s: String): Array[Byte] = s.getBytes("UTF-8")
  private def key(raw: String): BlobKey    = BlobKey.unsafe(raw)

  /** `bytes` in chunks of `size` bytes (`perChunk` is kept for the Kyo original's layout: fs2 chunks are flat). */
  private def chunked(bytes: Array[Byte], size: Int, perChunk: Int = 1): ByteStream =
    val _ = perChunk
    fs2.Stream.emits(bytes.grouped(size).toSeq).flatMap(a => fs2.Stream.chunk(fs2.Chunk.array(a)))

  private val pdf: Array[Byte] = utf8("%PDF-1.7\n" + "x" * 10_000)
  private val pdfOnly          = ContentRules(Set(FileFormat.Pdf, FileFormat.Svg), maxSize = 64.kib)

  "Blob storage & content ingest" - {
    "pure SHA-256 matches FIPS 180-4 test vectors" in {
      assert(Sha256.hex(Array.emptyByteArray) == "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855")
      assert(Sha256.hex(utf8("abc")) == "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
      assert(
        Sha256.hex(utf8("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq")) ==
          "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1"
      )
    }

    "incremental SHA-256 equals the one-shot digest for every split" in {
      val data   = Array.tabulate(1000)(i => (i * 31 + 7).toByte)
      val splits = List(1, 3, 55, 56, 63, 64, 65, 127, 999)
      splits.foreach { at =>
        val incremental = Sha256.empty.update(data.take(at)).update(data.drop(at)).digest
        assert(incremental == Sha256.digest(data), s"split at $at")
      }
      val byByte = data.foldLeft(Sha256.empty)((s, b) => s.update(Array(b)))
      assert(byByte.digest == Sha256.digest(data))
      assert(byByte.length == 1000L)
    }

    "keys reject traversal, absolute paths and hidden (dot) segments" in {
      assert(BlobKey("uploads/ord-1/art-2-flyer.pdf").isRight)
      assert(BlobKey("../secret").isLeft)
      assert(BlobKey("/etc/passwd").isLeft)
      assert(BlobKey("a//b").isLeft)
      assert(BlobKey("a/./b").isLeft)
      assert(BlobKey("staging/.upload-123.tmp").isLeft && BlobKey(".hidden").isLeft && BlobKey("a/..b").isLeft)
      assert(BlobKey("a/b.c.d").isRight)
      assert((key("staging") / ".upload-1.tmp").isLeft)
      assert(FileFormat.values.forall(f => MediaType(f.mimeType) == Right(f.mediaType)))
      assert(key("a/b").fileName == "b")
      assert((key("a") / "b.pdf").map(_.value) == Right("a/b.pdf"))
      assert(MediaType("Application/PDF; charset=x").map(_.value) == Right("application/pdf"))
      assert(MediaType("nonsense").isLeft)
    }

    "in-memory adapter: put, stat, open, copy, move (retyping) and idempotent delete" in {
      for
        store  <- BlobStorage.inMemory
        info   <- store.put(key("staging/u1"), MediaType.OctetStream, chunked(pdf, 100)).ok
        stat   <- store.stat(key("staging/u1")).ok
        back   <- store.open(key("staging/u1")).map(_.get).flatMap(c => BlobStorage.collect(c.body)).ok
        copied <- store.copy(key("staging/u1"), key("copy/u1")).ok
        moved  <- store.move(key("staging/u1"), key("final/u1.pdf"), FileFormat.Pdf.mediaType).ok
        gone   <- store.stat(key("staging/u1")).ok
        miss   <- store.move(key("staging/u1"), key("x"), MediaType.OctetStream).either
        _      <- store.delete(key("final/u1.pdf")).ok
        _      <- store.delete(key("final/u1.pdf")).ok
        after  <- store.stat(key("final/u1.pdf")).ok
      yield
        assert(info == BlobInfo(key("staging/u1"), MediaType.OctetStream, ByteSize.fromBytes(pdf.length.toLong)))
        assert(stat.contains(info))
        assert(back.sameElements(pdf))
        assert(copied.contentType == MediaType.OctetStream)
        assert(moved == BlobInfo(key("final/u1.pdf"), FileFormat.Pdf.mediaType, info.size))
        assert(gone.isEmpty)
        assert(miss == Left(BlobError.NotFound(key("staging/u1"))))
        assert(after.isEmpty)
    }

    "ingest verifies format, size and checksum while streaming into the sink" in {
      for
        store  <- BlobStorage.inMemory
        result <- ContentIngest
          .verify(
            chunked(pdf, 7, perChunk = 3),
            pdfOnly.copy(declaredSize = Some(ByteSize.fromBytes(pdf.length.toLong)))
          ) { body =>
            store.put(key("u/a"), MediaType.OctetStream, body)
          }
          .ok
        (info, content) = result
      yield
        assert(content == VerifiedContent(FileFormat.Pdf, ByteSize.fromBytes(pdf.length.toLong), Sha256.digest(pdf)))
        assert(info.size == content.size)
    }

    "ingest detects small files at the end of the stream and rejects empty ones" in {
      val tinyPng = Array(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a).map(_.toByte) ++ Array.fill[Byte](8)(0)
      for
        png   <- ContentIngest.inspect(chunked(tinyPng, 3), ContentRules(Set(FileFormat.Png), 1.kib)).ok
        empty <- ContentIngest.inspect(fs2.Stream.empty, ContentRules(Set(FileFormat.Png), 1.kib)).either
      yield
        assert(png.format == FileFormat.Png)
        assert(empty == Left(BlobError.Rejected(ContentRejection.Empty)))
    }

    "rejections abort the stream mid-transfer and an atomic sink stores nothing" in {
      val html    = utf8("<html><script>x</script></html>" + " " * 5000)
      val evilSvg = utf8("""<svg xmlns="http://www.w3.org/2000/svg" onload="alert(1)"/>""")
      val safeSvg = utf8("""<svg xmlns="http://www.w3.org/2000/svg"><rect width="1" height="1"/></svg>""")
      def attempt(bytes: Array[Byte], rules: ContentRules, k: String) =
        for
          store <- BlobStorage.inMemory
          res   <- ContentIngest
            .verify(chunked(bytes, 512), rules)(body => store.put(key(k), MediaType.OctetStream, body))
            .either
          left <- store.stat(key(k)).ok
        yield (res.map(_._2), left)
      for
        wrong    <- attempt(html, pdfOnly, "u/html")
        tooBig   <- attempt(pdf, pdfOnly.copy(maxSize = 2.kib), "u/big")
        mismatch <- attempt(pdf, pdfOnly.copy(declaredSize = Some(100.bytes)), "u/lie")
        atLimit  <- attempt(pdf, pdfOnly.copy(maxSize = 1000.bytes, declaredSize = Some(1000.bytes)), "u/limit")
        short    <- attempt(pdf, pdfOnly.copy(declaredSize = Some(ByteSize.fromBytes(pdf.length + 1L))), "u/short")
        svg      <- attempt(evilSvg, pdfOnly, "u/evil")
        svgBig   <- attempt(safeSvg, pdfOnly.copy(maxSvgSize = 10.bytes), "u/svgbig")
        okSvg    <- attempt(safeSvg, pdfOnly, "u/ok")
        declared <- ContentIngest.inspect(chunked(pdf, 512), pdfOnly.copy(declaredSize = Some(1.mib))).either
      yield
        assert(
          wrong == (Left(BlobError.Rejected(ContentRejection.UnsupportedFormat(None, pdfOnly.allowedFormats))), None)
        )
        assert(tooBig == (Left(BlobError.Rejected(ContentRejection.TooLarge(2.kib))), None))
        assert(mismatch == (Left(BlobError.Rejected(ContentRejection.SizeMismatch(100.bytes, 512.bytes))), None))
        // Over the declared size that is also the limit: a mismatch, not "too large".
        assert(atLimit == (Left(BlobError.Rejected(ContentRejection.SizeMismatch(1000.bytes, 1024.bytes))), None))
        assert(
          short._1 == Left(
            BlobError.Rejected(
              ContentRejection.SizeMismatch(ByteSize.fromBytes(pdf.length + 1L), ByteSize.fromBytes(pdf.length.toLong))
            )
          )
        )
        assert(short._2.isEmpty)
        assert(svg._1.left.exists {
          case BlobError.Rejected(_: ContentRejection.UnsafeContent) => true; case _ => false
        })
        assert(svg._2.isEmpty)
        assert(svgBig == (Left(BlobError.Rejected(ContentRejection.TooLarge(10.bytes))), None))
        assert(okSvg._1.map(_.format) == Right(FileFormat.Svg))
        assert(okSvg._2.isDefined)
        assert(declared == Left(BlobError.Rejected(ContentRejection.TooLarge(64.kib))))
    }

    "exactly holds a stream to its size without looking at its content; an atomic sink stores nothing else" in {
      val bytes                         = Array.fill[Byte](3000)(7)
      def attempt(size: Int, k: String) =
        for
          store <- BlobStorage.inMemory
          res   <- store
            .put(
              key(k),
              MediaType.OctetStream,
              ContentIngest.exactly(chunked(bytes, 512), ByteSize.fromBytes(size.toLong))
            )
            .either
          left <- store.stat(key(k)).ok
        yield (res.map(_.size), left.map(_.size))
      for
        exact <- attempt(3000, "p/exact")
        over  <- attempt(2000, "p/over")
        under <- attempt(3001, "p/under")
      yield
        assert(exact == (Right(3000.bytes), Some(3000.bytes)))
        assert(over == (Left(BlobError.Rejected(ContentRejection.SizeMismatch(2000.bytes, 2048.bytes))), None))
        assert(under == (Left(BlobError.Rejected(ContentRejection.SizeMismatch(3001.bytes, 3000.bytes))), None))
    }

    "in-memory id sequence is monotonic" in {
      for
        seq <- IdSequence.inMemory(41)
        a   <- seq.next
        b   <- seq.next
      yield
        assert(a == 42L)
        assert(b == 43L)
    }
  }
