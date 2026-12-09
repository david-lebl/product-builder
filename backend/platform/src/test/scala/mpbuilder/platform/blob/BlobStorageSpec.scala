package mpbuilder.platform
package blob

import kyo.*
import kyo.test.*
import mpbuilder.shared.*

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

class BlobStorageSpec extends Test[Any] with BlobStorageContract:

  private def tempRoot(using Frame): Path < Sync = Sync.defer(Files.createTempDirectory("blobs-"))

  /** Every regular file under `root` (objects, sidecars and temp files alike). */
  private def filesUnder(root: Path)(using Frame): Chunk[String] < Sync =
    Sync.defer {
      val walk = Files.walk(root)
      try Chunk.from(walk.iterator.asScala.filter(Files.isRegularFile(_)).map(root.relativize(_).toString).toSeq.sorted)
      finally walk.close()
    }

  private def local(using Frame): BlobFixture < Sync =
    tempRoot.map(root => BlobFixture(new LocalFileBlobStorage(root), filesUnder(root)))

  "BlobStorage adapters" - {
    blobStorageContract("in-memory (reference)", BlobStorage.inMemory.map(BlobFixture(_, Chunk.empty)))
    blobStorageContract("LocalFileBlobStorage", local)

    "LocalFileBlobStorage" - {
      "reads back in 64 KiB spans and keeps the content type in a sidecar" in {
        for
          root <- tempRoot
          store = new LocalFileBlobStorage(root)
          _      <- store.put(key("a/b.pdf"), MediaType.Pdf, chunked(pdfBytes(150_000), 1_000))
          opened <- store.open(key("a/b.pdf")).someOrFail(new AssertionError("missing"))
          spans  <- opened.body.run
          files  <- filesUnder(root)
        yield
          assert(spans.map(_.size).toList == List(65_536, 65_536, 150_000 - 2 * 65_536))
          assert(files == Chunk("a/b.pdf", "a/b.pdf.meta"))
      }

      "rejects keys escaping the root" in {
        for
          root <- tempRoot
          store = new LocalFileBlobStorage(root.resolve("store"))
          put <- Abort.run[BlobError](
            store.put(key("../escape"), MediaType.OctetStream, BlobStorage.streamOf(Array[Byte](1)))
          )
          stat  <- Abort.run[BlobError](store.stat(key("a/../../b")))
          copy  <- Abort.run[BlobError](store.copy(key("../x"), key("y")))
          files <- filesUnder(root)
        yield
          assert(put == Result.fail(BlobError.InvalidKey("../escape")))
          assert(stat == Result.fail(BlobError.InvalidKey("a/../../b")))
          assert(copy == Result.fail(BlobError.InvalidKey("../x")))
          assert(files.isEmpty)
      }
    }
  }
