package mpbuilder.shared

import kyo.*
import kyo.test.*

import java.util.concurrent.atomic.AtomicInteger

class CachedValueSpec extends Test[Any]:

  "CachedValue" - {
    "loads once, serves from memory and reloads after invalidate" in {
      val loads = new AtomicInteger(0)
      val cache = CachedValue(Sync.defer(loads.incrementAndGet()))
      for
        a <- cache.get
        b <- cache.get
        _ <- cache.invalidate
        c <- cache.get
        d <- cache.get
      yield
        assert((a, b, c, d) == (1, 1, 2, 2))
        assert(loads.get == 2)
    }

    "concurrent callers share one in-flight load" in {
      val loads = new AtomicInteger(0)
      val cache = CachedValue(Async.sleep(50.millis).andThen(Sync.defer(loads.incrementAndGet())))
      Async.foreach(1 to 16, concurrency = 16)(_ => cache.get).map { results =>
        assert(results.toSet == Set(1))
        assert(loads.get == 1)
      }
    }

    "a load overtaken by invalidate is not cached" in {
      val loads = new AtomicInteger(0)
      val cache = CachedValue(Async.sleep(50.millis).andThen(Sync.defer(loads.incrementAndGet())))
      for
        fiber <- Fiber.initUnscoped(cache.get)
        _     <- Async.sleep(10.millis)
        _     <- cache.invalidate
        stale <- fiber.get
        fresh <- cache.get
      yield
        assert(stale == 1)
        assert(fresh == 2)
    }

    "a failed load is not cached" in {
      val attempts = new AtomicInteger(0)
      val cache = CachedValue(Sync.defer {
        if attempts.incrementAndGet() == 1 then throw new IllegalStateException("boom") else "ok"
      })
      for
        first  <- Abort.run[Throwable](cache.get)
        second <- cache.get
      yield
        assert(first.isPanic || first.isFailure)
        assert(second == "ok")
    }
  }
