package mpbuilder.ui.ports

import cats.effect.IO

/** Count of in-flight network requests, driving the global top progress bar.
  *
  * DOM-free and transport-agnostic: the HTTP client wraps every exchange in [[track]], and the storefront /
  * backoffice shells [[subscribe]] a Laminar `Var` to it (`LoadingIndicators.networkBar`). The counter is decremented
  * in a `guarantee` finalizer, so failed and cancelled requests are released exactly like successful ones.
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

  /** Runs `eff` as one in-flight request: +1 before it starts, -1 once it completes, fails or is cancelled. */
  def track[A](eff: IO[A]): IO[A] =
    IO.uncancelable(poll => IO(bump(1)) *> poll(eff).guarantee(IO(bump(-1))))

  private def bump(delta: Int): Unit =
    val (now, targets) = synchronized {
      count = math.max(0, count + delta)
      (count, listeners)
    }
    targets.foreach(_(now))
