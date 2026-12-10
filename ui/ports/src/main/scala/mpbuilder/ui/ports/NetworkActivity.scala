package mpbuilder.ui.ports

import kyo.*

/** Count of in-flight network requests, driving the global top progress bar.
  *
  * DOM-free and transport-agnostic: the HTTP client wraps every exchange in [[track]], and the storefront /
  * backoffice shells [[subscribe]] a Laminar `Var` to it (`LoadingIndicators.networkBar`). The counter is decremented
  * in a `Sync.ensure` finalizer, so failed, aborted and interrupted requests are released exactly like successful ones.
  */
final class NetworkActivity:

  private var count: Int                     = 0
  private var listeners: Vector[Int => Unit] = Vector.empty

  /** Number of requests currently in flight (never negative). */
  def inFlight: Int = synchronized(count)

  /** Calls `listener` with the current count and on every change; returns how to stop. */
  def subscribe(listener: Int => Unit): () => Unit =
    val now = synchronized {
      listeners = listeners :+ listener
      count
    }
    listener(now)
    () => synchronized { listeners = listeners.filterNot(_ eq listener) }

  /** Runs `eff` as one in-flight request: +1 before it starts, -1 once it completes, fails or is interrupted. */
  def track[A, S](eff: => A < S)(using Frame): A < (S & Sync) =
    Sync.defer(bump(1)).andThen(Sync.ensure(Sync.defer(bump(-1)))(eff))

  private def bump(delta: Int): Unit =
    val (now, targets) = synchronized {
      count = math.max(0, count + delta)
      (count, listeners)
    }
    targets.foreach(_(now))
