package mpbuilder.ui.kit.task

import cats.effect.IO
import cats.effect.std.CountDownLatch
import scala.concurrent.duration.DurationInt
import mpbuilder.ui.kit.state.Ref
import mpbuilder.testkit.CESpec

class LoadersSpec extends CESpec:

  "Loaders" - {
    "latest loads the current key and settled waits for the load" in {
      for
        loaders <- Loaders.init.scoped
        key     <- Ref.init(1)
        out     <- IO.ref(List.empty[Int])
        _       <- loaders.latest(key)(k => IO.sleep(20.millis) *> out.update(k :: _)).scoped
        _       <- loaders.settled
        first   <- out.get
        _       <- key.set(2)
        _       <- loaders.settled
        second  <- out.get
      yield
        assert(first == List(1))
        assert(second == List(2, 1))
    }

    "a key change cancels the load still in flight, so its result is never published" in {
      for
        loaders <- Loaders.init.scoped
        key     <- Ref.init("stale")
        gate    <- CountDownLatch[IO](1)
        started <- CountDownLatch[IO](1)
        out     <- IO.ref(List.empty[String])
        _       <- loaders
          .latest(key) { k =>
            if k == "stale" then started.release *> gate.await *> out.update(k :: _)
            else out.update(k :: _)
          }
          .scoped
        _      <- started.await
        _      <- key.set("fresh")
        _      <- loaders.settled
        _      <- gate.release // the superseded load would publish now, had it not been cancelled
        _      <- IO.sleep(20.millis)
        result <- out.get
      yield assert(result == List("fresh"))
    }

    "loads die with the scope that started them" in {
      for
        loaders <- Loaders.init.scoped
        key     <- Ref.init(1)
        started <- CountDownLatch[IO](1)
        out     <- IO.ref(0)
        _      <- loaders.latest(key)(_ => started.release *> IO.sleep(50.millis) *> out.set(1)).use(_ => started.await)
        _      <- IO.sleep(100.millis)
        result <- out.get
        _      <- loaders.settled // nothing is left registered
      yield assert(result == 0)
    }

    "work observed inside a value's scope stops when that value is superseded" in {
      for
        loaders <- Loaders.init.scoped
        outer   <- Ref.init("a")
        inner   <- Ref.init(0)
        seen    <- IO.ref(List.empty[String])
        _       <- loaders.observe(outer)(o => loaders.latest(inner)(i => seen.update(s"$o$i" :: _))).scoped
        _       <- loaders.settled
        _       <- outer.set("b")
        _       <- loaders.settled
        _       <- inner.set(1)
        _       <- loaders.settled
        result  <- seen.get
      yield
        // "a" stopped observing `inner` once "b" took over: only "b" reacts to the inner change
        assert(result.reverse == List("a0", "b0", "b1"))
    }

    "a failing load is logged and the next value still loads" in {
      for
        loaders <- Loaders.init.scoped
        key     <- Ref.init(0)
        out     <- IO.ref(0)
        _       <- loaders
          .latest(key) { k =>
            if k == 0 then IO.raiseError(new RuntimeException("boom")) else out.set(k)
          }
          .scoped
        _      <- loaders.settled
        _      <- key.set(1)
        _      <- loaders.settled
        result <- out.get
      yield assert(result == 1)
    }
  }
