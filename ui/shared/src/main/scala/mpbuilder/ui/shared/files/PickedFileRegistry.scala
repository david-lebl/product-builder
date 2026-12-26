package mpbuilder.ui.shared.files

import cats.effect.IO
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.shared.ByteSize
import mpbuilder.ui.ports.*
import org.scalajs.dom

import java.util.concurrent.atomic.AtomicLong
import scala.collection.mutable
import scala.scalajs.js
import scala.scalajs.js.typedarray.{ArrayBuffer, Int8Array}

/** The `dom.File`s the user picked, behind the [[PickedFileHandle]]s the DOM-free UI carries, plus their local
  * preview object URLs. Each drop zone keeps only its latest file: picking another one in the same zone releases the
  * previous file and revokes its preview URL.
  */
object PickedFileRegistry:

  private final case class Picked(handle: PickedFileHandle, file: dom.File, previewUrl: String)

  private val nextId = new AtomicLong(0L)
  private val byZone = mutable.HashMap.empty[String, Picked]

  /** Describes `file`, picked in drop zone `zoneId`, for an [[UploadZone]]: a `blob:` preview URL and, for an image,
    * its pixel size. The bytes stay in the file until the [[slicer]] reads them while uploading.
    */
  def describe(zoneId: String, file: dom.File): IO[BrowserPickedFile] =
    for
      mime                 <- IO.pure(mediaType(file))
      (handle, previewUrl) <- IO(register(zoneId, file))
      pixels               <- if mime.startsWith("image/") then pixelSize(previewUrl) else IO.none
    yield BrowserPickedFile(
      fileName = file.name,
      size = ByteSize.fromBytes(file.size.toLong),
      mediaTypeHint = Some(mime),
      pixels = pixels,
      localPreviewUrl = Some(previewUrl),
      source = UploadSource.Picked(handle)
    )

  private def mediaType(file: dom.File): String =
    Option(file.`type`).map(_.trim).filter(_.nonEmpty).getOrElse {
      file.name.toLowerCase.split('.').last match
        case "pdf"          => "application/pdf"
        case "png"          => "image/png"
        case "jpg" | "jpeg" => "image/jpeg"
        case "svg"          => "image/svg+xml"
        case "tif" | "tiff" => "image/tiff"
        case _              => "application/octet-stream"
    }

  /** `None` for an image the browser cannot show. */
  private def pixelSize(url: String): IO[Option[PixelSize]] = IO.async_ { done =>
    val probe = new dom.Image()
    probe.onload = _ =>
      done(
        Right(
          Option.when(probe.naturalWidth > 0 && probe.naturalHeight > 0)(
            PixelSize(probe.naturalWidth, probe.naturalHeight)
          )
        )
      )
    probe.addEventListener("error", (_: dom.Event) => done(Right(None)))
    probe.src = url
  }

  /** Registers `file` as `zoneId`'s current file; returns its handle and a `blob:` preview URL. */
  private def register(zoneId: String, file: dom.File): (PickedFileHandle, String) =
    byZone.get(zoneId).foreach(prev => dom.URL.revokeObjectURL(prev.previewUrl))
    val picked = Picked(PickedFileHandle(nextId.incrementAndGet()), file, dom.URL.createObjectURL(file))
    byZone.update(zoneId, picked)
    (picked.handle, picked.previewUrl)

  private def lookup(handle: PickedFileHandle): Option[dom.File] =
    byZone.valuesIterator.find(_.handle == handle).map(_.file)

  /** Reads picked files range by range with `File.slice(…).arrayBuffer()` — never the whole file at once. */
  val slicer: FileSlicer = FileSlicer { (handle, offset, length) =>
    lookup(handle) match
      case None       => EitherT.leftT[IO, Array[Byte]](UploadIssue.Unreadable)
      case Some(file) =>
        EitherT(
          IO.fromPromise(IO {
            file
              .slice(offset.toDouble, (offset + length).toDouble)
              .asInstanceOf[js.Dynamic]
              .arrayBuffer()
              .asInstanceOf[js.Promise[ArrayBuffer]]
          }).map(buffer => new Int8Array(buffer).toArray)
            .attempt
            .map(_.leftMap(_ => UploadIssue.Unreadable))
        )
  }
