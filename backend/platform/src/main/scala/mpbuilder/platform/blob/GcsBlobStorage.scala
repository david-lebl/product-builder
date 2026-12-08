package mpbuilder.platform
package blob

import com.google.auth.oauth2.GoogleCredentials
import com.google.cloud.NoCredentials
import com.google.cloud.storage.{Blob, BlobId, Storage, StorageException, StorageOptions}
import com.google.cloud.storage.BlobInfo as GcsBlobInfo
import kyo.*
import mpbuilder.shared.*

import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}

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

/** Google Cloud Storage [[BlobStorage]] adapter. Objects live under `keyPrefix` (if any) inside `bucket`; the
  * content type is the object's `Content-Type`.
  *
  *   - `put` streams into a resumable upload session (`storage.writer`) and commits it with `close()` only once the
  *     body completed. When the body fails or the fiber is interrupted the session is abandoned unclosed, so the
  *     object never appears (GCS expires the incomplete session).
  *   - `open` pins the generation it stat-ed and streams it through a `ReadChannel` the stream itself opens and closes.
  *   - `copy` / `move` are server-side rewrites (`move` = rewrite with the new `Content-Type`, then delete the source).
  */
final class GcsBlobStorage(
    storage: Storage,
    bucket: String,
    keyPrefix: Option[String] = None,
) extends BlobStorage:
  import ByteChannels.blocking

  private val normalizedPrefix: Option[String] =
    keyPrefix.map(_.trim.stripPrefix("/").stripSuffix("/")).filter(_.nonEmpty)

  private def blobId(key: BlobKey): BlobId =
    BlobId.of(bucket, normalizedPrefix.fold(key.value)(p => s"$p/${key.value}"))

  private def io[A](thunk: => A)(using Frame): A < (Sync & Abort[BlobError]) =
    blocking(GcsBlobStorage.toBlobError)(thunk)

  private def gcsInfo(key: BlobKey, contentType: MediaType): GcsBlobInfo =
    GcsBlobInfo.newBuilder(blobId(key)).setContentType(contentType.value).build()

  /** The live object, `None` when missing. */
  private def lookup(key: BlobKey)(using Frame): Option[Blob] < (Sync & Abort[BlobError]) =
    io(Option(storage.get(blobId(key))).filter(_.exists()))

  private def toInfo(key: BlobKey, blob: Blob): BlobInfo =
    val contentType = Option(blob.getContentType).flatMap(MediaType(_).toOption).getOrElse(MediaType.OctetStream)
    BlobInfo(key, contentType, ByteSize.fromBytes(Option(blob.getSize).fold(0L)(_.longValue)))

  override def put(key: BlobKey, contentType: MediaType, body: ByteStream)(using Frame): BlobInfo < (Async & Abort[BlobError]) =
    for
      writer <- io {
                  val w = storage.writer(gcsInfo(key, contentType))
                  w.setChunkSize(GcsBlobStorage.UploadChunkSize)
                  w
                }
      // Deliberately no finaliser: closing the writer is what commits the object.
      size   <- ByteChannels.drainInto(body, writer, GcsBlobStorage.toBlobError)
      _      <- io(writer.close())
    yield BlobInfo(key, contentType, ByteSize.fromBytes(size))

  override def stat(key: BlobKey)(using Frame): Option[BlobInfo] < (Async & Abort[BlobError]) =
    lookup(key).map(_.map(toInfo(key, _)))

  override def open(key: BlobKey)(using Frame): Option[BlobContent] < (Async & Abort[BlobError]) =
    lookup(key).map(_.map { blob =>
      val pinned = BlobId.of(blob.getBucket, blob.getName, blob.getGeneration)
      BlobContent(
        toInfo(key, blob),
        ByteChannels.readStream(
          io {
            val r = storage.reader(pinned)
            r.setChunkSize(ByteChannels.ReadChunkSize)
            r
          },
          GcsBlobStorage.toBlobError,
        ),
      )
    })

  override def copy(from: BlobKey, to: BlobKey)(using Frame): BlobInfo < (Async & Abort[BlobError]) =
    rewrite(from, Storage.CopyRequest.of(blobId(from), blobId(to))).map(toInfo(to, _))

  override def move(from: BlobKey, to: BlobKey, contentType: MediaType)(using Frame): BlobInfo < (Async & Abort[BlobError]) =
    val request = Storage.CopyRequest.newBuilder().setSource(blobId(from)).setTarget(gcsInfo(to, contentType)).build()
    for
      moved <- rewrite(from, request)
      _     <- (if from == to then () else delete(from)): Unit < (Async & Abort[BlobError])
    yield toInfo(to, moved)

  override def delete(key: BlobKey)(using Frame): Unit < (Async & Abort[BlobError]) =
    io(storage.delete(blobId(key))).unit

  /** Server-side rewrite (run to completion); `NotFound(from)` when the source is missing. */
  private def rewrite(from: BlobKey, request: Storage.CopyRequest)(using Frame): Blob < (Async & Abort[BlobError]) =
    io {
      try Some(storage.copy(request).getResult)
      catch case e: StorageException if e.getCode == 404 => None
    }.someOrFail(BlobError.NotFound(from))

object GcsBlobStorage:

  /** Resumable upload chunk: bytes buffered in memory before each upload request. */
  val UploadChunkSize: Int = 8 * 1024 * 1024

  /** Initializes a GCS [[Storage]] client from `config` and registers cleanup with the enclosing [[Scope]]. */
  def make(config: GcsBlobConfig)(using Frame): GcsBlobStorage < (Sync & Scope & Abort[BlobError]) =
    for
      storage <- Sync.defer(Abort.catching[Exception](buildStorage(config))).mapAbort(toBlobError)
      _       <- Scope.ensure(Sync.defer(Abort.catching[Exception](storage.close())).unit.ignore)
    yield new GcsBlobStorage(storage, config.bucket, config.keyPrefix)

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
