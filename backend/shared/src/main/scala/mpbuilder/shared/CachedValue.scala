package mpbuilder.shared

import kyo.*

/** A lazily loaded, invalidatable in-process copy of one value (read-through cache).
  *
  * Built on Kyo's [[kyo.Cache]]: `Cache.memo` deduplicates concurrent loads but cannot be
  * invalidated, so this thin wrapper stores the in-flight [[Promise]] in a 1-entry [[Cache]]
  * and exposes [[invalidate]] via `cache.remove`.
  *
  *   - The first [[get]] runs `load`; later calls return the same value without running it again.
  *   - Concurrent callers during a load share that single in-flight load (no thundering herd).
  *   - [[invalidate]] drops the entry; the next [[get]] reloads. A load that was already running
  *     when [[invalidate]] was called still answers the callers waiting on it, but its result is
  *     never re-cached — so a write followed by an invalidation can't be overwritten by an older read.
  *   - A failed (panicking) load is not cached; the next [[get]] retries.
  *
  * Used to keep document-shaped configuration (catalog, pricelists, …) in memory between requests.
  * The cache is per-process: it is only coherent while every write goes through the same instance
  * (one application instance per database — the current deployment model).
  */
final class CachedValue[A] private (
    cache: Cache[Unit, Promise[A, Any]],
    load: => A < Async,
):

  def get(using Frame): A < Async =
    cache.get(()).map {
      case Present(promise) => promise.get
      case Absent           =>
        Promise.init[A, Any].map { promise =>
          cache.add((), promise).map { winner =>
            if winner.asInstanceOf[AnyRef] eq promise.asInstanceOf[AnyRef] then
              // The load runs in its own fiber so an interrupted caller can't leave waiters hanging.
              Fiber.initUnscoped(Abort.run[Throwable](load).map(settle(promise, _))).andThen(promise.get)
            else winner.get
          }
        }
    }

  private def settle(promise: Promise[A, Any], result: Result[Throwable, A])(using Frame): Unit < Sync =
    result match
      case Result.Success(a) => promise.completeDiscard(Result.succeed(a))
      case Result.Error(e)   =>
        cache
          .get(())
          .map {
            case Present(curr) if curr.asInstanceOf[AnyRef] eq promise.asInstanceOf[AnyRef] => cache.remove(())
            case _                                                                          => Kyo.unit
          }
          .andThen(promise.completeDiscard(Result.panic(e)))

  /** Drops the cached value (call after every write of the underlying data). */
  def invalidate(using Frame): Unit < Sync =
    cache.remove(())

object CachedValue:
  def init[A](load: => A < Async)(using Frame): CachedValue[A] < Sync =
    Cache.init[Unit, Promise[A, Any]](maxSize = 1).map(new CachedValue(_, load))
