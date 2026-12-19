package mpbuilder.platform
package blob

import mpbuilder.shared.*
import mpbuilder.testkit.*
import ox.{forkCancellable, unsupervised}

import java.util.concurrent.CountDownLatch
import scala.util.Try

/** A store under test plus, for adapters with a physical footprint, every file it currently holds (relative paths),
  * so the contract can prove failed writes leave neither objects nor temp files behind.
  */
final case class BlobFixture(store: BlobStorage, files: () => Vector[String])

/** The [[BlobStorage]] port semantics every adapter must satisfy (reference: `BlobStorage.inMemory`). */
trait BlobStorageContract:
  self: OxSpec =>

  protected def key(raw: String): BlobKey = BlobKey.unsafe(raw)

  /** Deterministic bytes starting with a PDF header (so `ContentIngest` detects them as PDF). */
  protected def pdfBytes(size: Int): Array[Byte] =
    val head = "%PDF-1.7\n".getBytes("US-ASCII")
    head ++ Array.tabulate(size - head.length)(i => (i * 31 + 7).toByte)

  /** `bytes` as a stream of `size`-byte spans. */
  protected def chunked(bytes: Array[Byte], size: Int): ByteStream =
    ByteStream.fromChunks(bytes.grouped(size).toSeq)

  private val Pdf = MediaType.Pdf

  protected def blobStorageContract(label: String, fresh: => BlobFixture): Unit =
    label - {
      "put, stat and open round-trip a multi-span body larger than one read chunk" in {
        val data = pdfBytes(200_000)
        either[BlobError, Unit] {
          val fx     = fresh
          val info   = fx.store.put(key("orders/ord-1/art.pdf"), Pdf, chunked(data, 10_000)).ok
          val stat   = fx.store.stat(key("orders/ord-1/art.pdf")).ok
          val opened = fx.store.open(key("orders/ord-1/art.pdf")).ok.getOrElse(throw new AssertionError("missing"))
          val back   = BlobStorage.collect(opened.body).ok
          val again  = BlobStorage.collect(opened.body).ok
          assert(info == BlobInfo(key("orders/ord-1/art.pdf"), Pdf, ByteSize.fromBytes(data.length.toLong)))
          assert(stat.contains(info))
          assert(opened.info == info)
          assert(back.sameElements(data))
          assert(again.sameElements(data), "the body can be run again")
        }
      }

      "put replaces an existing object; missing objects stat and open as None" in {
        either[BlobError, Unit] {
          val fx     = fresh
          val _      = fx.store.put(key("a/b"), Pdf, chunked(pdfBytes(5_000), 1_000)).ok
          val info   = fx.store.put(key("a/b"), MediaType.OctetStream, BlobStorage.streamOf(Array[Byte](1, 2, 3))).ok
          val opened = fx.store.open(key("a/b")).ok.getOrElse(throw new AssertionError("missing"))
          val back   = BlobStorage.collect(opened.body).ok
          val stat   = fx.store.stat(key("a/missing")).ok
          val open   = fx.store.open(key("a/missing")).ok
          assert(info == BlobInfo(key("a/b"), MediaType.OctetStream, ByteSize.fromBytes(3)))
          assert(back.sameElements(Array[Byte](1, 2, 3)))
          assert(stat.isEmpty)
          assert(open.isEmpty)
        }
      }

      "a body failing mid-stream propagates its own error and leaves nothing behind" in {
        val rejection = BlobError.Rejected(ContentRejection.TooLarge(1.kib))
        val failing   = chunked(pdfBytes(150_000), 10_000) ++ ByteStream.fail(rejection)
        either[BlobError, Unit] {
          val fx       = fresh
          val _        = fx.store.put(key("keep/x"), Pdf, chunked(pdfBytes(2_000), 500)).ok
          val before   = fx.files()
          val fresh1   = fx.store.put(key("new/y"), Pdf, failing)
          val replace  = fx.store.put(key("keep/x"), MediaType.OctetStream, failing)
          val newStat  = fx.store.stat(key("new/y")).ok
          val keepStat = fx.store.stat(key("keep/x")).ok
          val after    = fx.files()
          assert(fresh1 == Left(rejection))
          assert(replace == Left(rejection))
          assert(newStat.isEmpty)
          assert(keepStat.map(_.contentType).contains(Pdf), "a failed replace keeps the previous object")
          assert(after == before)
        }
      }

      "a body that panics leaves nothing behind" in {
        val boom     = new RuntimeException("boom")
        val panicing = chunked(pdfBytes(100_000), 10_000) ++ new ByteStream(() => throw boom)
        val fx       = fresh
        val res      = Try(fx.store.put(key("p/z"), Pdf, panicing))
        val stat     = fx.store.stat(key("p/z")).orDieAny
        val files    = fx.files()
        assert(res.failed.toOption.contains(boom))
        assert(stat.isEmpty)
        assert(files.isEmpty)
      }

      "an interrupted upload leaves nothing behind" in {
        val fx      = fresh
        val started = new CountDownLatch(1)
        val body    = chunked(pdfBytes(100_000), 10_000) ++ new ByteStream(() =>
          started.countDown()
          new CountDownLatch(1).await()
          Right(new ByteStream.Reader { def next(): Either[BlobError, Option[Array[Byte]]] = Right(None) })
        )
        unsupervised {
          val fiber = forkCancellable(fx.store.put(key("i/u"), Pdf, body))
          started.await()
          val _ = fiber.cancel()
        }
        val stat  = fx.store.stat(key("i/u")).orDieAny
        val files = fx.files()
        assert(stat.isEmpty)
        assert(files.isEmpty)
      }

      "copy keeps the type; move retypes and removes the source" in {
        val data = pdfBytes(70_000)
        either[BlobError, Unit] {
          val fx     = fresh
          val staged = fx.store.put(key("staging/u1"), MediaType.OctetStream, chunked(data, 7_000)).ok
          val copied = fx.store.copy(key("staging/u1"), key("copies/u1")).ok
          val moved  = fx.store.move(key("staging/u1"), key("final/u1.pdf"), Pdf).ok
          val gone   = fx.store.stat(key("staging/u1")).ok
          val copyS  = fx.store.stat(key("copies/u1")).ok
          val finalS = fx.store.stat(key("final/u1.pdf")).ok
          val opened = fx.store.open(key("final/u1.pdf")).ok.getOrElse(throw new AssertionError("missing"))
          val back   = BlobStorage.collect(opened.body).ok
          assert(copied == staged.copy(key = key("copies/u1")))
          assert(copyS.contains(copied))
          assert(moved == BlobInfo(key("final/u1.pdf"), Pdf, staged.size))
          assert(finalS.contains(moved))
          assert(gone.isEmpty)
          assert(back.sameElements(data))
        }
      }

      "copy and move of a missing source fail with NotFound; delete is idempotent" in {
        either[BlobError, Unit] {
          val fx   = fresh
          val copy = fx.store.copy(key("nope"), key("x"))
          val move = fx.store.move(key("nope"), key("x"), Pdf)
          val _    = fx.store.put(key("d/1"), Pdf, chunked(pdfBytes(1_000), 100)).ok
          fx.store.delete(key("d/1")).ok
          fx.store.delete(key("d/1")).ok
          fx.store.delete(key("never/existed")).ok
          val stat  = fx.store.stat(key("d/1")).ok
          val files = fx.files()
          assert(copy == Left(BlobError.NotFound(key("nope"))))
          assert(move == Left(BlobError.NotFound(key("nope"))))
          assert(stat.isEmpty)
          assert(files.isEmpty)
        }
      }

      "ContentIngest piped into put stores verified bytes and commits nothing it rejects mid-stream" in {
        val rules = ContentRules(Set(FileFormat.Pdf), maxSize = 64.kib)
        val ok    = pdfBytes(40_000)
        either[BlobError, Unit] {
          val fx               = fresh
          val (info, verified) =
            ContentIngest.verify(chunked(ok, 4_096), rules)(fx.store.put(key("in/ok"), Pdf, _)).ok
          val rejected =
            ContentIngest.verify(chunked(pdfBytes(200_000), 4_096), rules)(fx.store.put(key("in/big"), Pdf, _))
          val stat  = fx.store.stat(key("in/big")).ok
          val files = fx.files()
          assert(verified == VerifiedContent(FileFormat.Pdf, ByteSize.fromBytes(ok.length.toLong), Sha256.digest(ok)))
          assert(info.size == verified.size)
          assert(rejected == Left(BlobError.Rejected(ContentRejection.TooLarge(64.kib))))
          assert(stat.isEmpty)
          assert(!files.exists(_.startsWith("in/big")))
          assert(!files.exists(_.contains(".upload-")))
        }
      }
    }
