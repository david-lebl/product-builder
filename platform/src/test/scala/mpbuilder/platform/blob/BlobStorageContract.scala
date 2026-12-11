package mpbuilder.platform
package blob

import cats.effect.*
import cats.effect.std.CountDownLatch
import cats.syntax.all.*
import fs2.Stream
import mpbuilder.shared.*
import mpbuilder.testkit.*

import scala.concurrent.duration.*

/** A store under test plus, for adapters with a physical footprint, every file it currently holds (relative paths),
  * so the contract can prove failed writes leave neither objects nor temp files behind.
  */
final case class BlobFixture(store: BlobStorage, files: IO[List[String]])

/** The [[BlobStorage]] port semantics every adapter must satisfy (reference: `BlobStorage.inMemory`). */
trait BlobStorageContract:
  self: CESpec =>

  protected def key(raw: String): BlobKey = BlobKey.unsafe(raw)

  /** Deterministic bytes starting with a PDF header (so `ContentIngest` detects them as PDF). */
  protected def pdfBytes(size: Int): Array[Byte] =
    val head = "%PDF-1.7\n".getBytes("US-ASCII")
    head ++ Array.tabulate(size - head.length)(i => (i * 31 + 7).toByte)

  /** `bytes` as a stream of `size`-byte chunks. */
  protected def chunked(bytes: Array[Byte], size: Int): ByteStream =
    Stream.emits(bytes.grouped(size).toSeq).flatMap(a => Stream.chunk(fs2.Chunk.array(a)))

  private val Pdf = MediaType.Pdf

  protected def blobStorageContract(label: String, fresh: => IO[BlobFixture]): Unit =
    label - {
      "put, stat and open round-trip a multi-chunk body larger than one read chunk" in {
        val data = pdfBytes(200_000)
        for
          fx     <- fresh
          info   <- fx.store.put(key("orders/ord-1/art.pdf"), Pdf, chunked(data, 10_000)).ok
          stat   <- fx.store.stat(key("orders/ord-1/art.pdf")).ok
          opened <- fx.store.open(key("orders/ord-1/art.pdf")).ok.map(_.getOrElse(fail("missing")))
          back   <- BlobStorage.collect(opened.body).ok
          again  <- BlobStorage.collect(opened.body).ok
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
          _    <- fx.store.put(key("a/b"), Pdf, chunked(pdfBytes(5_000), 1_000)).ok
          info <- fx.store.put(key("a/b"), MediaType.OctetStream, BlobStorage.streamOf(Array[Byte](1, 2, 3))).ok
          back <- fx.store.open(key("a/b")).ok.flatMap(c => BlobStorage.collect(c.get.body).ok)
          stat <- fx.store.stat(key("a/missing")).ok
          open <- fx.store.open(key("a/missing")).ok
        yield
          assert(info == BlobInfo(key("a/b"), MediaType.OctetStream, ByteSize.fromBytes(3)))
          assert(back.sameElements(Array[Byte](1, 2, 3)))
          assert(stat.isEmpty)
          assert(open.isEmpty)
      }

      "a body failing mid-stream propagates its own error and leaves nothing behind" in {
        val rejection = BlobError.Rejected(ContentRejection.TooLarge(1.kib))
        val failing   = chunked(pdfBytes(150_000), 10_000) ++ BlobStorage.raise(rejection)
        for
          fx       <- fresh
          _        <- fx.store.put(key("keep/x"), Pdf, chunked(pdfBytes(2_000), 500)).ok
          before   <- fx.files
          fresh1   <- fx.store.put(key("new/y"), Pdf, failing).value
          replace  <- fx.store.put(key("keep/x"), MediaType.OctetStream, failing).value
          newStat  <- fx.store.stat(key("new/y")).ok
          keepStat <- fx.store.stat(key("keep/x")).ok
          after    <- fx.files
        yield
          assert(fresh1 == Left(rejection))
          assert(replace == Left(rejection))
          assert(newStat.isEmpty)
          assert(keepStat.map(_.contentType).contains(Pdf), "a failed replace keeps the previous object")
          assert(after == before)
      }

      "a body that fails with a defect leaves nothing behind" in {
        val boom    = new RuntimeException("boom")
        val failing = chunked(pdfBytes(100_000), 10_000) ++ Stream.raiseError[IO](boom)
        for
          fx    <- fresh
          res   <- fx.store.put(key("p/z"), Pdf, failing).value.attempt
          stat  <- fx.store.stat(key("p/z")).ok
          files <- fx.files
        yield
          assert(res == Left(boom))
          assert(stat.isEmpty)
          assert(files.isEmpty)
      }

      "an interrupted upload leaves nothing behind" in {
        for
          fx      <- fresh
          started <- CountDownLatch[IO](1)
          body = chunked(pdfBytes(100_000), 10_000) ++ Stream.exec(started.release *> IO.sleep(1.hour))
          fiber <- fx.store.put(key("i/u"), Pdf, body).value.start
          _     <- started.await
          _     <- fiber.cancel
          stat  <- fx.store.stat(key("i/u")).ok
          files <- fx.files
        yield
          assert(stat.isEmpty)
          assert(files.isEmpty)
      }

      "copy keeps the type; move retypes and removes the source" in {
        val data = pdfBytes(70_000)
        for
          fx     <- fresh
          staged <- fx.store.put(key("staging/u1"), MediaType.OctetStream, chunked(data, 7_000)).ok
          copied <- fx.store.copy(key("staging/u1"), key("copies/u1")).ok
          moved  <- fx.store.move(key("staging/u1"), key("final/u1.pdf"), Pdf).ok
          gone   <- fx.store.stat(key("staging/u1")).ok
          copyS  <- fx.store.stat(key("copies/u1")).ok
          finalS <- fx.store.stat(key("final/u1.pdf")).ok
          back   <- fx.store.open(key("final/u1.pdf")).ok.flatMap(c => BlobStorage.collect(c.get.body).ok)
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
          copy  <- fx.store.copy(key("nope"), key("x")).value
          move  <- fx.store.move(key("nope"), key("x"), Pdf).value
          _     <- fx.store.put(key("d/1"), Pdf, chunked(pdfBytes(1_000), 100)).ok
          _     <- fx.store.delete(key("d/1")).ok
          _     <- fx.store.delete(key("d/1")).ok
          _     <- fx.store.delete(key("never/existed")).ok
          stat  <- fx.store.stat(key("d/1")).ok
          files <- fx.files
        yield
          assert(copy == Left(BlobError.NotFound(key("nope"))))
          assert(move == Left(BlobError.NotFound(key("nope"))))
          assert(stat.isEmpty)
          assert(files.isEmpty)
      }

      "ContentIngest piped into put stores verified bytes and commits nothing it rejects mid-stream" in {
        val rules = ContentRules(Set(FileFormat.Pdf), maxSize = 64.kib)
        val ok    = pdfBytes(40_000)
        for
          fx       <- fresh
          accepted <- ContentIngest.verify(chunked(ok, 4_096), rules)(fx.store.put(key("in/ok"), Pdf, _)).ok
          rejected <- ContentIngest
            .verify(chunked(pdfBytes(200_000), 4_096), rules)(fx.store.put(key("in/big"), Pdf, _))
            .value
          stat  <- fx.store.stat(key("in/big")).ok
          files <- fx.files
        yield
          val (info, verified) = accepted
          assert(verified == VerifiedContent(FileFormat.Pdf, ByteSize.fromBytes(ok.length.toLong), Sha256.digest(ok)))
          assert(info.size == verified.size)
          assert(rejected == Left(BlobError.Rejected(ContentRejection.TooLarge(64.kib))))
          assert(stat.isEmpty)
          assert(!files.exists(_.startsWith("in/big")))
          assert(!files.exists(_.contains(".upload-")))
      }
    }
