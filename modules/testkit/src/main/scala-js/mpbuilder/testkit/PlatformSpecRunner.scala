package mpbuilder.testkit

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.duration.FiniteDuration

private[testkit] object PlatformSpecRunner:
  def run(within: FiniteDuration, cleanup: () => Unit)(body: () => Any): Future[Any] =
    try
      body() match
        case f: Future[?] =>
          f.map(OxSpec.checkResult).andThen { case _ => cleanup() }
        case other =>
          OxSpec.checkResult(other)
          cleanup()
          Future.unit
    catch
      case t: Throwable =>
        cleanup()
        Future.failed(t)
