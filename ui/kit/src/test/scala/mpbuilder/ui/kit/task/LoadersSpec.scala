package mpbuilder.ui.kit.task

import mpbuilder.testkit.OxSpec
import mpbuilder.ui.kit.reactive.{UiRuntime, UiScope, VarRef}

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Promise

class LoadersSpec extends OxSpec:

  private def newScope(): UiScope = autoClose(new UiScope)

  "Loaders" - {
    "latest loads the current key and settled waits for the load" in {
      given UiScope = newScope()
      val loaders   = Loaders.make()
      val key       = VarRef(1)
      var out       = List.empty[Int]
      loaders.latest(key)(k => UiRuntime.delay(20).map(_ => out = k :: out))
      for
        _ <- loaders.settled
        first = out
        _ = key.set(2)
        _ <- loaders.settled
        second = out
      yield
        assert(first == List(1))
        assert(second == List(2, 1))
    }

    "a key change closes the superseded load's scope, so its result is never published" in {
      given UiScope = newScope()
      val loaders   = Loaders.make()
      val key       = VarRef("stale")
      val gate      = Promise[Unit]()
      val started   = Promise[Unit]()
      var out       = List.empty[String]
      loaders.latest(key) { k =>
        val s = summon[UiScope]
        if k == "stale" then
          val _ = started.trySuccess(())
          gate.future.map { _ =>
            if !s.isClosed then out = k :: out
          }
        else out = k :: out
      }
      for
        _ <- started.future
        _ = key.set("fresh")
        _ <- loaders.settled
        _ = { val _ = gate.trySuccess(()) }
        _ <- UiRuntime.delay(20)
      yield assert(out == List("fresh"))
    }

    "loads stop observing and their scope closes when the parent scope closes" in {
      val loaders = Loaders.make()
      val key     = VarRef(1)
      val started = Promise[Unit]()
      var out     = 0
      val child   = new UiScope
      loaders.latest(key) { _ =>
        val s = summon[UiScope]
        val _ = started.trySuccess(())
        UiRuntime.delay(50).map { _ =>
          if !s.isClosed then out = 1
        }
      }(using child)
      for
        _ <- started.future
        _ = child.close()
        _ <- UiRuntime.delay(100)
        result = out
        _ <- loaders.settled
      yield assert(result == 0)
    }

    "work observed inside a value's scope stops when that value is superseded" in {
      given UiScope = newScope()
      val loaders   = Loaders.make()
      val outer     = VarRef("a")
      val inner     = VarRef(0)
      var seen      = List.empty[String]
      loaders.observe(outer)(o => loaders.latest(inner)(i => seen = s"$o$i" :: seen))
      for
        _ <- loaders.settled
        _ = outer.set("b")
        _ <- loaders.settled
        _ = inner.set(1)
        _ <- loaders.settled
      yield assert(seen.reverse == List("a0", "b0", "b1"))
    }

    "a failing load is logged and the next value still loads" in {
      given UiScope = newScope()
      val loaders   = Loaders.make()
      val key       = VarRef(0)
      var out       = 0
      loaders.latest(key)(k => if k == 0 then throw new RuntimeException("boom") else out = k)
      for
        _ <- loaders.settled
        _ = key.set(1)
        _ <- loaders.settled
      yield assert(out == 1)
    }
  }
