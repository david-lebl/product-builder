package mpbuilder.app

import kyo.*
import mpbuilder.backoffice.BackofficeFacade
import mpbuilder.identity.IdentityService
import mpbuilder.notifications.NotificationService
import mpbuilder.shared.BlobStorage
import mpbuilder.storefront.StorefrontFacade

/** What the HTTP server and background lifecycle loops need from any runtime (prod Postgres, dev Postgres, or memory). */
final case class AppRuntime(
    storefront: StorefrontFacade,
    backoffice: BackofficeFacade,
    identity: IdentityService,
    /** Customer notification outbox; [[AppServer.run]] runs its background dispatcher. */
    notifications: NotificationService,
    blobs: BlobStorage,
    storageLabel: String,
    readiness: () => Unit < (Async & Abort[String]),
)
