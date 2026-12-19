package mpbuilder.ui.browser

import mpbuilder.shared.*
import mpbuilder.ui.files.BlobLinks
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

  override def put(key: BlobKey, contentType: MediaType, body: ByteStream): Either[BlobError, BlobInfo] =
    body.collect.map { bytes =>
      val part = bytes.toTypedArray.asInstanceOf[dom.BlobPart]
      val info = BlobInfo(key, contentType, ByteSize.fromBytes(bytes.length.toLong))
      store(info, bytes, new dom.Blob(js.Array(part), blobOptions(contentType)))
      info
    }

  override def stat(key: BlobKey): Either[BlobError, Option[BlobInfo]] =
    Right(entries.get(key).map(_.info))

  override def open(key: BlobKey): Either[BlobError, Option[BlobContent]] =
    Right(entries.get(key).map(e => BlobContent(e.info, ByteStream.fromBytes(e.bytes))))

  override def copy(from: BlobKey, to: BlobKey): Either[BlobError, BlobInfo] =
    transfer(from, to, keepSource = true, contentType = None)

  override def move(from: BlobKey, to: BlobKey, contentType: MediaType): Either[BlobError, BlobInfo] =
    transfer(from, to, keepSource = false, contentType = Some(contentType))

  override def delete(key: BlobKey): Either[BlobError, Unit] =
    entries.remove(key).foreach(e => dom.URL.revokeObjectURL(e.url))
    Right(())

  private def transfer(
      from: BlobKey,
      to: BlobKey,
      keepSource: Boolean,
      contentType: Option[MediaType]
  ): Either[BlobError, BlobInfo] =
    entries.get(from) match
      case None    => Left(BlobError.NotFound(from))
      case Some(e) =>
        val ct   = contentType.getOrElse(e.info.contentType)
        val info = BlobInfo(to, ct, e.info.size)
        // `slice` re-types the same bytes without copying them.
        store(info, e.bytes, e.blob.slice(0, e.blob.size, ct.value))
        if !keepSource then entries.remove(from).foreach(old => dom.URL.revokeObjectURL(old.url))
        Right(info)

  private def store(info: BlobInfo, bytes: Array[Byte], blob: dom.Blob): Unit =
    entries
      .put(info.key, Entry(info, bytes, blob, dom.URL.createObjectURL(blob)))
      .foreach(old => dom.URL.revokeObjectURL(old.url))

  private def blobOptions(contentType: MediaType): dom.BlobPropertyBag =
    js.Dynamic.literal(`type` = contentType.value).asInstanceOf[dom.BlobPropertyBag]

object BrowserBlobStore:
  private final case class Entry(info: BlobInfo, bytes: Array[Byte], blob: dom.Blob, url: String)

  def init(): BrowserBlobStore = new BrowserBlobStore()

  def make(): BrowserBlobStore = init()
