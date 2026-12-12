package mpbuilder.ui.kit.task

import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.reactive.VarRef
import zio.*

object LoadersSpec extends ZSpec:

  "Loaders" - {
    "latest loads the current key and settled waits for the load" in {
      for
        loaders <- Loaders.make
        key = VarRef(1)
        out    <- Ref.make(List.empty[Int])
        _      <- loaders.latest(key)(k => ZIO.sleep(20.millis) *> out.update(k :: _))
        _      <- loaders.settled
        first  <- out.get
        _      <- key.set(2)
        _      <- loaders.settled
        second <- out.get
      yield
        assert(first == List(1))
        assert(second == List(2, 1))
    }

    "a key change interrupts the load still in flight, so its result is never published" in {
      for
        loaders <- Loaders.make
        key = VarRef("stale")
        gate    <- Promise.make[Nothing, Unit]
        started <- Promise.make[Nothing, Unit]
        out     <- Ref.make(List.empty[String])
        _       <- loaders.latest(key) { k =>
          if k == "stale" then started.succeed(()) *> gate.await *> out.update(k :: _)
          else out.update(k :: _)
        }
        _      <- started.await
        _      <- key.set("fresh")
        _      <- loaders.settled
        _      <- gate.succeed(()) // the superseded load would publish now, had it not been interrupted
        _      <- ZIO.sleep(20.millis)
        result <- out.get
      yield assert(result == List("fresh"))
    }

    "loads die with the Scope that started them" in {
      for
        loaders <- Loaders.make
        key = VarRef(1)
        started <- Promise.make[Nothing, Unit]
        out     <- Ref.make(0)
        _       <- ZIO.scoped {
          loaders.latest(key)(_ => started.succeed(()) *> ZIO.sleep(50.millis) *> out.set(1)) *> started.await
        }
        _      <- ZIO.sleep(100.millis)
        result <- out.get
        _      <- loaders.settled // nothing is left registered
      yield assert(result == 0)
    }

    "work observed inside a value's Scope stops when that value is superseded" in {
      for
        loaders <- Loaders.make
        outer = VarRef("a")
        inner = VarRef(0)
        seen   <- Ref.make(List.empty[String])
        _      <- loaders.observe(outer)(o => loaders.latest(inner)(i => seen.update(s"$o$i" :: _)))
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
        loaders <- Loaders.make
        key = VarRef(0)
        out    <- Ref.make(0)
        _      <- loaders.latest(key)(k => if k == 0 then ZIO.die(new RuntimeException("boom")) else out.set(k))
        _      <- loaders.settled
        _      <- key.set(1)
        _      <- loaders.settled
        result <- out.get
      yield assert(result == 1)
    }
  }
