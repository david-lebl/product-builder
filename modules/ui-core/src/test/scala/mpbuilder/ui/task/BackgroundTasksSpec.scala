package mpbuilder.ui.task

import kyo.*
import kyo.test.*
import mpbuilder.shared.*

class BackgroundTasksSpec extends Test[Any]:

  "BackgroundTasks" - {
    "start returns immediately while the run waits on a slow load, and settled waits for it" in {
      for
        tasks <- BackgroundTasks.init[String]
        gate  <- Latch.init(1)
        out   <- AtomicRef.init(Option.empty[String])
        _     <- Async.timeout(2.seconds)(tasks.start("k")(run => gate.await.andThen(run.publish(out.set(Some("loaded"))))))
        mid   <- out.get
        _     <- gate.release
        _     <- tasks.settled
        after <- out.get
      yield
        assert(mid.isEmpty)
        assert(after.contains("loaded"))
    }

    "a superseded run cannot publish its late result over the newer one" in {
      for
        tasks    <- BackgroundTasks.init[String]
        started  <- Latch.init(1)
        gate     <- Latch.init(1)
        finished <- Latch.init(1)
        out      <- AtomicRef.init(List.empty[String])
        // Uninterruptible, so only the generation guard (not the interrupt) can keep the stale result out.
        _ <- tasks.start("k") { run =>
               Async.uninterruptible(
                 started.release
                   .andThen(gate.await)
                   .andThen(run.publish(out.update("stale" :: _)))
                   .andThen(finished.release)
               )
             }
        _     <- started.await
        _     <- tasks.start("k")(run => run.publish(out.update("fresh" :: _)))
        _     <- gate.release
        _     <- finished.await
        _     <- tasks.settled
        after <- out.get
      yield assert(after == List("fresh"))
    }

    "cancel drops the in-flight result; other keys are independent" in {
      for
        tasks    <- BackgroundTasks.init[String]
        started  <- Latch.init(1)
        gate     <- Latch.init(1)
        finished <- Latch.init(1)
        out      <- AtomicRef.init(Set.empty[String])
        _ <- tasks.start("a") { run =>
               Async.uninterruptible(
                 started.release.andThen(gate.await).andThen(run.publish(out.update(_ + "a"))).andThen(finished.release)
               )
             }
        _     <- tasks.start("b")(run => run.publish(out.update(_ + "b")))
        _     <- started.await
        _     <- tasks.cancel("a")
        _     <- gate.release
        _     <- finished.await
        _     <- tasks.settled
        after <- out.get
      yield assert(after == Set("b"))
    }

    "a failing run is contained: later runs of the slot still work" in {
      for
        tasks <- BackgroundTasks.init[String]
        out   <- AtomicRef.init(0)
        _     <- tasks.start("k")(_ => Sync.defer(throw new RuntimeException("boom")))
        _     <- tasks.settled
        _     <- tasks.start("k")(run => run.publish(out.set(1)))
        _     <- tasks.settled
        after <- out.get
      yield assert(after == 1)
    }
  }
