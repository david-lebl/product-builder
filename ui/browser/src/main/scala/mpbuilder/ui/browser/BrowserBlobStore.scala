package mpbuilder.ui.browser

import mpbuilder.shared.*
import mpbuilder.ui.shared.files.BlobLinks
import org.scalajs.dom
import zio.{Chunk, IO, UIO, ZIO}
import zio.stream.ZStream

import scala.collection.mutable
import scala.scalajs.js
import scala.scalajs.js.typedarray.*

/** The static demo's [[BlobStorage]]: objects live in the page as JS `Blob`s, each with an object URL, so the same
  * store also answers [[BlobLinks]] (`blob:` URLs for thumbnails, previews and downloads). Everything is gone on
  * reload, like the rest of the in-memory demo. Replacing, moving or deleting an object revokes its old URL.
  */
final class BrowserBlobStore private () extends BlobStorage with BlobLinks:
  import BrowserBlobStore.Entry

  private val entries = mutable.HashMap.empty[BlobKey, Entry]

  override def url(key: BlobKey): Option[String] = entries.get(key).map(_.url)

  override def put(key: BlobKey, contentType: MediaType, body: ByteStream): IO[BlobError, BlobInfo] =
    body.runCollect.map { bytes =>
      val part = bytes.toArray.toTypedArray.asInstanceOf[dom.BlobPart]
      val info = BlobInfo(key, contentType, ByteSize.fromBytes(bytes.size.toLong))
      store(info, new dom.Blob(js.Array(part), blobOptions(contentType)))
      info
    }

  override def stat(key: BlobKey): IO[BlobError, Option[BlobInfo]] =
    ZIO.succeed(entries.get(key).map(_.info))

  override def open(key: BlobKey): IO[BlobError, Option[BlobContent]] =
    ZIO.succeed(entries.get(key).map(e => BlobContent(e.info, read(e.blob))))

  override def copy(from: BlobKey, to: BlobKey): IO[BlobError, BlobInfo] =
    transfer(from, to, keepSource = true, contentType = None)

  override def move(from: BlobKey, to: BlobKey, contentType: MediaType): IO[BlobError, BlobInfo] =
    transfer(from, to, keepSource = false, contentType = Some(contentType))

  override def delete(key: BlobKey): IO[BlobError, Unit] =
    ZIO.succeed(entries.remove(key).foreach(e => dom.URL.revokeObjectURL(e.url)))

  private def transfer(
      from: BlobKey,
      to: BlobKey,
      keepSource: Boolean,
      contentType: Option[MediaType]
  ): IO[BlobError, BlobInfo] =
    ZIO.succeed(entries.get(from)).someOrFail(BlobError.NotFound(from)).map { e =>
      val ct   = contentType.getOrElse(e.info.contentType)
      val info = BlobInfo(to, ct, e.info.size)
      // `slice` re-types the same bytes without copying them.
      store(info, e.blob.slice(0, e.blob.size, ct.value))
      if !keepSource then entries.remove(from).foreach(old => dom.URL.revokeObjectURL(old.url))
      info
    }

  private def store(info: BlobInfo, blob: dom.Blob): Unit =
    entries
      .put(info.key, Entry(info, blob, dom.URL.createObjectURL(blob)))
      .foreach(old => dom.URL.revokeObjectURL(old.url))

  private def blobOptions(contentType: MediaType): dom.BlobPropertyBag =
    js.Dynamic.literal(`type` = contentType.value).asInstanceOf[dom.BlobPropertyBag]

  /** The blob's bytes as a one-chunk stream, read when the stream runs. */
  private def read(blob: dom.Blob): ByteStream =
    ZStream
      .fromZIO(
        ZIO
          .fromPromiseJS(blob.asInstanceOf[js.Dynamic].arrayBuffer().asInstanceOf[js.Promise[ArrayBuffer]])
          .mapError(e => BlobError.StorageFailure(s"could not read a stored blob: $e"))
          .map(buffer => Chunk.fromArray(new Int8Array(buffer).toArray))
      )
      .flattenChunks

object BrowserBlobStore:
  private final case class Entry(info: BlobInfo, blob: dom.Blob, url: String)

  def init: UIO[BrowserBlobStore] = ZIO.succeed(new BrowserBlobStore())
