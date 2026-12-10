package mpbuilder.ui.kit.task

import com.raquo.laminar.api.L.{*, given}
import kyo.{Signal as _, Var as _, *}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import kyo.test.*

class LoadersSpec extends Test[Any]:

  "Loaders" - {
    "latest loads the current key and settled waits for the load" in {
      for
        loaders <- Loaders.init
        key     <- Ref.init(1)
        out     <- AtomicRef.init(List.empty[Int])
        _       <- loaders.latest(key)(k => Async.sleep(20.millis).andThen(out.updateAndGet(k :: _).unit))
        _       <- loaders.settled
        first   <- out.get
        _       <- key.set(2)
        _       <- loaders.settled
        second  <- out.get
      yield
        assert(first == List(1))
        assert(second == List(2, 1))
    }

    "a key change interrupts the load still in flight, so its result is never published" in {
      for
        loaders <- Loaders.init
        key     <- Ref.init("stale")
        gate    <- Latch.init(1)
        started <- Latch.init(1)
        out     <- AtomicRef.init(List.empty[String])
        _       <- loaders.latest(key) { k =>
          if k == "stale" then started.release.andThen(gate.await).andThen(out.updateAndGet(k :: _).unit)
          else out.updateAndGet(k :: _).unit
        }
        _      <- started.await
        _      <- key.set("fresh")
        _      <- loaders.settled
        _      <- gate.release // the superseded load would publish now, had it not been interrupted
        _      <- Async.sleep(20.millis)
        result <- out.get
      yield assert(result == List("fresh"))
    }

    "loads die with the Scope that started them" in {
      for
        loaders <- Loaders.init
        key     <- Ref.init(1)
        started <- Latch.init(1)
        out     <- AtomicRef.init(0)
        _       <- Scope.run {
          loaders
            .latest(key)(_ => started.release.andThen(Async.sleep(50.millis)).andThen(out.set(1)))
            .andThen(started.await)
        }
        _      <- Async.sleep(100.millis)
        result <- out.get
        _      <- loaders.settled // nothing is left registered
      yield assert(result == 0)
    }

    "work observed inside a value's Scope stops when that value is superseded" in {
      for
        loaders <- Loaders.init
        outer   <- Ref.init("a")
        inner   <- Ref.init(0)
        seen    <- AtomicRef.init(List.empty[String])
        _       <- loaders.observe(outer) { o =>
          loaders.latest(inner)(i => seen.updateAndGet(s"$o$i" :: _).unit)
        }
        _      <- loaders.settled
        _      <- outer.set("b")
        _      <- loaders.settled
        _      <- inner.set(1)
        _      <- loaders.settled
        result <- seen.get
      yield
        // "a" stopped observing `inner` once "b" took over: only "b" reacts to the inner change
        assert(result.reverse == List("a0", "b0", "b1"))
    }

    "a failing load is logged and the next value still loads" in {
      for
        loaders <- Loaders.init
        key     <- Ref.init(0)
        out     <- AtomicRef.init(0)
        _       <- loaders.latest(key) { k =>
          if k == 0 then Sync.defer(throw new RuntimeException("boom")) else out.set(k)
        }
        _      <- loaders.settled
        _      <- key.set(1)
        _      <- loaders.settled
        result <- out.get
      yield assert(result == 1)
    }
  }
