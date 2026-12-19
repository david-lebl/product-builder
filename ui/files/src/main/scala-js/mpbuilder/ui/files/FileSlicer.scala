package mpbuilder.ui.files

import scala.concurrent.Future

/** Reads byte ranges of an [[UploadSource]] — one upload part at a time, never the whole file at once. */
trait FileSlicer:
  /** The `length` bytes of `source` starting at `offset`; [[UploadIssue.Unreadable]] when they cannot be read. */
  def slice(source: UploadSource, offset: Long, length: Int): Future[Either[UploadIssue, Array[Byte]]]

object FileSlicer:

  /** Slices in-memory sources itself and reads picked files with `readPicked` (the browser glue's `File.slice`). */
  def apply(
      readPicked: (PickedFileHandle, Long, Int) => Future[Either[UploadIssue, Array[Byte]]]
  ): FileSlicer =
    new FileSlicer:
      def slice(source: UploadSource, offset: Long, length: Int): Future[Either[UploadIssue, Array[Byte]]] =
        source match
          case UploadSource.InMemory(bytes) =>
            if offset < 0 || length < 0 || offset > bytes.size.toLong - length then
              Future.successful(Left(UploadIssue.Unreadable))
            else Future.successful(Right(bytes.slice(offset.toInt, offset.toInt + length).toArray))
          case UploadSource.Picked(handle) => readPicked(handle, offset, length)

  /** For hosts without picked files (tests): only in-memory sources are readable. */
  val inMemory: FileSlicer = apply((_, _, _) => Future.successful(Left(UploadIssue.Unreadable)))
