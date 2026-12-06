package mpbuilder.shared

import kyo.*

/** A lazily loaded, invalidatable in-process copy of one value (read-through cache).
  *
  * Stores the in-flight or completed [[Promise]] in a single Kyo [[AtomicRef]] (rather than
  * `kyo.Cache`, whose `Cache.memo` has no invalidation API and whose bounded CLOCK eviction can
  * evict a freshly inserted entry when `maxSize = 1`).
  *
  *   - The first [[get]] runs `load`; later calls return the same value without running it again.
  *   - Concurrent callers during a load share that single in-flight load (no thundering herd).
  *   - [[invalidate]] drops the slot; the next [[get]] reloads. A load that was already running
  *     when [[invalidate]] was called still answers its waiters, and never overwrites or evicts a
  *     newer entry.
  *   - A failed (panicking) load is not cached; the next [[get]] retries.
  *
  * Used to keep document-shaped configuration (catalog, pricelists, …) in memory between requests.
  * The cache is per-process: it is only coherent while every write goes through the same instance
  * (one application instance per database — the current deployment model).
  */
final class CachedValue[A] private (
    slot: AtomicRef[Maybe[Promise[A, Any]]],
    load: => A < Async
):

  def get(using Frame): A < Async =
    slot.get.map {
      case Present(promise) => promise.get
      case Absent           =>
        Promise.init[A, Any].map { fresh =>
          // If the winning caller is interrupted before the loader fiber starts, drop `fresh` so callers never hang.
          AtomicBoolean.init(false).map { started =>
            val target: Promise[A, Any] < Sync =
              Sync.ensure(started.get.map(if _ then Kyo.unit else clearSlot(fresh))) {
                slot
                  .updateAndGet {
                    case Absent   => Present(fresh)
                    case existing => existing
                  }
                  .map {
                    case Present(winner) if winner.asInstanceOf[AnyRef] eq fresh.asInstanceOf[AnyRef] =>
                      // The load runs in its own fiber so an interrupted caller can't leave waiters hanging.
                      Fiber
                        .initUnscoped(Abort.run[Throwable](load).map(settle(fresh, _)))
                        .andThen(started.set(true))
                        .andThen(fresh)
                    case Present(winner) => winner
                    case Absent          => fresh // unreachable: updateAndGet always yields Present
                  }
              }
            target.map(_.get)
          }
        }
    }

  private def settle(promise: Promise[A, Any], result: Result[Throwable, A])(using Frame): Unit < Sync =
    result match
      case Result.Success(a) => promise.completeDiscard(Result.succeed(a))
      case Result.Error(e)   => clearSlot(promise).andThen(promise.completeDiscard(Result.panic(e)))

  private def clearSlot(promise: Promise[A, Any])(using Frame): Unit < Sync =
    slot
      .updateAndGet {
        case Present(curr) if curr.asInstanceOf[AnyRef] eq promise.asInstanceOf[AnyRef] => Absent
        case other                                                                      => other
      }
      .unit

  /** Drops the cached value (call after every write of the underlying data). */
  def invalidate(using Frame): Unit < Sync =
    slot.set(Absent)

object CachedValue:
  def init[A](load: => A < Async)(using Frame): CachedValue[A] < Sync =
    AtomicRef.init[Maybe[Promise[A, Any]]](Absent).map(new CachedValue(_, load))
