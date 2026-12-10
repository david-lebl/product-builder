package mpbuilder.ui.shared.files

import kyo.*
import mpbuilder.ui.shared.KyoOps.*
import mpbuilder.shared.ByteSize
import mpbuilder.shared.NonEmptyString

/** Opaque reference to a file the browser glue holds on to (a `dom.File` registered when the user picked it), so
  * the DOM-free UI can carry it around and the [[FileSlicer]] can later read its bytes range by range.
  */
opaque type PickedFileHandle = Long
object PickedFileHandle:
  def apply(raw: Long): PickedFileHandle = raw

  extension (h: PickedFileHandle) def value: Long = h

  given CanEqual[PickedFileHandle, PickedFileHandle] = CanEqual.derived

/** Where the bytes of a file to upload come from. */
enum UploadSource derives CanEqual:
  /** Bytes already in memory (demo files, Design Studio proofs, tests). */
  case InMemory(bytes: Span[Byte])

  /** A file the user picked in the browser; its bytes are only read part by part while uploading. */
  case Picked(handle: PickedFileHandle)

/** Pixel dimensions of a picked raster image (used to infer its print resolution). */
final case class PixelSize(width: Int, height: Int) derives CanEqual

/** A file the user picked (drag & drop, file picker, demo preset) — a description plus a [[UploadSource]], never its
  * bytes as a whole or a `data:` URL.
  *
  * @param size
  *   exact size, announced to the server before any byte is sent
  * @param mediaTypeHint
  *   the browser's guess (display & spec inference only; the server detects the real format from the content)
  * @param localPreviewUrl
  *   a browser-local URL (`blob:`) showing the file instantly while it uploads
  */
final case class BrowserPickedFile(
    fileName: String,
    size: ByteSize,
    mediaTypeHint: Option[String],
    pixels: Option[PixelSize],
    localPreviewUrl: Option[String],
    source: UploadSource
) derives CanEqual:
  def isImage: Boolean = mediaTypeHint.exists(_.startsWith("image/"))

  /** The name announced when uploading the file (`"upload"` for a nameless one). */
  def uploadName: NonEmptyString = NonEmptyString(fileName).toOption.getOrElse(BrowserPickedFile.Unnamed)

object BrowserPickedFile:
  /** The name announced for a file without one (built through the validating constructor, once). */
  private val Unnamed: NonEmptyString =
    NonEmptyString("upload").fold(errors => throw new IllegalStateException(errors.head), identity)

  /** A file whose bytes are already in memory. */
  def inMemory(fileName: String, bytes: Array[Byte], mediaTypeHint: Option[String] = None): BrowserPickedFile =
    BrowserPickedFile(
      fileName = fileName,
      size = ByteSize.fromBytes(bytes.length.toLong),
      mediaTypeHint = mediaTypeHint,
      pixels = None,
      localPreviewUrl = None,
      source = UploadSource.InMemory(Span.from(bytes))
    )

/** Reads byte ranges of an [[UploadSource]] — one upload part at a time, never the whole file at once. */
trait FileSlicer:
  /** The `length` bytes of `source` starting at `offset`; [[UploadIssue.Unreadable]] when they cannot be read. */
  def slice(source: UploadSource, offset: Long, length: Int)(using Frame): Span[Byte] < (Async & Abort[UploadIssue])

object FileSlicer:

  /** Slices in-memory sources itself and reads picked files with `readPicked` (the browser glue's `File.slice`). */
  def apply(
      readPicked: (PickedFileHandle, Long, Int) => Span[Byte] < (Async & Abort[UploadIssue])
  ): FileSlicer =
    new FileSlicer:
      def slice(source: UploadSource, offset: Long, length: Int)(using
          Frame
      ): Span[Byte] < (Async & Abort[UploadIssue]) =
        source match
          case UploadSource.InMemory(bytes) =>
            if offset < 0 || length < 0 || offset + length > bytes.size then Abort.fail(UploadIssue.Unreadable)
            else bytes.slice(offset.toInt, offset.toInt + length)
          case UploadSource.Picked(handle) => readPicked(handle, offset, length)

  /** For hosts without picked files (JVM, tests): only in-memory sources are readable. */
  val inMemory: FileSlicer = apply((_, _, _) => Abort.fail(UploadIssue.Unreadable))
