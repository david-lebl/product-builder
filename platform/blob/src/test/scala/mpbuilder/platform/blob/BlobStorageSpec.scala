package mpbuilder.platform
package blob

import mpbuilder.shared.*
import mpbuilder.testkit.*

import java.io.{ByteArrayInputStream, IOException}
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.Try

class BlobStorageSpec extends OxSpec with BlobStorageContract:

  private def tempRoot: Path = Files.createTempDirectory("blobs-")

  /** Every regular file under `root` (objects, sidecars and temp files alike). */
  private def filesUnder(root: Path): Vector[String] =
    val walk = Files.walk(root)
    try walk.iterator.asScala.filter(Files.isRegularFile(_)).map(root.relativize(_).toString).toVector.sorted
    finally walk.close()

  private def local: BlobFixture =
    val root = tempRoot
    BlobFixture(new LocalFileBlobStorage(root), () => filesUnder(root))

  "BlobStorage adapters" - {
    blobStorageContract("in-memory (reference)", BlobFixture(BlobStorage.inMemory(), () => Vector.empty))
    blobStorageContract("LocalFileBlobStorage", local)

    "LocalFileBlobStorage" - {
      "reads back in 64 KiB spans and keeps the content type in a sidecar" in {
        either[BlobError, Unit] {
          val root   = tempRoot
          val store  = new LocalFileBlobStorage(root)
          val _      = store.put(key("a/b.pdf"), MediaType.Pdf, chunked(pdfBytes(150_000), 1_000)).ok
          val opened = store.open(key("a/b.pdf")).ok.getOrElse(throw new AssertionError("missing"))
          val spans  = opened.body.fold(Vector.empty[Int])((acc, c) => Right(acc :+ c.length)).ok
          val files  = filesUnder(root)
          assert(spans.toList == List(65_536, 65_536, 150_000 - 2 * 65_536))
          assert(files == Vector("a/b.pdf", "a/b.pdf.meta"))
        }
      }

      "rejects keys escaping the root" in {
        val root  = tempRoot
        val store = new LocalFileBlobStorage(root.resolve("store"))
        val put   = store.put(key("../escape"), MediaType.OctetStream, BlobStorage.streamOf(Array[Byte](1)))
        val stat  = store.stat(key("a/../../b"))
        val copy  = store.copy(key("../x"), key("y"))
        val files = filesUnder(root)
        assert(put == Left(BlobError.InvalidKey("../escape")))
        assert(stat == Left(BlobError.InvalidKey("a/../../b")))
        assert(copy == Left(BlobError.InvalidKey("../x")))
        assert(files.isEmpty)
      }
    }

    "ByteChannels" - {
      "round-trips InputStream <-> ByteStream and surfaces stream errors as IOException" in {
        val data   = pdfBytes(140_000)
        val stream = ByteChannels.fromInputStream(new ByteArrayInputStream(data))
        val in     = autoClose(ByteChannels.toInputStream(stream))
        assert(in.readAllBytes().sameElements(data))

        val failing = ByteChannels.toInputStream(ByteStream.fail(BlobError.StorageFailure("boom")))
        val err     = Try(failing.readAllBytes()).failed.toOption
        assert(err.exists(e => e.isInstanceOf[IOException] && e.getMessage.contains("boom")))
      }
    }
  }
