package mpbuilder.httpclient

import mpbuilder.api.{BeginUploadRequest, UploadInstruction, UploadReceipt}
import mpbuilder.api.ApiKernelCodecs.given
import mpbuilder.api.ApiTapir.{ApiFailure, bearerValue}
import mpbuilder.artwork.*
import mpbuilder.identity.SessionToken
import mpbuilder.json.JsonSupport
import mpbuilder.shared.*
import mpbuilder.ui.files.*
import sttp.tapir.PublicEndpoint

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The asynchronous browser [[UploadTransport]] of one BFF over HTTP. Announces the file using the shared Tapir
  * `beginUpload` endpoint, then runs whichever transfer the server's [[UploadInstruction]] asks for:
  *   - `Parts`: each [[UploadParts]] part sliced from the file with `slicer` and `PUT` to `url + n` with the given
  *     headers, until the server answers `complete`;
  *   - `Single`: the whole file in one request with the instruction's method, URL and headers (e.g. a presigned
  *     store URL).
  *
  * Root-relative URLs are resolved against the API; the session token is only sent to API URLs, never to another
  * host. Bytes travel through [[BinaryUpload]] (byte-level progress); a request that fails in transit is sent once
  * more.
  */
final class HttpUploadTransport[E](
    api: TapirCaller[E],
    beginEndpoint: PublicEndpoint[(Option[String], BeginUploadRequest), ApiFailure[E], UploadInstruction, Any],
    binary: BinaryUpload,
    slicer: FileSlicer,
    issueOf: E => UploadIssue
) extends UploadTransport:

  override def upload(
      token: SessionToken,
      purpose: UploadPurpose,
      file: BrowserPickedFile,
      onProgress: TransferProgress => Unit
  ): Future[Either[UploadIssue, UploadId]] =
    flatMapEither(begin(token, purpose, file)) {
      case parts: UploadInstruction.Parts   => sendParts(token, parts, file, onProgress)
      case single: UploadInstruction.Single => sendSingle(single, file, onProgress)
    }

  private def flatMapEither[A, B](
      f: Future[Either[UploadIssue, A]]
  )(g: A => Future[Either[UploadIssue, B]]): Future[Either[UploadIssue, B]] =
    f.flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(a)  => g(a)
    }

  private def begin(
      token: SessionToken,
      purpose: UploadPurpose,
      file: BrowserPickedFile
  ): Future[Either[UploadIssue, UploadInstruction]] =
    val request = BeginUploadRequest(purpose, file.uploadName, file.size)
    api.call(beginEndpoint, (bearerValue(token), request)).map(_.left.map(issueOf))

  private def sendParts(
      token: SessionToken,
      instruction: UploadInstruction.Parts,
      file: BrowserPickedFile,
      onProgress: TransferProgress => Unit
  ): Future[Either[UploadIssue, UploadId]] =
    val parts   = UploadParts(file.size, instruction.partSize)
    val url     = api.resolve(instruction.url)
    val headers = instruction.headers.toSeq ++ Option.when(api.isApiUrl(url))(api.bearer(token))

    def send(remaining: List[(PartNumber, ByteSize)]): Future[Either[UploadIssue, UploadId]] =
      remaining match
        case Nil                  => Future.successful(Left(UploadIssue.Failed))
        case (part, size) :: rest =>
          val offset = parts.offsetOf(part)
          flatMapEither(slicer.slice(file.source, offset, size.toBytes.toInt)) { bytes =>
            flatMapEither(
              transfer(
                "PUT",
                url + part.value,
                headers,
                bytes,
                sent => onProgress(progress(offset + sent.min(size.toBytes), parts.total))
              )
            ) { resp =>
              receiptOf(resp) match
                case Left(err)                           => Future.successful(Left(err))
                case Right(done: UploadReceipt.Complete) => Future.successful(Right(done.uploadId))
                case Right(_: UploadReceipt.PartStored)  => send(rest)
            }
          }

    send(parts.all.flatMap(part => parts.sizeOf(part).map(part -> _)))

  private def sendSingle(
      instruction: UploadInstruction.Single,
      file: BrowserPickedFile,
      onProgress: TransferProgress => Unit
  ): Future[Either[UploadIssue, UploadId]] =
    if file.size.toBytes > Int.MaxValue then Future.successful(Left(UploadIssue.TransferUnsupported))
    else
      flatMapEither(slicer.slice(file.source, 0L, file.size.toBytes.toInt)) { bytes =>
        transfer(
          instruction.method.verb,
          api.resolve(instruction.url),
          instruction.headers.toSeq,
          bytes,
          sent => onProgress(progress(sent.min(file.size.toBytes), file.size))
        ).map {
          case Left(err)                   => Left(err)
          case Right(resp) if resp.isSuccess => Right(instruction.uploadId)
          case Right(_)                    => Left(UploadIssue.Failed)
        }
      }

  private def progress(sent: Long, total: ByteSize): TransferProgress =
    TransferProgress(ByteSize.fromBytes(sent), total)

  /** One request, sent once more when it fails in transit. */
  private def transfer(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Array[Byte],
      onSent: Long => Unit
  ): Future[Either[UploadIssue, HttpTransport.Response]] =
    def attempt = binary.send(method, url, headers, body, onSent)
    attempt.flatMap {
      case Right(resp) => Future.successful(Right(resp))
      case Left(first)      =>
        PlatformLog.warn(s"$method $url failed (${first.detail}); retrying once")
        attempt.map(_.left.map(_ => UploadIssue.Failed))
    }

  private def receiptOf(resp: HttpTransport.Response): Either[UploadIssue, UploadReceipt] =
    if !resp.isSuccess then Left(api.errorOf(resp).fold(UploadIssue.Failed)(issueOf))
    else
      JsonSupport.fromJson[UploadReceipt](resp.body) match
        case Right(receipt) => Right(receipt)
        case Left(_)        => Left(UploadIssue.Failed)
