package mpbuilder.shared

/** Single-threaded Scala.js read-through cache with manual invalidation. */
final class CachedValue[A] private (load: () => A):
  private var cached: Option[A] = None

  def get: A = cached match
    case Some(v) => v
    case None    =>
      val v = load()
      cached = Some(v)
      v

  def invalidate(): Unit = cached = None

object CachedValue:
  def init[A](load: => A): CachedValue[A] = new CachedValue(() => load)
