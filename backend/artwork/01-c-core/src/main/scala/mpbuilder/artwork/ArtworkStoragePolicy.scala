package mpbuilder.artwork

import mpbuilder.shared.FileFormat

enum Uploader:
  case Standard, B2b, Staff

/** Size, format, and revision policy enforced by [[ArtworkService]] on every upload. */
final case class ArtworkStoragePolicy(
    allowedOriginalFormats: Set[FileFormat] = FileFormat.values.toSet,
    allowedPreviewFormats: Set[FileFormat] = Set(FileFormat.Png, FileFormat.Jpeg, FileFormat.Webp, FileFormat.Svg),
    maxPreviewBytes: Long = 2L * 1024 * 1024,
    standardMaxFileBytes: Long = 50L * 1024 * 1024,
    standardMaxRevisions: Int = 10,
    b2bMaxFileBytes: Long = 100L * 1024 * 1024,
    b2bMaxRevisions: Int = 25
):

  def maxFileBytes(uploader: Uploader): Long = uploader match
    case Uploader.Standard => standardMaxFileBytes
    case Uploader.B2b      => b2bMaxFileBytes
    case Uploader.Staff    => maxAllowedFileBytes

  def maxRevisions(uploader: Uploader): Option[Int] = uploader match
    case Uploader.Standard => Some(standardMaxRevisions)
    case Uploader.B2b      => Some(b2bMaxRevisions)
    case Uploader.Staff    => None

  def maxAllowedFileBytes: Long = math.max(standardMaxFileBytes, b2bMaxFileBytes)

  /** Maximum HTTP request body derived from the largest allowed file + preview (base64 4/3 overhead + margin). */
  def maxHttpRequestBytes: Int =
    val rawMax    = maxAllowedFileBytes + maxPreviewBytes
    val base64Max = ((rawMax + 2L) / 3L) * 4L
    val margin    = 2L * 1024 * 1024
    math.min(Int.MaxValue.toLong, base64Max + margin).toInt

object ArtworkStoragePolicy:
  val default: ArtworkStoragePolicy = ArtworkStoragePolicy()
