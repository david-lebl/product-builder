package mpbuilder.ui.files

/** Reads byte ranges of an [[UploadSource]] — one upload part at a time, never the whole file at once. */
trait FileSlicer:
  /** The `length` bytes of `source` starting at `offset`; [[UploadIssue.Unreadable]] when they cannot be read. */
  def slice(source: UploadSource, offset: Long, length: Int): Either[UploadIssue, Array[Byte]]

object FileSlicer:

  /** Slices in-memory sources itself and reads picked files with `readPicked`. */
  def apply(
      readPicked: (PickedFileHandle, Long, Int) => Either[UploadIssue, Array[Byte]]
  ): FileSlicer =
    new FileSlicer:
      def slice(source: UploadSource, offset: Long, length: Int): Either[UploadIssue, Array[Byte]] =
        source match
          case UploadSource.InMemory(bytes) =>
            if offset < 0 || length < 0 || offset > bytes.size.toLong - length then Left(UploadIssue.Unreadable)
            else Right(bytes.slice(offset.toInt, offset.toInt + length).toArray)
          case UploadSource.Picked(handle) => readPicked(handle, offset, length)

  /** For hosts without picked files (JVM, tests): only in-memory sources are readable. */
  val inMemory: FileSlicer = apply((_, _, _) => Left(UploadIssue.Unreadable))
