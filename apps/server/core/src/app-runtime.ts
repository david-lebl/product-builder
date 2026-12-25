import type { ArtworkService } from '@mpb/artwork-core'
import type { BackofficeFacade } from '@mpb/backoffice-api'
import type { DesignProductionService } from '@mpb/design-core'
import type { IdentityService } from '@mpb/identity-core'
import type { NotificationService } from '@mpb/notifications-core'
import { type BlobStorage, Durations } from '@mpb/shared'
import type { StorefrontFacade } from '@mpb/storefront-api'
import { sleep } from './sleep.ts'

/** What the HTTP server and its background work need from any runtime (production or dev PostgreSQL, or memory). */
export type AppRuntime = {
  readonly storefront: StorefrontFacade
  readonly backoffice: BackofficeFacade
  /** The customer notification outbox, sent in the background. */
  readonly notifications: NotificationService
  /** The manufacturing PDF queue, rendered in the background. */
  readonly production: DesignProductionService
  readonly blobs: BlobStorage
  readonly housekeeping: readonly Housekeeping[]
  readonly storageLabel: string
  /** Rejects while the runtime cannot serve requests (database unreachable). */
  readiness(): Promise<void>
  /** Releases what the runtime holds (the database pool). */
  close(): Promise<void>
}

/** A periodic clean-up: run at start-up, then `every` ms; `run` answers how many items it removed. */
export type Housekeeping = { readonly name: string; readonly every: number; run(): Promise<number> }

export const Housekeeping = {
  /** Every guest visit leaves a session row: purge ended ones hourly. */
  endedSessions: (identity: IdentityService): Housekeeping => ({
    name: 'ended sessions',
    every: Durations.hours(1),
    run: () => identity.purgeEndedSessions(),
  }),

  /** Staged uploads nobody claimed before they expired (and their bytes): purge hourly. */
  expiredUploads: (artwork: ArtworkService): Housekeeping => ({
    name: 'expired uploads',
    every: Durations.hours(1),
    run: () => artwork.purgeExpiredUploads(),
  }),

  /** The clean-ups every runtime needs. */
  standard: (identity: IdentityService, artwork: ArtworkService): Housekeeping[] => [
    Housekeeping.endedSessions(identity),
    Housekeeping.expiredUploads(artwork),
  ],

  /** Runs `job` until `signal` aborts, resolving once the running one is done. A failed run is logged and retried on
   * the next cycle.
   */
  async loop(job: Housekeeping, signal: AbortSignal): Promise<void> {
    while (!signal.aborted) {
      try {
        console.info(`Housekeeping: purged ${await job.run()} ${job.name}`)
      } catch (e) {
        console.error(`Housekeeping: purging ${job.name} failed`, e)
      }
      await sleep(job.every, signal)
    }
  },
}
