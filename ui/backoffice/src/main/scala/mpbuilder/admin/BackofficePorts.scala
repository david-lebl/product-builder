package mpbuilder.admin

import com.raquo.laminar.api.L.Signal
import mpbuilder.ui.files.{BackofficeClient, BlobLinks, UploadTransport}

/** What a backoffice page runs against. The `apps/web` entrypoint builds it — over HTTP (production) or over the
  * in-memory showcase runtime (static demo) — and hands it to `BackofficeBoot`.
  *
  * @param client
  *   the backoffice BFF client
  * @param uploads
  *   how staff uploads reach `client` (staged HTTP uploads, or in-process)
  * @param blobs
  *   download links of stored files
  * @param networkActivity
  *   in-flight request count, shown as a top progress bar (HTTP)
  */
final case class BackofficePorts(
    client: BackofficeClient,
    uploads: UploadTransport,
    blobs: BlobLinks,
    networkActivity: Option[Signal[Int]] = None
)
