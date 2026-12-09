package mpbuilder.platform
package blob

import kyo.*
import kyo.test.*
import mpbuilder.shared.*

/** A store under test plus, for adapters with a physical footprint, every file it currently holds (relative paths),
  * so the contract can prove failed writes leave neither objects nor temp files behind.
  */
final case class BlobFixture(store: BlobStorage, files: Chunk[String] < Sync)

/** The [[BlobStorage]] port semantics every adapter must satisfy (reference: `BlobStorage.inMemory`). */
trait BlobStorageContract:
  self: Test[Any] =>

  protected def key(raw: String): BlobKey = BlobKey.unsafe(raw)

  /** Deterministic bytes starting with a PDF header (so `ContentIngest` detects them as PDF). */
  protected def pdfBytes(size: Int): Array[Byte] =
    val head = "%PDF-1.7\n".getBytes("US-ASCII")
    head ++ Array.tabulate(size - head.length)(i => (i * 31 + 7).toByte)

  /** `bytes` as a stream of `size`-byte spans. */
  protected def chunked(bytes: Array[Byte], size: Int): ByteStream =
    Stream.init(bytes.grouped(size).map(Span.from(_)).toSeq, chunkSize = 1)

  private val Pdf = MediaType.Pdf

  protected def blobStorageContract(label: String, fresh: => BlobFixture < (Async & Abort[Throwable])): Unit =
    label - {
      "put, stat and open round-trip a multi-span body larger than one read chunk" in {
        val data = pdfBytes(200_000)
        for
          fx     <- fresh
          info   <- fx.store.put(key("orders/ord-1/art.pdf"), Pdf, chunked(data, 10_000))
          stat   <- fx.store.stat(key("orders/ord-1/art.pdf"))
          opened <- fx.store.open(key("orders/ord-1/art.pdf")).someOrFail(new AssertionError("missing"))
          back   <- BlobStorage.collect(opened.body)
          again  <- BlobStorage.collect(opened.body)
        yield
          assert(info == BlobInfo(key("orders/ord-1/art.pdf"), Pdf, ByteSize.fromBytes(data.length.toLong)))
          assert(stat.contains(info))
          assert(opened.info == info)
          assert(back.sameElements(data))
          assert(again.sameElements(data), "the body can be run again")
      }

      "put replaces an existing object; missing objects stat and open as None" in {
        for
          fx   <- fresh
          _    <- fx.store.put(key("a/b"), Pdf, chunked(pdfBytes(5_000), 1_000))
          info <- fx.store.put(key("a/b"), MediaType.OctetStream, BlobStorage.streamOf(Array[Byte](1, 2, 3)))
          back <- fx.store
            .open(key("a/b"))
            .someOrFail(new AssertionError("missing"))
            .map(c => BlobStorage.collect(c.body))
          stat <- fx.store.stat(key("a/missing"))
          open <- fx.store.open(key("a/missing"))
        yield
          assert(info == BlobInfo(key("a/b"), MediaType.OctetStream, ByteSize.fromBytes(3)))
          assert(back.sameElements(Array[Byte](1, 2, 3)))
          assert(stat.isEmpty)
          assert(open.isEmpty)
      }

      "a body failing mid-stream propagates its own error and leaves nothing behind" in {
        val rejection = BlobError.Rejected(ContentRejection.TooLarge(1.kib))
        val failing   =
          chunked(pdfBytes(150_000), 10_000).concat(Stream[Span[Byte], Async & Abort[BlobError]](Abort.fail(rejection)))
        for
          fx       <- fresh
          _        <- fx.store.put(key("keep/x"), Pdf, chunked(pdfBytes(2_000), 500))
          before   <- fx.files
          fresh1   <- Abort.run[BlobError](fx.store.put(key("new/y"), Pdf, failing))
          replace  <- Abort.run[BlobError](fx.store.put(key("keep/x"), MediaType.OctetStream, failing))
          newStat  <- fx.store.stat(key("new/y"))
          keepStat <- fx.store.stat(key("keep/x"))
          after    <- fx.files
        yield
          assert(fresh1 == Result.fail(rejection))
          assert(replace == Result.fail(rejection))
          assert(newStat.isEmpty)
          assert(keepStat.map(_.contentType).contains(Pdf), "a failed replace keeps the previous object")
          assert(after == before)
      }

      "a body that panics leaves nothing behind" in {
        val boom     = new RuntimeException("boom")
        val panicing = chunked(pdfBytes(100_000), 10_000).concat(
          Stream[Span[Byte], Async & Abort[BlobError]](Sync.defer(throw boom))
        )
        for
          fx    <- fresh
          res   <- Abort.run[BlobError](fx.store.put(key("p/z"), Pdf, panicing))
          stat  <- fx.store.stat(key("p/z"))
          files <- fx.files
        yield
          assert(res.panic.contains(boom))
          assert(stat.isEmpty)
          assert(files.isEmpty)
      }

      "an interrupted upload leaves nothing behind" in {
        for
          fx      <- fresh
          started <- Latch.init(1)
          body = chunked(pdfBytes(100_000), 10_000).concat(
            Stream[Span[Byte], Async & Abort[BlobError]](started.release.andThen(Async.sleep(1.hours)))
          )
          fiber <- Fiber.initUnscoped(fx.store.put(key("i/u"), Pdf, body))
          _     <- started.await
          _     <- fiber.interruptAwait
          stat  <- fx.store.stat(key("i/u"))
          files <- fx.files
        yield
          assert(stat.isEmpty)
          assert(files.isEmpty)
      }

      "copy keeps the type; move retypes and removes the source" in {
        val data = pdfBytes(70_000)
        for
          fx     <- fresh
          staged <- fx.store.put(key("staging/u1"), MediaType.OctetStream, chunked(data, 7_000))
          copied <- fx.store.copy(key("staging/u1"), key("copies/u1"))
          moved  <- fx.store.move(key("staging/u1"), key("final/u1.pdf"), Pdf)
          gone   <- fx.store.stat(key("staging/u1"))
          copyS  <- fx.store.stat(key("copies/u1"))
          finalS <- fx.store.stat(key("final/u1.pdf"))
          back   <- fx.store
            .open(key("final/u1.pdf"))
            .someOrFail(new AssertionError("missing"))
            .map(c => BlobStorage.collect(c.body))
        yield
          assert(copied == staged.copy(key = key("copies/u1")))
          assert(copyS.contains(copied))
          assert(moved == BlobInfo(key("final/u1.pdf"), Pdf, staged.size))
          assert(finalS.contains(moved))
          assert(gone.isEmpty)
          assert(back.sameElements(data))
      }

      "copy and move of a missing source fail with NotFound; delete is idempotent" in {
        for
          fx    <- fresh
          copy  <- Abort.run[BlobError](fx.store.copy(key("nope"), key("x")))
          move  <- Abort.run[BlobError](fx.store.move(key("nope"), key("x"), Pdf))
          _     <- fx.store.put(key("d/1"), Pdf, chunked(pdfBytes(1_000), 100))
          _     <- fx.store.delete(key("d/1"))
          _     <- fx.store.delete(key("d/1"))
          _     <- fx.store.delete(key("never/existed"))
          stat  <- fx.store.stat(key("d/1"))
          files <- fx.files
        yield
          assert(copy == Result.fail(BlobError.NotFound(key("nope"))))
          assert(move == Result.fail(BlobError.NotFound(key("nope"))))
          assert(stat.isEmpty)
          assert(files.isEmpty)
      }

      "ContentIngest piped into put stores verified bytes and commits nothing it rejects mid-stream" in {
        val rules = ContentRules(Set(FileFormat.Pdf), maxSize = 64.kib)
        val ok    = pdfBytes(40_000)
        for
          fx       <- fresh
          accepted <- ContentIngest.verify(chunked(ok, 4_096), rules)(fx.store.put(key("in/ok"), Pdf, _))
          rejected <- Abort.run[BlobError](
            ContentIngest.verify(chunked(pdfBytes(200_000), 4_096), rules)(fx.store.put(key("in/big"), Pdf, _))
          )
          stat  <- fx.store.stat(key("in/big"))
          files <- fx.files
        yield
          val (info, verified) = accepted
          assert(verified == VerifiedContent(FileFormat.Pdf, ByteSize.fromBytes(ok.length.toLong), Sha256.digest(ok)))
          assert(info.size == verified.size)
          assert(rejected == Result.fail(BlobError.Rejected(ContentRejection.TooLarge(64.kib))))
          assert(stat.isEmpty)
          assert(!files.exists(_.startsWith("in/big")))
          assert(!files.exists(_.contains(".upload-")))
      }
    }
