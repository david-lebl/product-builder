package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.Signal
import mpbuilder.ui.kit.reactive.VarRef
import zio.*

/** Observable count of in-flight network requests, driving the global top progress bar.
  *
  * Transport-agnostic: the HTTP transport reports every exchange through [[track]] (or [[started]] / [[finished]]),
  * and the storefront / backoffice shells render [[inFlight]] through [[LoadingIndicators.networkBar]]. The counter
  * is decremented in a finalizer, so failed and interrupted requests are released exactly like successful ones.
  */
final class NetworkActivity private (counter: VarRef[Int]):

  /** Number of requests currently in flight (never negative). */
  def inFlight: Signal[Int] = counter.signal

  val started: UIO[Unit]  = counter.update(_ + 1)
  val finished: UIO[Unit] = counter.update(n => math.max(0, n - 1))

  /** Runs `effect` as one in-flight request: +1 before it starts, -1 once it completes, fails or is interrupted. */
  def track[R, E, A](effect: ZIO[R, E, A]): ZIO[R, E, A] =
    ZIO.acquireReleaseWith(started)(_ => finished)(_ => effect)

object NetworkActivity:

  def make: UIO[NetworkActivity] = ZIO.succeed(unsafeMake())

  /** Page-lifetime tracker for boot code that cannot sequence an effect (e.g. a client factory's default argument). */
  def unsafeMake(): NetworkActivity = new NetworkActivity(VarRef(0))
