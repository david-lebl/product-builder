package mpbuilder.shared

import mpbuilder.testkit.*
import ox.{fork, par, supervised}

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import scala.util.Try

class CachedValueSpec extends OxSpec:

  "CachedValue" - {
    "loads once, serves from memory and reloads after invalidate" in {
      val loads = new AtomicInteger(0)
      val cache = CachedValue.init(loads.incrementAndGet())
      val a     = cache.get
      val b     = cache.get
      cache.invalidate()
      val c = cache.get
      val d = cache.get
      assert((a, b, c, d) == (1, 1, 2, 2))
      assert(loads.get == 2)
    }

    "concurrent callers share one in-flight load" in {
      val loads = new AtomicInteger(0)
      val cache = CachedValue.init {
        Thread.sleep(50)
        loads.incrementAndGet()
      }
      val results = par((1 to 16).map(_ => () => cache.get))
      assert(results.toSet == Set(1))
      assert(loads.get == 1)
    }

    "a load overtaken by invalidate is not cached" in {
      val loads   = new AtomicInteger(0)
      val started = new CountDownLatch(1)
      val release = new CountDownLatch(1)
      val cache   = CachedValue.init {
        val n = loads.incrementAndGet()
        if n == 1 then
          started.countDown()
          release.await()
        n
      }
      supervised {
        val fiber = fork(cache.get)
        started.await()
        cache.invalidate()
        release.countDown()
        val stale = fiber.join()
        val fresh = cache.get
        assert(stale == 1)
        assert(fresh == 2)
      }
    }

    "a failed load is not cached" in {
      val attempts = new AtomicInteger(0)
      val cache    = CachedValue.init {
        if attempts.incrementAndGet() == 1 then throw new IllegalStateException("boom") else "ok"
      }
      val first  = Try(cache.get)
      val second = cache.get
      assert(first.isFailure)
      assert(second == "ok")
    }

    "a failing load overtaken by invalidate does not evict the newer entry" in {
      val attempts = new AtomicInteger(0)
      val started  = new CountDownLatch(1)
      val release  = new CountDownLatch(1)
      val cache    = CachedValue.init {
        val n = attempts.incrementAndGet()
        if n == 1 then
          started.countDown()
          release.await()
          throw new IllegalStateException("boom")
        else s"v$n"
      }
      supervised {
        val f1 = fork(Try(cache.get))
        started.await()
        cache.invalidate()
        val v2 = cache.get
        release.countDown()
        val r1    = f1.join()
        val again = cache.get
        assert(r1.isFailure)
        assert(v2 == "v2")
        assert(again == "v2")
        assert(attempts.get == 2)
      }
    }
  }
