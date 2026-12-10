package mpbuilder.ui.kit.components

import kyo.*

/** Observable count of in-flight network requests, driving the global top progress bar.
  *
  * DOM-free and transport-agnostic: the HTTP client wraps every exchange in [[track]], and the storefront /
  * backoffice shells render [[inFlight]] through [[LoadingIndicators.networkBar]]. The counter is decremented in a
  * `Sync.ensure` finalizer, so failed, aborted and interrupted requests are released exactly like successful ones.
  */
final class NetworkActivity private (counter: SignalRef[Int]):

  /** Number of requests currently in flight (never negative). */
  def inFlight: Signal[Int] = counter

  /** Runs `eff` as one in-flight request: +1 before it starts, -1 once it completes, fails or is interrupted. */
  def track[A, S](eff: => A < S)(using Frame): A < (S & Sync) =
    counter.updateAndGet(_ + 1).andThen(Sync.ensure(counter.updateAndGet(n => math.max(0, n - 1)).unit)(eff))

object NetworkActivity:

  def init(using Frame): NetworkActivity < Sync =
    Signal.initRef(0).map(new NetworkActivity(_))

  /** Page-lifetime tracker for boot code that cannot sequence an effect (e.g. a client factory's default argument). */
  def unsafeInit()(using AllowUnsafe): NetworkActivity =
    new NetworkActivity(Signal.SignalRef.Unsafe.init(0).safe)
