import { createAresCompanyRegistry } from '@mpb/customers-ares'
import { CompanyRegistry } from '@mpb/customers-core'
import { SampleCompanyRegistry } from '@mpb/demo-data'
import { ProductionPdfDispatcher } from '@mpb/design-core'
import { BrandingSettings, createEmailNotificationRenderer } from '@mpb/notifications-templates'
import { createShowcaseRuntime } from '@mpb/showcase'
import type { BackofficePorts } from '@mpb/ui-backoffice'
import { UploadTransport } from '@mpb/ui-files'
import { createBrowserBlobStore, PickedFileRegistry } from '@mpb/ui-shared'
import { ScriptedAssistant, type StorefrontPorts } from '@mpb/ui-storefront'

/** One in-memory runtime behind both apps. Its files live in the page as `Blob`s (linked by object URLs), and its
 * manufacturing-PDF queue is drained in the background for as long as the page is open.
 */
export async function showcasePorts(
  pageUrl: string,
): Promise<{ storefront: StorefrontPorts; backoffice: BackofficePorts }> {
  const blobs = createBrowserBlobStore()
  const rt = await createShowcaseRuntime({
    // Demo companies first, then the real ARES straight from the browser (it allows every origin).
    companyRegistry: CompanyRegistry.cached(
      CompanyRegistry.orElse(SampleCompanyRegistry.registry, createAresCompanyRegistry()),
    ),
    blobStorage: blobs,
    // The demo's e-mails (logged to the console) link back to this page: guest orders to `#/order/<key>`.
    notificationRenderer: createEmailNotificationRenderer({ ...BrandingSettings.default, storefrontUrl: pageUrl }),
  })
  void ProductionPdfDispatcher.loop(rt.production, new AbortController().signal)
  return {
    storefront: {
      facade: rt.storefront,
      uploads: UploadTransport.ofStorefront(rt.storefront, PickedFileRegistry.slicer),
      blobLinks: blobs,
      demoOtpCode: async id => rt.otpInbox.codeFor(id),
      // Phase 1 of the storefront assistant: a scripted demo with real validation and prices, open to guests.
      assistant: { port: new ScriptedAssistant(rt.storefront) },
    },
    backoffice: {
      facade: rt.backoffice,
      uploads: UploadTransport.ofBackoffice(rt.backoffice, PickedFileRegistry.slicer),
      blobLinks: blobs,
    },
  }
}
