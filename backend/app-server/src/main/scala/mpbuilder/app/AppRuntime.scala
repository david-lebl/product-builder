package mpbuilder.app

import kyo.*
import mpbuilder.backoffice.BackofficeFacade
import mpbuilder.identity.IdentityService
import mpbuilder.notifications.NotificationService
import mpbuilder.shared.BlobStorage
import mpbuilder.storefront.StorefrontFacade

/** What the HTTP server and its background fibers need from any runtime (production Postgres or dev in-memory). */
final case class AppRuntime(
    storefront: StorefrontFacade,
    backoffice: BackofficeFacade,
    identity: IdentityService,
    /** Customer notification outbox; [[AppServer]] runs its background dispatcher. */
    notifications: NotificationService,
    blobs: BlobStorage,
    storageLabel: String,
    readiness: () => Unit < (Async & Abort[String]),
)
