package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import kyo.{Signal as _, Var as _, *}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import kyo.test.*

class ToastStateSpec extends Test[Any]:

  "ToastState" - {
    "auto-dismisses after the configured timeout" in {
      for
        toast  <- ToastState.init(timeout = 80.millis)
        _      <- toast.show("Saved")
        before <- toast.get
        _      <- Async.sleep(160.millis)
        after  <- toast.get
      yield
        assert(before == Some("Saved"))
        assert(after.isEmpty)
    }

    "resets the timeout when a new message replaces the current one" in {
      for
        toast <- ToastState.init(timeout = 120.millis)
        _     <- toast.show("First")
        _     <- Async.sleep(70.millis)
        _     <- toast.show("Second")
        _     <- Async.sleep(80.millis)
        mid   <- toast.get
        _     <- Async.sleep(100.millis)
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
        _     <- Async.sleep(40.millis)
        _     <- toast.show("Second")
        _     <- Async.sleep(80.millis)
        still <- toast.get
        _     <- Async.sleep(80.millis)
        done  <- toast.get
      yield
        assert(gone.isEmpty)
        assert(still == Some("Second"))
        assert(done.isEmpty)
    }
  }
