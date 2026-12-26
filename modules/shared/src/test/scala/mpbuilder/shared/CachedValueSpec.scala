package mpbuilder.shared

import kyo.*
import kyo.test.*

import java.util.concurrent.atomic.AtomicInteger

class CachedValueSpec extends Test[Any]:

  "CachedValue" - {
    "loads once, serves from memory and reloads after invalidate" in {
      val loads = new AtomicInteger(0)
      for
        cache <- CachedValue.init(Sync.defer(loads.incrementAndGet()))
        a     <- cache.get
        b     <- cache.get
        _     <- cache.invalidate
        c     <- cache.get
        d     <- cache.get
      yield
        assert((a, b, c, d) == (1, 1, 2, 2))
        assert(loads.get == 2)
    }

    "concurrent callers share one in-flight load" in {
      val loads = new AtomicInteger(0)
      for
        cache   <- CachedValue.init(Async.sleep(50.millis).andThen(Sync.defer(loads.incrementAndGet())))
        results <- Async.foreach(1 to 16, concurrency = 16)(_ => cache.get)
      yield
        assert(results.toSet == Set(1))
        assert(loads.get == 1)
    }

    "a load overtaken by invalidate is not cached" in {
      val loads = new AtomicInteger(0)
      for
        started <- Latch.init(1)
        gate    <- Latch.init(1)
        cache   <- CachedValue.init {
          val n = loads.incrementAndGet()
          if n == 1 then started.release.andThen(gate.await).andThen(n) else Sync.defer(n)
        }
        fiber <- Fiber.initUnscoped(cache.get)
        _     <- started.await // the first load is in flight
        _     <- cache.invalidate
        _     <- gate.release
        stale <- fiber.get
        fresh <- cache.get
      yield
        assert(stale == 1)
        assert(fresh == 2)
    }

    "a failed load is not cached" in {
      val attempts = new AtomicInteger(0)
      for
        cache <- CachedValue.init(Sync.defer {
          if attempts.incrementAndGet() == 1 then throw new IllegalStateException("boom") else "ok"
        })
        first  <- Abort.run[Throwable](cache.get)
        second <- cache.get
      yield
        assert(first.isPanic || first.isFailure)
        assert(second == "ok")
    }

    "a failing load overtaken by invalidate does not evict the newer entry" in {
      val attempts = new AtomicInteger(0)
      for
        started <- Latch.init(1)
        gate    <- Latch.init(1)
        cache   <- CachedValue.init {
          val n = attempts.incrementAndGet()
          if n == 1 then
            started.release.andThen(gate.await).andThen(Sync.defer(throw new IllegalStateException("boom")))
          else Sync.defer(s"v$n")
        }
        f1    <- Fiber.initUnscoped(Abort.run[Throwable](cache.get))
        _     <- started.await // the first load is in flight
        _     <- cache.invalidate
        v2    <- cache.get
        _     <- gate.release  // now let the overtaken load fail
        r1    <- f1.get
        again <- cache.get
      yield
        assert(r1.isPanic || r1.isFailure)
        assert(v2 == "v2")
        assert(again == "v2")
        assert(attempts.get == 2)
    }
  }
