package mpbuilder.platform
package blob

import com.google.auth.oauth2.GoogleCredentials
import com.google.cloud.NoCredentials
import com.google.cloud.storage.{BlobId, BlobInfo, Storage, StorageException, StorageOptions}
import kyo.*
import mpbuilder.shared.*

import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

/** Configuration for [[GcsBlobStorage]].
  *
  * Authentication precedence:
  *   1. `credentialsFile` — path to a Google Cloud service-account JSON key file
  *   2. `credentialsJson` — inline service-account JSON key content (redacted in `toString`)
  *   3. When `endpoint` is set and neither credential option is provided, [[NoCredentials]] is used (for local
  *      emulators such as `fake-gcs-server`).
  *   4. Otherwise Google Application Default Credentials (ADC: `GOOGLE_APPLICATION_CREDENTIALS`, Workload Identity,
  *      GCE metadata server, or `gcloud auth application-default login`).
  */
final case class GcsBlobConfig(
    bucket: String,
    projectId: Option[String] = None,
    keyPrefix: Option[String] = None,
    credentialsFile: Option[Path] = None,
    credentialsJson: Option[String] = None,
    endpoint: Option[String] = None,
):
  override def toString: String =
    s"GcsBlobConfig(bucket=$bucket, projectId=${projectId.getOrElse("-")}, prefix=${keyPrefix.getOrElse("-")}, " +
      s"credentialsFile=${credentialsFile.fold("-")(_.toString)}, " +
      s"credentialsJson=${credentialsJson.fold("-")(_ => "***")}, " +
      s"endpoint=${endpoint.getOrElse("-")})"

/** Google Cloud Storage `BlobStorage` adapter.
  *
  * Keys are validated by [[BlobStorage.validateKey]] and optionally stored under `keyPrefix` inside `bucket`.
  * The logical (unprefixed) key is preserved in [[StoredBlob.key]] and `publicUrl`.
  * SHA-256 checksums are persisted as custom object metadata (`sha256`) alongside the GCS object's `Content-Type`.
  */
final class GcsBlobStorage(
    storage: Storage,
    bucket: String,
    keyPrefix: Option[String] = None,
    publicBaseUrl: Option[String] = None,
    maxBytes: Long = BlobStorage.DefaultMaxBytes,
) extends BlobStorage:

  private val normalizedPrefix: Option[String] =
    keyPrefix.map(_.trim.stripPrefix("/").stripSuffix("/")).filter(_.nonEmpty)

  private def objectName(key: String): String =
    normalizedPrefix.fold(key)(p => s"$p/$key")

  private def publicUrlFor(key: String): Option[String] =
    publicBaseUrl.map(base => s"${base.stripSuffix("/")}/$key")

  /** Runs blocking GCS SDK I/O, mapping exceptions to [[BlobError.StorageFailure]]. */
  private def io[A](thunk: => A)(using Frame): A < (Sync & Abort[BlobError]) =
    Sync.defer(Abort.catching[Exception](thunk)).mapAbort(GcsBlobStorage.toBlobError)

  override def put(key: String, bytes: Chunk[Byte], mimeType: String)(using Frame): StoredBlob < (Async & Abort[BlobError]) =
    for
      k    <- BlobStorage.validateKey(key).orAbort
      _    <- Effects.failWhen(bytes.size.toLong > maxBytes)(BlobError.TooLarge(bytes.size.toLong, maxBytes))
      meta  = BlobStorage.describe(k, bytes, mimeType, publicUrlFor(k))
      _    <- io {
                  val blobId = BlobId.of(bucket, objectName(k))
                  val blobInfo = BlobInfo
                    .newBuilder(blobId)
                    .setContentType(meta.mimeType)
                    .setMetadata(Map(GcsBlobStorage.Sha256MetadataKey -> meta.checksumSha256).asJava)
                    .build()
                  storage.create(blobInfo, bytes.toArray)
                  ()
                }
    yield meta

  override def get(key: String)(using Frame): Option[BlobContent] < (Async & Abort[BlobError]) =
    BlobStorage.validateKey(key).orAbort.map { k =>
      io {
        try
          val blob = storage.get(BlobId.of(bucket, objectName(k)))
          if blob == null || !blob.exists() then None
          else
            val arr   = blob.getContent()
            val bytes = Chunk.from(arr)
            val mime  = Option(blob.getContentType).filter(_.nonEmpty).getOrElse("application/octet-stream")
            val sha = Option(blob.getMetadata)
              .flatMap(m => Option(m.get(GcsBlobStorage.Sha256MetadataKey)))
              .filter(_.nonEmpty)
              .getOrElse(Sha256.hex(arr))
            Some(BlobContent(StoredBlob(k, mime, bytes.size.toLong, sha, publicUrlFor(k)), bytes))
        catch
          case e: StorageException if e.getCode == 404 => None
      }
    }

  override def delete(key: String)(using Frame): Unit < (Async & Abort[BlobError]) =
    BlobStorage.validateKey(key).orAbort.map { k =>
      io {
        storage.delete(BlobId.of(bucket, objectName(k)))
        ()
      }
    }

object GcsBlobStorage:

  val Sha256MetadataKey: String = "sha256"

  /** Initializes a GCS [[Storage]] client from `config` and registers cleanup with the enclosing [[Scope]]. */
  def make(
      config: GcsBlobConfig,
      publicBaseUrl: Option[String] = None,
      maxBytes: Long = BlobStorage.DefaultMaxBytes,
  )(using Frame): GcsBlobStorage < (Sync & Scope & Abort[BlobError]) =
    for
      storage <- Sync.defer(Abort.catching[Exception](buildStorage(config))).mapAbort(toBlobError)
      _       <- Scope.ensure(Sync.defer(Abort.catching[Exception](storage.close())).unit.ignore)
    yield new GcsBlobStorage(storage, config.bucket, config.keyPrefix, publicBaseUrl, maxBytes)

  private def buildStorage(config: GcsBlobConfig): Storage =
    val builder = StorageOptions.newBuilder()
    config.endpoint.foreach(builder.setHost)
    config.projectId match
      case Some(pid)                          => builder.setProjectId(pid)
      case None if config.endpoint.isDefined  => builder.setProjectId("local-emulator")
      case None                               => ()
    (config.credentialsFile, config.credentialsJson) match
      case (Some(_), Some(_)) =>
        throw new IllegalArgumentException("Specify at most one of credentialsFile or credentialsJson")
      case (Some(file), None) =>
        val in = Files.newInputStream(file)
        try builder.setCredentials(GoogleCredentials.fromStream(in))
        finally in.close()
      case (None, Some(json)) =>
        val in = new ByteArrayInputStream(json.getBytes(UTF_8))
        try builder.setCredentials(GoogleCredentials.fromStream(in))
        finally in.close()
      case (None, None) if config.endpoint.isDefined =>
        builder.setCredentials(NoCredentials.getInstance())
      case (None, None) =>
        ()
    builder.build().getService

  private[blob] def toBlobError(e: Exception): BlobError =
    e match
      case se: StorageException =>
        val detail = Option(se.getMessage).map(_.trim).filter(_.nonEmpty).getOrElse(se.getClass.getSimpleName)
        BlobError.StorageFailure(s"GCS (${se.getCode}): $detail")
      case other =>
        val detail = Option(other.getMessage).map(_.trim).filter(_.nonEmpty).getOrElse(other.getClass.getSimpleName)
        BlobError.StorageFailure(detail)
