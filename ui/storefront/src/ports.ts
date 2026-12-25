import type { OtpChallengeId, OtpCode } from '@mpb/identity-core'
import type { StorefrontFacade } from '@mpb/storefront-api'
import type { BlobLinks, UploadTransport } from '@mpb/ui-files'
import type { AssistantSetup } from './assistant/models.ts'

/** What a storefront page runs against. The `apps/web` entrypoint builds it — over HTTP (production) or over the
 * in-memory showcase runtime (static demo) — and hands it to `StorefrontBoot`.
 */
export type StorefrontPorts = {
  facade: StorefrontFacade
  /** How picked files reach `facade` (staged HTTP uploads, or in-process). */
  uploads: UploadTransport
  /** Download links of stored files. */
  blobLinks: BlobLinks
  /** API the embedded Design Studio syncs designs to; absent keeps designs in the browser (static demo). */
  apiBaseUrl?: string | undefined
  /** In-flight request count (tracked), shown as a top progress bar (HTTP). */
  networkActivity?: (() => number) | undefined
  /** Static demo only: the one-time code the in-memory backend "sent", so passwordless sign-in works without an inbox. */
  demoOtpCode?: ((id: OtpChallengeId) => Promise<OtpCode | undefined>) | undefined
  /** The assistant chat on the catalog, product and builder pages; absent (production, until Phase 2) shows no chat.
   * The static demo passes the in-browser `ScriptedAssistant`, open to guests too.
   */
  assistant?: AssistantSetup | undefined
}
