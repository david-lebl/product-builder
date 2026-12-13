package mpbuilder.ui.kit.components

import mpbuilder.testkit.ZSpec
import zio.*

object ToastStateSpec extends ZSpec:

  "ToastState" - {
    "auto-dismisses after the configured timeout" in {
      for
        toast  <- ToastState.init(timeout = 80.millis)
        _      <- toast.show("Saved")
        before <- toast.get
        _      <- ZIO.sleep(160.millis)
        after  <- toast.get
      yield
        assert(before == Some("Saved"))
        assert(after.isEmpty)
    }

    "resets the timeout when a new message replaces the current one" in {
      for
        toast <- ToastState.init(timeout = 120.millis)
        _     <- toast.show("First")
        _     <- ZIO.sleep(70.millis)
        _     <- toast.show("Second")
        _     <- ZIO.sleep(80.millis)
        mid   <- toast.get
        _     <- ZIO.sleep(100.millis)
        after <- toast.get
      yield
        assert(mid == Some("Second"))
        assert(after.isEmpty)
    }

    "dismisses immediately on manual dismiss without affecting a later toast" in {
      for
        toast <- ToastState.init(timeout = 100.millis)
        _     <- toast.show("First")
        _     <- toast.dismiss
        gone  <- toast.get
        _     <- ZIO.sleep(40.millis)
        _     <- toast.show("Second")
        _     <- ZIO.sleep(80.millis)
        still <- toast.get
        _     <- ZIO.sleep(80.millis)
        done  <- toast.get
      yield
        assert(gone.isEmpty)
        assert(still == Some("Second"))
        assert(done.isEmpty)
    }
  }
