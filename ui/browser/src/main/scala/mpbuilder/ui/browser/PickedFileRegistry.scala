package mpbuilder.ui.browser

import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.ports.*
import mpbuilder.ui.shared.files.*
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

  /** Registers `file` as `zoneId`'s current file; returns its handle and a `blob:` preview URL. */
  def register(zoneId: String, file: dom.File): (PickedFileHandle, String) =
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
