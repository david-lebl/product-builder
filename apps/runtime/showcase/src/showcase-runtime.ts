import { ArtworkStoragePolicy } from '@mpb/artwork-core'
import type { CompanyRegistry } from '@mpb/customers-core'
import { SampleCompanyRegistry } from '@mpb/demo-data'
import { type PdfRenderer, StubPdfRenderer } from '@mpb/design-core'
import { createMemoryOtpInbox, type MemoryOtpInbox } from '@mpb/identity-memory'
import { type NotificationRenderer, NotificationSender } from '@mpb/notifications-core'
import { createEmailNotificationRenderer } from '@mpb/notifications-templates'
import type { BusyPeriodMultiplier } from '@mpb/pricing-core'
import { type BlobStorage, inMemoryBlobStorage } from '@mpb/shared'
import { type AppServices, assembleApp } from '@mpb/wiring'
import { createMemoryAdapters } from './memory-adapters.ts'

/** Every service of one fully wired, in-memory showcase runtime (all bounded contexts + both BFF facades). */
export type ShowcaseRuntime = AppServices & { readonly otpInbox: MemoryOtpInbox }

export type ShowcaseOptions = {
  /** CZK pricelist billing whole press sheets (default) instead of areas. */
  useSheetCzk?: boolean | undefined
  busyPeriods?: readonly BusyPeriodMultiplier[] | undefined
  /** Whether to start with the 4 demo orders and their artworks (default). */
  seedSampleOrders?: boolean | undefined
  blobStorage?: BlobStorage | undefined
  storagePolicy?: ArtworkStoragePolicy | undefined
  /** Company registry behind the IČO autofill: offline fixtures by default; the browser demo passes ARES. */
  companyRegistry?: CompanyRegistry | undefined
  /** Renders typed notification content into channel payloads (EN/CS e-mails by default). */
  notificationRenderer?: NotificationRenderer | undefined
  /** Where customer notifications go: logged by default (console in the browser demo). Sent inline, right away. */
  notificationSender?: NotificationSender | undefined
  /** Manufacturing PDF renderer over the runtime's blobs; an isomorphic stub by default. */
  pdfRenderer?: ((blobs: BlobStorage) => PdfRenderer) | undefined
}

/** Builds a fresh, isolated in-memory runtime (`assembleApp` over the memory adapters, seeds and demo data). Powers the
 * static browser demo, the zero-database dev server, the full-graph facade tests and the UI tests.
 */
export async function createShowcaseRuntime(options: ShowcaseOptions = {}): Promise<ShowcaseRuntime> {
  const { useSheetCzk, seedSampleOrders, busyPeriods } = options
  const blobs = options.blobStorage ?? inMemoryBlobStorage()
  const otpInbox = createMemoryOtpInbox()
  const app = await assembleApp(createMemoryAdapters({ otpInbox, useSheetCzk, seedSampleOrders }), {
    blobs,
    storagePolicy: options.storagePolicy ?? ArtworkStoragePolicy.default,
    pdfRenderer: options.pdfRenderer?.(blobs) ?? StubPdfRenderer,
    companyRegistry: options.companyRegistry ?? SampleCompanyRegistry.registry,
    notificationRenderer: options.notificationRenderer ?? createEmailNotificationRenderer(),
    notificationSender: options.notificationSender ?? NotificationSender.logging,
    notificationDispatch: 'Inline',
    busyPeriods,
  })
  return { ...app, otpInbox }
}
