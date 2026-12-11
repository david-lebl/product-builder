package mpbuilder.platform
package blob

import cats.effect.*
import mpbuilder.shared.*
import mpbuilder.testkit.*

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

class BlobStorageSpec extends CESpec with BlobStorageContract:

  private def tempRoot: IO[Path] = IO(Files.createTempDirectory("blobs-"))

  /** Every regular file under `root` (objects, sidecars and temp files alike). */
  private def filesUnder(root: Path): IO[List[String]] =
    IO {
      val walk = Files.walk(root)
      try walk.iterator.asScala.filter(Files.isRegularFile(_)).map(root.relativize(_).toString).toList.sorted
      finally walk.close()
    }

  private def local: IO[BlobFixture] =
    tempRoot.map(root => BlobFixture(new LocalFileBlobStorage(root), filesUnder(root)))

  "BlobStorage adapters" - {
    blobStorageContract("in-memory (reference)", BlobStorage.inMemory.map(BlobFixture(_, IO.pure(Nil))))
    blobStorageContract("LocalFileBlobStorage", local)

    "LocalFileBlobStorage" - {
      "reads back in 64 KiB chunks and keeps the content type in a sidecar" in {
        for
          root <- tempRoot
          store = new LocalFileBlobStorage(root)
          _      <- store.put(key("a/b.pdf"), MediaType.Pdf, chunked(pdfBytes(150_000), 1_000)).ok
          opened <- store.open(key("a/b.pdf")).ok.map(_.getOrElse(fail("missing")))
          chunks <- opened.body.chunks.compile.toList
          files  <- filesUnder(root)
        yield
          assert(chunks.map(_.size) == List(65_536, 65_536, 150_000 - 2 * 65_536))
          assert(files == List("a/b.pdf", "a/b.pdf.meta"))
      }

      "rejects keys escaping the root" in {
        for
          root <- tempRoot
          store = new LocalFileBlobStorage(root.resolve("store"))
          put   <- store.put(key("../escape"), MediaType.OctetStream, BlobStorage.streamOf(Array[Byte](1))).value
          stat  <- store.stat(key("a/../../b")).value
          copy  <- store.copy(key("../x"), key("y")).value
          files <- filesUnder(root)
        yield
          assert(put == Left(BlobError.InvalidKey("../escape")))
          assert(stat == Left(BlobError.InvalidKey("a/../../b")))
          assert(copy == Left(BlobError.InvalidKey("../x")))
          assert(files.isEmpty)
      }
    }
  }
