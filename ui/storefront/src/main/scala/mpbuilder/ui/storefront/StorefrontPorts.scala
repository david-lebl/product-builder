package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.Signal
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.identity.{OtpChallengeId, OtpCode}
import mpbuilder.storefront.StorefrontFacade
import mpbuilder.ui.files.{BlobLinks, UploadTransport}
import mpbuilder.ui.storefront.assistant.AssistantSetup

/** What a storefront page runs against. The `apps/web` entrypoint builds it — over HTTP (production) or over the
  * in-memory showcase runtime (static demo) — and hands it to `StorefrontBoot`.
  *
  * @param facade
  *   the storefront BFF
  * @param uploads
  *   how picked files reach `facade` (staged HTTP uploads, or in-process)
  * @param blobLinks
  *   download links of stored files
  * @param apiBaseUrl
  *   API the embedded Design Studio syncs designs to; `None` keeps designs in the browser (static demo)
  * @param networkActivity
  *   in-flight request count, shown as a top progress bar (HTTP)
  * @param demoOtpCode
  *   static demo only: the one-time code the in-memory backend "sent", so passwordless sign-in works without an inbox
  * @param assistant
  *   the assistant chat on the catalog, product and builder pages; `None` (production, until Phase 2) shows no chat.
  *   The static demo passes the in-browser `ScriptedAssistant`, open to guests too.
  */
final case class StorefrontPorts(
    facade: StorefrontFacade,
    uploads: UploadTransport,
    blobLinks: BlobLinks,
    apiBaseUrl: Option[String] = None,
    networkActivity: Option[Signal[Int]] = None,
    demoOtpCode: OtpChallengeId => UIO[Option[OtpCode]] = _ => ZIO.none,
    assistant: Option[AssistantSetup] = None
)
