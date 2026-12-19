package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.Signal

import mpbuilder.identity.{OtpChallengeId, OtpCode}
import mpbuilder.ui.files.{BlobLinks, StorefrontClient, UploadTransport}

/** What a storefront page runs against. The `apps/web` entrypoint builds it — over HTTP (production) or over the
  * in-memory showcase runtime (static demo) — and hands it to `StorefrontBoot`.
  *
  * @param client
  *   the storefront BFF
  * @param uploads
  *   how picked files reach `client` (staged HTTP uploads, or in-process)
  * @param blobLinks
  *   download links of stored files
  * @param apiBaseUrl
  *   API the embedded Design Studio syncs designs to; `None` keeps designs in the browser (static demo)
  * @param networkActivity
  *   in-flight request count, shown as a top progress bar (HTTP)
  * @param demoOtpCode
  *   static demo only: the one-time code the in-memory backend "sent", so passwordless sign-in works without an inbox
  */
final case class StorefrontPorts(
    client: StorefrontClient,
    uploads: UploadTransport,
    blobLinks: BlobLinks,
    apiBaseUrl: Option[String] = None,
    networkActivity: Option[Signal[Int]] = None,
    demoOtpCode: OtpChallengeId => Option[OtpCode] = _ => None
)
