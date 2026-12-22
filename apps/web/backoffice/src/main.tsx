import { BackofficeBoot } from '@mpb/ui-backoffice'
import { ApiBase, HttpClients, trackedFetch } from '@mpb/ui-http-client'
import { NetworkActivity } from '@mpb/ui-kit'
import { PickedFileRegistry } from '@mpb/ui-shared'

/** Production staff backoffice (`/admin/`) over the HTTP API. */
const base = ApiBase.fromPage()
const activity = new NetworkActivity()

void BackofficeBoot.run(
  {
    facade: HttpClients.backoffice(base, { fetch: trackedFetch(request => activity.track(request)) }),
    uploads: HttpClients.backofficeUploads(base, PickedFileRegistry.slicer),
    blobLinks: HttpClients.blobLinks(base),
    networkActivity: activity.inFlight,
  },
  '../',
)
