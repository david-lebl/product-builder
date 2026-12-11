package mpbuilder.shared

import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.testkit.*

import java.util.concurrent.atomic.AtomicInteger

class CachedValueSpec extends CESpec:

  "CachedValue" - {
    "loads once, serves from memory and reloads after invalidate" in {
      val loads = new AtomicInteger(0)
      for
        cache <- CachedValue.init(IO(loads.incrementAndGet()))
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
        cache   <- CachedValue.init(IO.sleep(50.millis) *> (IO(loads.incrementAndGet())))
        results <- (1 to 16).toList.parTraverse(_ => cache.get)
      yield
        assert(results.toSet == Set(1))
        assert(loads.get == 1)
    }

    "a load overtaken by invalidate is not cached" in {
      val loads = new AtomicInteger(0)
      for
        cache <- CachedValue.init(IO.sleep(50.millis) *> (IO(loads.incrementAndGet())))
        fiber <- cache.get.start
        _     <- IO.sleep(10.millis)
        _     <- cache.invalidate
        stale <- fiber.joinWithNever
        fresh <- cache.get
      yield
        assert(stale == 1)
        assert(fresh == 2)
    }

    "a failed load is not cached" in {
      val attempts = new AtomicInteger(0)
      for
        cache <- CachedValue.init(IO {
          if attempts.incrementAndGet() == 1 then throw new IllegalStateException("boom") else "ok"
        })
        first  <- cache.get.attempt
        second <- cache.get
      yield
        assert(first.isLeft)
        assert(second == "ok")
    }

    "a failing load overtaken by invalidate does not evict the newer entry" in {
      val attempts = new AtomicInteger(0)
      for
        cache <- CachedValue.init {
          val n = attempts.incrementAndGet()
          if n == 1 then IO.sleep(50.millis) *> (IO(throw new IllegalStateException("boom")))
          else IO(s"v$n")
        }
        f1    <- cache.get.attempt.start
        _     <- IO.sleep(10.millis)
        _     <- cache.invalidate
        v2    <- cache.get
        r1    <- f1.joinWithNever
        again <- cache.get
      yield
        assert(r1.isLeft)
        assert(v2 == "v2")
        assert(again == "v2")
        assert(attempts.get == 2)
    }
  }
