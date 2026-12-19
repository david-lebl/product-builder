package mpbuilder.ui.kit.components

import mpbuilder.testkit.OxSpec
import mpbuilder.ui.kit.reactive.UiRuntime

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.duration.*

class ToastStateSpec extends OxSpec:

  "ToastState" - {
    "auto-dismisses after the configured timeout" in {
      val toast = ToastState.make(timeout = 80.millis)
      toast.show("Saved")
      val before = toast.get
      for _ <- UiRuntime.delay(160)
      yield
        assert(before == Some("Saved"))
        assert(toast.get.isEmpty)
    }

    "resets the timeout when a new message replaces the current one" in {
      val toast = ToastState.make(timeout = 120.millis)
      toast.show("First")
      for
        _ <- UiRuntime.delay(70)
        _ = toast.show("Second")
        _ <- UiRuntime.delay(80)
        mid = toast.get
        _ <- UiRuntime.delay(100)
      yield
        assert(mid == Some("Second"))
        assert(toast.get.isEmpty)
    }

    "dismisses immediately on manual dismiss without affecting a later toast" in {
      val toast = ToastState.make(timeout = 100.millis)
      toast.show("First")
      toast.dismiss
      val gone = toast.get
      for
        _ <- UiRuntime.delay(40)
        _ = toast.show("Second")
        _ <- UiRuntime.delay(80)
        still = toast.get
        _ <- UiRuntime.delay(80)
      yield
        assert(gone.isEmpty)
        assert(still == Some("Second"))
        assert(toast.get.isEmpty)
    }
  }
