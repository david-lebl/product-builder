import type { BackofficeFacade } from '@mpb/backoffice-api'
import type { BlobLinks, UploadTransport } from '@mpb/ui-files'

/** What a backoffice page runs against. The `apps/web` entrypoint builds it, over HTTP (production) or over the
 * in-memory showcase runtime (static demo), and hands it to `BackofficeBoot`.
 */
export type BackofficePorts = {
  facade: BackofficeFacade
  /** How staff uploads reach `facade` (staged HTTP uploads, or in-process). */
  uploads: UploadTransport
  /** Download links of stored files. */
  blobLinks: BlobLinks
  /** In-flight request count, shown as a top progress bar (HTTP). */
  networkActivity?: () => number
}
