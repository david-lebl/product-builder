import { ApiBase, HttpClients, trackedFetch } from '@mpb/ui-http-client'
import { NetworkActivity } from '@mpb/ui-kit'
import { PickedFileRegistry } from '@mpb/ui-shared'
import { StorefrontBoot } from '@mpb/ui-storefront'

/** Production storefront (`/`) over the HTTP API; "Admin" links the separate backoffice page at `admin/`. */
const base = ApiBase.fromPage()
const activity = new NetworkActivity()

void StorefrontBoot.run(
  {
    facade: HttpClients.storefront(base, { fetch: trackedFetch(work => activity.track(work)) }),
    uploads: HttpClients.storefrontUploads(base, PickedFileRegistry.slicer),
    blobLinks: HttpClients.blobLinks(base),
    apiBaseUrl: base,
    networkActivity: () => activity.inFlight(),
  },
  'admin/',
)
