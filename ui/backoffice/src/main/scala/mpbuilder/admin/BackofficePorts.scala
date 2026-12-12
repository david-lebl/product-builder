package mpbuilder.admin

import com.raquo.laminar.api.L.Signal
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.backoffice.BackofficeFacade
import mpbuilder.ui.files.{BlobLinks, UploadTransport}

/** What a backoffice page runs against. The `apps/web` entrypoint builds it — over HTTP (production) or over the
  * in-memory showcase runtime (static demo) — and hands it to `BackofficeBoot`.
  *
  * @param facade
  *   the backoffice BFF
  * @param uploads
  *   how staff uploads reach `facade` (staged HTTP uploads, or in-process)
  * @param blobLinks
  *   download links of stored files
  * @param networkActivity
  *   in-flight request count, shown as a top progress bar (HTTP)
  */
final case class BackofficePorts(
    facade: BackofficeFacade,
    uploads: UploadTransport,
    blobLinks: BlobLinks,
    networkActivity: Option[Signal[Int]] = None
)
