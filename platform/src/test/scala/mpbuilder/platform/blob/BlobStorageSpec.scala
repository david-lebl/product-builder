package mpbuilder.platform
package blob

import zio.*
import mpbuilder.testkit.ZSpec
import mpbuilder.shared.*

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

object BlobStorageSpec extends ZSpec with BlobStorageContract:

  private def tempRoot: UIO[Path] = ZIO.succeed(Files.createTempDirectory("blobs-"))

  /** Every regular file under `root` (objects, sidecars and temp files alike). */
  private def filesUnder(root: Path): UIO[Chunk[String]] =
    ZIO.succeed {
      val walk = Files.walk(root)
      try
        Chunk.fromIterable(
          walk.iterator.asScala.filter(Files.isRegularFile(_)).map(root.relativize(_).toString).toSeq.sorted
        )
      finally walk.close()
    }

  private def local: UIO[BlobFixture] =
    tempRoot.map(root => BlobFixture(new LocalFileBlobStorage(root), filesUnder(root)))

  "BlobStorage adapters" - {
    blobStorageContract("in-memory (reference)", BlobStorage.inMemory.map(BlobFixture(_, ZIO.succeed(Chunk.empty))))
    blobStorageContract("LocalFileBlobStorage", local)

    "LocalFileBlobStorage" - {
      "reads back in 64 KiB spans and keeps the content type in a sidecar" in {
        for
          root <- tempRoot
          store = new LocalFileBlobStorage(root)
          _      <- store.put(key("a/b.pdf"), MediaType.Pdf, chunked(pdfBytes(150_000), 1_000))
          opened <- store.open(key("a/b.pdf")).someOrFail(new AssertionError("missing"))
          spans  <- opened.body.chunks.runCollect
          files  <- filesUnder(root)
        yield
          assert(spans.map(_.size).toList == List(65_536, 65_536, 150_000 - 2 * 65_536))
          assert(files == Chunk("a/b.pdf", "a/b.pdf.meta"))
      }

      "rejects keys escaping the root" in {
        for
          root <- tempRoot
          store = new LocalFileBlobStorage(root.resolve("store"))
          put <- (
            store.put(key("../escape"), MediaType.OctetStream, BlobStorage.streamOf(Array[Byte](1)))
          ).either
          stat  <- (store.stat(key("a/../../b"))).either
          copy  <- (store.copy(key("../x"), key("y"))).either
          files <- filesUnder(root)
        yield
          assert(put == Left(BlobError.InvalidKey("../escape")))
          assert(stat == Left(BlobError.InvalidKey("a/../../b")))
          assert(copy == Left(BlobError.InvalidKey("../x")))
          assert(files.isEmpty)
      }
    }
  }
