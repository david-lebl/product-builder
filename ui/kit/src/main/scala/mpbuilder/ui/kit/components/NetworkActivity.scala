package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.Signal
import mpbuilder.ui.kit.reactive.VarRef

import scala.concurrent.{ExecutionContext, Future}

/** Observable count of in-flight network requests, driving the global top progress bar.
  *
  * Transport-agnostic: the HTTP transport reports every exchange through [[track]] (or [[started]] / [[finished]]),
  * and the storefront / backoffice shells render [[inFlight]] through [[LoadingIndicators.networkBar]].
  */
final class NetworkActivity private (counter: VarRef[Int]):

  /** Number of requests currently in flight (never negative). */
  def inFlight: Signal[Int] = counter.signal

  def started(): Unit  = counter.update(_ + 1)
  def finished(): Unit = counter.update(n => math.max(0, n - 1))

  /** Runs `block` as one in-flight request: +1 before it starts, -1 once it completes or fails (including when `block`
    * returns a `Future`).
    */
  def track[A](block: => A): A =
    started()
    try
      val res = block
      res match
        case f: Future[?] => f.onComplete(_ => finished())(using ExecutionContext.parasitic)
        case _            => finished()
      res
    catch
      case e: Throwable =>
        finished()
        throw e

object NetworkActivity:
  def make(): NetworkActivity = new NetworkActivity(VarRef(0))
