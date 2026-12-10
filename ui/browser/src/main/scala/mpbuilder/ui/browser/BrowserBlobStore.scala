package mpbuilder.ui.browser

import kyo.*
import mpbuilder.shared.*
import mpbuilder.ui.shared.files.BlobLinks
import org.scalajs.dom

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

  override def put(key: BlobKey, contentType: MediaType, body: ByteStream)(using
      Frame
  ): BlobInfo < (Async & Abort[BlobError]) =
    body.run.map { spans =>
      Sync.defer {
        val parts = js.Array(spans.toSeq.map(span => span.toArrayUnsafe.toTypedArray.asInstanceOf[dom.BlobPart])*)
        val size  = spans.foldLeft(0L)(_ + _.size)
        val info  = BlobInfo(key, contentType, ByteSize.fromBytes(size))
        store(info, new dom.Blob(parts, blobOptions(contentType)))
        info
      }
    }

  override def stat(key: BlobKey)(using Frame): Option[BlobInfo] < (Async & Abort[BlobError]) =
    Sync.defer(entries.get(key).map(_.info))

  override def open(key: BlobKey)(using Frame): Option[BlobContent] < (Async & Abort[BlobError]) =
    Sync.defer(entries.get(key).map(e => BlobContent(e.info, read(e.blob))))

  override def copy(from: BlobKey, to: BlobKey)(using Frame): BlobInfo < (Async & Abort[BlobError]) =
    transfer(from, to, keepSource = true, contentType = None)

  override def move(from: BlobKey, to: BlobKey, contentType: MediaType)(using
      Frame
  ): BlobInfo < (Async & Abort[BlobError]) =
    transfer(from, to, keepSource = false, contentType = Some(contentType))

  override def delete(key: BlobKey)(using Frame): Unit < (Async & Abort[BlobError]) =
    Sync.defer(entries.remove(key).foreach(e => dom.URL.revokeObjectURL(e.url)))

  private def transfer(from: BlobKey, to: BlobKey, keepSource: Boolean, contentType: Option[MediaType])(using
      Frame
  ): BlobInfo < (Async & Abort[BlobError]) =
    Sync.defer(entries.get(from)).someOrFail(BlobError.NotFound(from)).map { e =>
      Sync.defer {
        val ct   = contentType.getOrElse(e.info.contentType)
        val info = BlobInfo(to, ct, e.info.size)
        // `slice` re-types the same bytes without copying them.
        store(info, e.blob.slice(0, e.blob.size, ct.value))
        if !keepSource then entries.remove(from).foreach(old => dom.URL.revokeObjectURL(old.url))
        info
      }
    }

  private def store(info: BlobInfo, blob: dom.Blob): Unit =
    entries
      .put(info.key, Entry(info, blob, dom.URL.createObjectURL(blob)))
      .foreach(old => dom.URL.revokeObjectURL(old.url))

  private def blobOptions(contentType: MediaType): dom.BlobPropertyBag =
    js.Dynamic.literal(`type` = contentType.value).asInstanceOf[dom.BlobPropertyBag]

  /** The blob's bytes as a one-chunk stream, read when the stream runs. */
  private def read(blob: dom.Blob)(using Frame): ByteStream =
    Stream[Span[Byte], Async & Abort[BlobError]](
      Async
        .fromFuture(blob.asInstanceOf[js.Dynamic].arrayBuffer().asInstanceOf[js.Promise[ArrayBuffer]].toFuture)
        .mapAbort(e => BlobError.StorageFailure(s"could not read a stored blob: $e"))
        .map(buffer => Emit.value(Chunk(Span.fromUnsafe(new Int8Array(buffer).toArray))))
    )

object BrowserBlobStore:
  private final case class Entry(info: BlobInfo, blob: dom.Blob, url: String)

  def init(using Frame): BrowserBlobStore < Sync = Sync.defer(new BrowserBlobStore())
