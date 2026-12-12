package mpbuilder.httpclient

import cats.data.EitherT
import cats.effect.IO
import mpbuilder.api.ApiEndpoints.Failure
import mpbuilder.api.{BeginUploadRequest, UploadInstruction, UploadReceipt}
import mpbuilder.api.ApiKernelCodecs.given
import mpbuilder.artwork.*
import mpbuilder.identity.SessionToken
import mpbuilder.json.JsonSupport
import mpbuilder.shared.*
import mpbuilder.ui.ports.*
import sttp.tapir.PublicEndpoint

/** The [[UploadTransport]] of one BFF over HTTP. Announces the file via the BFF's shared `beginUpload` Tapir endpoint,
  * then runs whichever transfer the server's [[UploadInstruction]] asks for, knowing nothing about the store behind
  * it:
  *   - `Parts`: each [[UploadParts]] part sliced from the file with `slicer` and `PUT` to `url + n` with the given
  *     headers, until the server answers `complete`;
  *   - `Single`: the whole file in one request with the instruction's method, URL and headers (e.g. a presigned
  *     store URL).
  *
  * Root-relative URLs are resolved against the API; the session token is only sent to API URLs, never to another
  * host. Bytes travel through [[BinaryUpload]] (byte-level progress, aborted when the calling fiber is
  * cancelled); a request that fails in transit is sent once more — the protocol accepts the previous part again,
  * and answers the last part sent again after completion (its answer lost) with the same `complete` receipt.
  * Error envelopes become [[UploadIssue]]s through `issueOf`; anything else that fails is [[UploadIssue.Failed]].
  */
final class HttpUploadTransport[E](
    api: TapirCaller[E],
    beginEndpoint: PublicEndpoint[(Option[SessionToken], BeginUploadRequest), Failure[E], UploadInstruction, Any],
    binary: BinaryUpload,
    slicer: FileSlicer,
    issueOf: E => UploadIssue
) extends UploadTransport:

  override def upload(
      token: SessionToken,
      purpose: UploadPurpose,
      file: BrowserPickedFile,
      onProgress: TransferProgress => IO[Unit]
  ): EitherT[IO, UploadIssue, UploadId] =
    begin(token, purpose, file).flatMap {
      case parts: UploadInstruction.Parts   => sendParts(token, parts, file, onProgress)
      case single: UploadInstruction.Single => sendSingle(single, file, onProgress)
    }

  private def begin(
      token: SessionToken,
      purpose: UploadPurpose,
      file: BrowserPickedFile
  ): EitherT[IO, UploadIssue, UploadInstruction] =
    val request = BeginUploadRequest(purpose, file.uploadName, file.size)
    EitherT(api.call(beginEndpoint, (Some(token), request)).value.attempt.flatMap {
      case Right(Right(instruction)) => IO.pure(Right(instruction))
      case Right(Left(error))        => IO.pure(Left(issueOf(error)))
      case Left(e)                   => warn(s"Announcing an upload failed: $e").as(Left(UploadIssue.Failed))
    })

  private def sendParts(
      token: SessionToken,
      instruction: UploadInstruction.Parts,
      file: BrowserPickedFile,
      onProgress: TransferProgress => IO[Unit]
  ): EitherT[IO, UploadIssue, UploadId] =
    val parts   = UploadParts(file.size, instruction.partSize)
    val url     = api.resolve(instruction.url)
    val headers = instruction.headers.toSeq ++ Option.when(api.isApiUrl(url))(api.bearer(token))

    def send(remaining: List[(PartNumber, ByteSize)]): EitherT[IO, UploadIssue, UploadId] =
      remaining match
        // every part sent, yet the server never completed
        case Nil                  => EitherT.leftT[IO, UploadId](UploadIssue.Failed)
        case (part, size) :: rest =>
          val offset = parts.offsetOf(part)
          for
            bytes <- slicer.slice(file.source, offset, size.toBytes.toInt)
            resp  <- transfer(
              "PUT",
              url + part.value,
              headers,
              bytes,
              sent => onProgress(progress(offset + sent.min(size.toBytes), parts.total))
            )
            receipt <- EitherT.fromEither[IO](receiptOf(resp))
            id      <- receipt match
              case done: UploadReceipt.Complete => EitherT.rightT[IO, UploadIssue](done.uploadId)
              case _: UploadReceipt.PartStored  => send(rest)
          yield id

    send(parts.all.flatMap(part => parts.sizeOf(part).map(part -> _)))

  private def sendSingle(
      instruction: UploadInstruction.Single,
      file: BrowserPickedFile,
      onProgress: TransferProgress => IO[Unit]
  ): EitherT[IO, UploadIssue, UploadId] =
    if file.size.toBytes > Int.MaxValue then EitherT.leftT[IO, UploadId](UploadIssue.TransferUnsupported)
    else
      for
        bytes <- slicer.slice(file.source, 0L, file.size.toBytes.toInt)
        resp  <- transfer(
          instruction.method.verb,
          api.resolve(instruction.url),
          instruction.headers.toSeq,
          bytes,
          sent => onProgress(progress(sent.min(file.size.toBytes), file.size))
        )
        _ <- EitherT.cond[IO](resp.isSuccess, (), UploadIssue.Failed)
      yield instruction.uploadId

  private def progress(sent: Long, total: ByteSize): TransferProgress =
    TransferProgress(ByteSize.fromBytes(sent), total)

  /** One request, sent once more when it fails in transit. */
  private def transfer(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Array[Byte],
      onSent: Long => IO[Unit]
  ): EitherT[IO, UploadIssue, BinaryUpload.Response] =
    def attempt = binary.send(method, url, headers, body, onSent)
    EitherT(attempt.value.flatMap {
      case Right(resp) => IO.pure(Right(resp))
      case Left(first) =>
        warn(s"$method $url failed (${first.detail}); retrying once") *>
          attempt.leftMap(_ => UploadIssue.Failed).value
    })

  private def receiptOf(resp: BinaryUpload.Response): Either[UploadIssue, UploadReceipt] =
    if !resp.isSuccess then Left(api.errorOf(resp).fold(UploadIssue.Failed)(issueOf))
    else JsonSupport.fromJson[UploadReceipt](resp.body).left.map(_ => UploadIssue.Failed)

  private def warn(message: String): IO[Unit] = IO(System.err.println(s"[upload] $message"))
