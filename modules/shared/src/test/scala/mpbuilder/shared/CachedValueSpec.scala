package mpbuilder.shared

import zio.*
import mpbuilder.testkit.ZSpec

import java.util.concurrent.atomic.AtomicInteger

object CachedValueSpec extends ZSpec:

  "CachedValue" - {
    "loads once, serves from memory and reloads after invalidate" in {
      val loads = new AtomicInteger(0)
      for
        cache <- CachedValue.init(ZIO.succeed(loads.incrementAndGet()))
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
        cache   <- CachedValue.init(ZIO.sleep(50.millis).zipRight(ZIO.succeed(loads.incrementAndGet())))
        results <- ZIO.foreachPar(1 to 16)(_ => cache.get).withParallelism(16)
      yield
        assert(results.toSet == Set(1))
        assert(loads.get == 1)
    }

    "a load overtaken by invalidate is not cached" in {
      val loads = new AtomicInteger(0)
      for
        cache <- CachedValue.init(ZIO.sleep(50.millis).zipRight(ZIO.succeed(loads.incrementAndGet())))
        fiber <- cache.get.forkDaemon
        _     <- ZIO.sleep(10.millis)
        _     <- cache.invalidate
        stale <- fiber.join
        fresh <- cache.get
      yield
        assert(stale == 1)
        assert(fresh == 2)
    }

    "a failed load is not cached" in {
      val attempts = new AtomicInteger(0)
      for
        cache <- CachedValue.init(ZIO.succeed {
          if attempts.incrementAndGet() == 1 then throw new IllegalStateException("boom") else "ok"
        })
        first  <- cache.get.exit
        second <- cache.get
      yield
        assert(first.isFailure)
        assert(second == "ok")
    }

    "a failing load overtaken by invalidate does not evict the newer entry" in {
      val attempts = new AtomicInteger(0)
      for
        cache <- CachedValue.init {
          val n = attempts.incrementAndGet()
          if n == 1 then ZIO.sleep(50.millis).zipRight(ZIO.succeed(throw new IllegalStateException("boom")))
          else ZIO.succeed(s"v$n")
        }
        f1    <- cache.get.exit.forkDaemon
        _     <- ZIO.sleep(10.millis)
        _     <- cache.invalidate
        v2    <- cache.get
        r1    <- f1.join
        again <- cache.get
      yield
        assert(r1.isFailure)
        assert(v2 == "v2")
        assert(again == "v2")
        assert(attempts.get == 2)
    }
  }
