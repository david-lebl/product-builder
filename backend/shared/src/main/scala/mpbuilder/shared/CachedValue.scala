package mpbuilder.shared

import kyo.*

import java.util.concurrent.atomic.AtomicReference

/** A lazily loaded, invalidatable in-process copy of one value (read-through cache).
  *
  *   - The first [[get]] runs `load`; later calls return the same value without running it again.
  *   - Concurrent callers during a load share that single in-flight load (no thundering herd).
  *   - [[invalidate]] drops the value; the next [[get]] reloads. A load that was already running when
  *     [[invalidate]] was called still answers the callers that were waiting on it, but its result is
  *     never cached — so a write followed by an invalidation can't be overwritten by an older read.
  *   - A failed (panicking) load is not cached; the next [[get]] retries.
  *
  * Used to keep document-shaped configuration (catalog, pricelists, …) in memory between requests.
  * The cache is per-process: it is only coherent while every write goes through the same instance
  * (one application instance per database — the current deployment model).
  */
final class CachedValue[A] private (load: => A < Async):

  /** The current generation's (possibly still running) load, or `null` when nothing is cached. */
  private val current = new AtomicReference[Fiber.Promise.Unsafe[A, Any] | Null](null)

  def get(using Frame): A < Async =
    Sync.Unsafe.defer {
      val cached = current.get()
      if cached != null then cached.nn.safe.get
      else
        val promise = Fiber.Promise.Unsafe.init[A, Any]()
        if current.compareAndSet(null, promise) then
          // The load runs in its own fiber so an interrupted caller can't leave waiters hanging.
          Fiber.initUnscoped(Abort.run[Throwable](load).map(settle(promise, _))).andThen(promise.safe.get)
        else get
    }

  private def settle(promise: Fiber.Promise.Unsafe[A, Any], result: Result[Throwable, A])(using Frame): Unit < Sync =
    Sync.Unsafe.defer {
      result match
        case Result.Success(a) => promise.completeDiscard(Result.succeed(a))
        case Result.Error(e)   =>
          val _ = current.compareAndSet(promise, null) // never cache a failure
          promise.completeDiscard(Result.panic(e))
    }

  /** Drops the cached value (call after every write of the underlying data). */
  def invalidate(using Frame): Unit < Sync =
    Sync.defer(current.set(null))

object CachedValue:
  def apply[A](load: => A < Async): CachedValue[A] = new CachedValue(load)
