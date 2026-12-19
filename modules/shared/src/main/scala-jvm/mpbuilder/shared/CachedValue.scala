package mpbuilder.shared

import java.util.concurrent.{CompletableFuture, ExecutionException}
import java.util.concurrent.atomic.AtomicReference
import scala.util.control.NonFatal

/** A lazily loaded, invalidatable in-process copy of one value (read-through cache).
  *
  *   - The first [[get]] runs `load`; later calls return the same value without running it again.
  *   - Concurrent callers during a load share that single in-flight load (no thundering herd).
  *   - [[invalidate]] drops the slot; the next [[get]] reloads. A load already running when [[invalidate]] is called
  *     still answers its waiters and never overwrites a newer entry.
  *   - A failed load is not cached; the next [[get]] retries.
  */
final class CachedValue[A] private (load: () => A):
  private val slot = new AtomicReference[CompletableFuture[A]](null)

  def get: A =
    val existing = slot.get()
    if existing != null then await(existing)
    else
      val fresh = new CompletableFuture[A]()
      if slot.compareAndSet(null, fresh) then
        // Run on a dedicated virtual thread so interrupting one caller does not leave other waiters hanging.
        val _ = Thread.ofVirtual().start { () =>
          try
            val value = load()
            val _     = fresh.complete(value)
          catch
            case t: Throwable =>
              val _ = slot.compareAndSet(fresh, null)
              val _ = fresh.completeExceptionally(t)
        }
        await(fresh)
      else get

  private def await(cf: CompletableFuture[A]): A =
    try cf.get()
    catch
      case e: ExecutionException if e.getCause != null => throw e.getCause
      case NonFatal(e)                                 => throw e

  /** Drops the cached value (call after every write of the underlying data). */
  def invalidate(): Unit = slot.set(null)

object CachedValue:
  def init[A](load: => A): CachedValue[A] = new CachedValue(() => load)
