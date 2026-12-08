package mpbuilder.admin.port

import kyo.*
import mpbuilder.backoffice.BackofficeError
import mpbuilder.ui.files.{FileSlicer, UploadIssue, UploadTransport}

/** Staff uploads: the backoffice's error translation and its in-process [[UploadTransport]]. */
object BackofficeUploads:

  /** The upload issue behind a backoffice error. */
  def issueOf(error: BackofficeError): UploadIssue = error match
    case BackofficeError.ArtworkFailure(artwork) => UploadIssue.fromArtwork(artwork)
    case BackofficeError.Unauthenticated(_) | BackofficeError.IdentityFailure(_) |
        BackofficeError.NotAnEmployeeSession =>
      UploadIssue.SignInRequired
    case BackofficeError.Forbidden(_, _) => UploadIssue.NotAllowed
    case _                               => UploadIssue.Refused

  /** Uploads through `client`'s `beginUpload` / `receiveUpload` in the same process (static demo, tests):
    * staff-owned uploads with staff file limits.
    */
  def inProcess(client: BackofficeClient, slicer: FileSlicer): UploadTransport =
    UploadTransport.inProcess(
      (token, purpose, name, size) => client.beginUpload(token, purpose, name, size).mapAbort(issueOf),
      (token, id, part, body) => client.receiveUpload(token, id, part, body).mapAbort(issueOf),
      slicer
    )
