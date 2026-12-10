package mpbuilder.app

import kyo.*
import mpbuilder.artwork.ArtworkService
import mpbuilder.backoffice.BackofficeFacade
import mpbuilder.design.DesignProductionService
import mpbuilder.identity.IdentityService
import mpbuilder.notifications.NotificationService
import mpbuilder.shared.*
import mpbuilder.storefront.StorefrontFacade

/** What the HTTP server and background lifecycle loops need from any runtime (prod Postgres, dev Postgres, or memory). */
final case class AppRuntime(
    storefront: StorefrontFacade,
    backoffice: BackofficeFacade,
    /** Customer notification outbox; [[AppServer.run]] runs its background dispatcher. */
    notifications: NotificationService,
    /** Manufacturing PDF queue; [[AppServer.run]] runs its background worker loop. */
    production: DesignProductionService,
    blobs: BlobStorage,
    /** Periodic clean-ups [[AppServer.run]] runs in the background. */
    housekeeping: List[Housekeeping],
    storageLabel: String,
    readiness: () => Unit < (Async & Abort[String])
)

/** A periodic clean-up job: run once at start-up and then every `every`; `run` returns how many items it removed.
  * A failed run is logged and retried on the next cycle.
  */
final case class Housekeeping(name: String, every: Duration, run: () => AppIO[Int])

object Housekeeping:
  /** Every guest visit leaves a session row: purge ended ones hourly. */
  def endedSessions(identity: IdentityService): Housekeeping =
    Housekeeping("ended sessions", 1.hour, () => identity.purgeEndedSessions)

  /** Staged uploads nobody claimed before they expired (and their bytes): purge hourly. */
  def expiredUploads(artwork: ArtworkService): Housekeeping =
    Housekeeping("expired uploads", 1.hour, () => artwork.purgeExpiredUploads)

  /** The clean-ups every runtime needs. */
  def standard(identity: IdentityService, artwork: ArtworkService): List[Housekeeping] =
    List(endedSessions(identity), expiredUploads(artwork))

  /** Runs `job` forever (start-up first, then every `job.every`), logging each outcome. */
  def loop(job: Housekeeping)(using Frame): Nothing < Async =
    val component = s"housekeeping-${job.name.replace(' ', '-')}"
    Loop.forever {
      Abort
        .run[Throwable](Abort.catching[Throwable](CallContext.asSystem(component)(job.run())))
        .map {
          case Result.Success(n) => Log.info(s"Housekeeping: purged $n ${job.name}")
          case other             => Log.warn(s"Housekeeping: purging ${job.name} failed: $other")
        }
        .andThen(Async.sleep(job.every))
    }
