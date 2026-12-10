package mpbuilder.shared

import zio.*

/** A lazily loaded, invalidatable in-process copy of one value (read-through cache).
  *
  * Stores the in-flight or completed [[Promise]] in a single [[Ref]].
  *
  *   - The first [[get]] runs `load`; later calls return the same value without running it again.
  *   - Concurrent callers during a load share that single in-flight load (no thundering herd).
  *   - [[invalidate]] drops the slot; the next [[get]] reloads. A load that was already running
  *     when [[invalidate]] was called still answers its waiters, and never overwrites or evicts a
  *     newer entry.
  *   - A failed (dying) load is not cached; the next [[get]] retries.
  *
  * Used to keep document-shaped configuration (catalog, pricelists, …) in memory between requests.
  * The cache is per-process: it is only coherent while every write goes through the same instance
  * (one application instance per database — the current deployment model).
  */
final class CachedValue[A] private (
    slot: Ref[Option[Promise[Nothing, A]]],
    load: => UIO[A]
):

  def get: UIO[A] =
    slot.get.flatMap {
      case Some(promise) => promise.await
      case None          =>
        Promise.make[Nothing, A].flatMap { fresh =>
          ZIO.uninterruptibleMask { restore =>
            slot
              .modify {
                case None     => (true, Some(fresh))
                case existing => (false, existing)
              }
              .flatMap { won =>
                if won then
                  // The load runs in its own daemon fiber so an interrupted caller can't leave waiters hanging.
                  load.exit
                    .flatMap(settle(fresh, _))
                    .forkDaemon
                    .zipRight(restore(fresh.await))
                else restore(get)
              }
          }
        }
    }

  private def settle(promise: Promise[Nothing, A], exit: Exit[Nothing, A]): UIO[Unit] =
    exit match
      case Exit.Success(a)     => promise.succeed(a).unit
      case Exit.Failure(cause) => clearSlot(promise) *> promise.failCause(cause).unit

  private def clearSlot(promise: Promise[Nothing, A]): UIO[Unit] =
    slot.update {
      case Some(curr) if curr eq promise => None
      case other                         => other
    }

  /** Drops the cached value (call after every write of the underlying data). */
  def invalidate: UIO[Unit] = slot.set(None)

object CachedValue:
  def init[A](load: => UIO[A]): UIO[CachedValue[A]] =
    Ref.make[Option[Promise[Nothing, A]]](None).map(new CachedValue(_, load))
