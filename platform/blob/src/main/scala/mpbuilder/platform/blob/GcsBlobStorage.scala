package mpbuilder.platform
package blob

import kyo.*
import mpbuilder.shared.*

import java.nio.file.Path

/** Configuration for [[GcsBlobStorage]]. */
final case class GcsBlobConfig(
    bucket: String,
    projectId: Option[String] = None,
    keyPrefix: Option[String] = None,
    credentialsFile: Option[Path] = None,
    credentialsJson: Option[String] = None,
    endpoint: Option[String] = None
):
  override def toString: String =
    s"GcsBlobConfig(bucket=$bucket, projectId=${projectId.getOrElse("-")}, prefix=${keyPrefix.getOrElse("-")}, " +
      s"credentialsFile=${credentialsFile.fold("-")(_.toString)}, " +
      s"credentialsJson=${credentialsJson.fold("-")(_ => "***")}, " +
      s"endpoint=${endpoint.getOrElse("-")})"

/** Stubbed GCS [[BlobStorage]] adapter on Scala Native. Use `LocalFileBlobStorage` (`BLOB_STORAGE=file`). */
object GcsBlobStorage:

  val UploadChunkSize: Int = 8 * 1024 * 1024

  def make(config: GcsBlobConfig)(using Frame): BlobStorage < (Sync & Scope & Abort[BlobError]) =
    Abort.fail(
      BlobError.StorageFailure(
        s"GcsBlobStorage is stubbed on Scala Native (bucket=${config.bucket}); use BLOB_STORAGE=file"
      )
    )
