package mpbuilder.httpclient

import kyo.*
import mpbuilder.ui.shared.KyoOps.*
import mpbuilder.api.{BeginUploadRequest, UploadInstruction, UploadReceipt}
import mpbuilder.api.ApiKernelCodecs.given
import mpbuilder.artwork.*
import mpbuilder.identity.SessionToken
import mpbuilder.json.JsonSupport
import mpbuilder.shared.*
import mpbuilder.shared.ByteSize
import mpbuilder.ui.shared.files.*
import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec

/** The [[UploadTransport]] of one BFF over HTTP. Announces the file (`POST {uploadsPath}` with the session token),
  * then runs whichever transfer the server's [[UploadInstruction]] asks for, knowing nothing about the store behind
  * it:
  *   - `Parts`: each [[UploadParts]] part sliced from the file with `slicer` and `PUT` to `url + n` with the given
  *     headers, until the server answers `complete`;
  *   - `Single`: the whole file in one request with the instruction's method, URL and headers (e.g. a presigned
  *     store URL).
  *
  * Root-relative URLs are resolved against the API; the session token is only sent to API URLs, never to another
  * host. Bytes travel through [[BinaryUpload]] (byte-level progress, aborted when the calling fiber is
  * interrupted); a request that fails in transit is sent once more — the protocol accepts the previous part again,
  * and answers the last part sent again after completion (its answer lost) with the same `complete` receipt.
  * Error envelopes become [[UploadIssue]]s through `issueOf`; anything else that fails is [[UploadIssue.Failed]].
  */
final class HttpUploadTransport[E](
    api: ApiCaller[E],
    uploadsPath: String,
    binary: BinaryUpload,
    slicer: FileSlicer,
    issueOf: E => UploadIssue
)(using ConcreteTag[E])
    extends UploadTransport:

  override def upload(
      token: SessionToken,
      purpose: UploadPurpose,
      file: BrowserPickedFile,
      onProgress: TransferProgress => Unit < Sync
  )(using Frame): UploadId < (Async & Abort[UploadIssue]) =
    begin(token, purpose, file).map {
      case parts: UploadInstruction.Parts   => sendParts(token, parts, file, onProgress)
      case single: UploadInstruction.Single => sendSingle(single, file, onProgress)
    }

  private def begin(token: SessionToken, purpose: UploadPurpose, file: BrowserPickedFile)(using
      Frame
  ): UploadInstruction < (Async & Abort[UploadIssue]) =
    val request = BeginUploadRequest(purpose, file.uploadName, file.size)
    Abort.run[E](ZIOs.get(api.call[UploadInstruction]("POST", uploadsPath, Some(token), api.json(request)))).map {
      case Result.Success(instruction) => instruction
      case Result.Failure(error)       => Abort.fail(issueOf(error))
      case Result.Panic(e) => Log.warn(s"Announcing an upload failed: $e").andThen(Abort.fail(UploadIssue.Failed))
    }

  private def sendParts(
      token: SessionToken,
      instruction: UploadInstruction.Parts,
      file: BrowserPickedFile,
      onProgress: TransferProgress => Unit < Sync
  )(using Frame): UploadId < (Async & Abort[UploadIssue]) =
    val parts   = UploadParts(file.size, instruction.partSize)
    val url     = api.resolve(instruction.url)
    val headers = instruction.headers.toSeq ++ Option.when(api.isApiUrl(url))(api.bearer(token))

    def send(remaining: List[(PartNumber, ByteSize)]): UploadId < (Async & Abort[UploadIssue]) =
      remaining match
        case Nil                  => Abort.fail(UploadIssue.Failed) // every part sent, yet the server never completed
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
            receipt <- receiptOf(resp)
            id      <- receipt match
              case done: UploadReceipt.Complete => Kyo.lift(done.uploadId)
              case _: UploadReceipt.PartStored  => send(rest)
          yield id

    send(parts.all.flatMap(part => parts.sizeOf(part).map(part -> _)))

  private def sendSingle(
      instruction: UploadInstruction.Single,
      file: BrowserPickedFile,
      onProgress: TransferProgress => Unit < Sync
  )(using Frame): UploadId < (Async & Abort[UploadIssue]) =
    if file.size.toBytes > Int.MaxValue then Abort.fail(UploadIssue.TransferUnsupported)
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
        _ <- if resp.isSuccess then Kyo.unit else Abort.fail(UploadIssue.Failed)
      yield instruction.uploadId

  private def progress(sent: Long, total: ByteSize): TransferProgress =
    TransferProgress(ByteSize.fromBytes(sent), total)

  /** One request, sent once more when it fails in transit. */
  private def transfer(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Span[Byte],
      onSent: Long => Unit < Sync
  )(using
      Frame
  ): HttpTransport.Response < (Async & Abort[UploadIssue]) =
    def attempt = binary.send(method, url, headers, body, onSent)
    Abort.run[BinaryUpload.NetworkFailure](attempt).map {
      case Result.Success(resp)  => resp
      case Result.Failure(first) =>
        Log
          .warn(s"$method $url failed (${first.detail}); retrying once")
          .andThen(attempt.mapAbort(_ => UploadIssue.Failed))
      case panic: Result.Panic => Abort.get(panic)
    }

  private def receiptOf(resp: HttpTransport.Response)(using Frame): UploadReceipt < Abort[UploadIssue] =
    if !resp.isSuccess then Abort.fail(api.errorOf(resp).fold(UploadIssue.Failed)(issueOf))
    else
      JsonSupport.fromJson[UploadReceipt](resp.body) match
        case Right(receipt) => receipt
        case Left(_)        => Abort.fail(UploadIssue.Failed)
