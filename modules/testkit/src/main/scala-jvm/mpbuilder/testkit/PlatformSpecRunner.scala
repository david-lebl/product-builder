package mpbuilder.testkit

import ox.{supervised, timeout}

import scala.concurrent.Future
import scala.concurrent.duration.FiniteDuration
import scala.util.Try

private[testkit] object PlatformSpecRunner:
  def run(within: FiniteDuration, cleanup: () => Unit)(body: () => Any): Future[Any] =
    Future.fromTry(Try {
      try
        timeout(within) {
          supervised {
            OxSpec.checkResult(body())
          }
        }
      finally cleanup()
    })
