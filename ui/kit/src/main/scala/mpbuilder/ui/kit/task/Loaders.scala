package mpbuilder.ui.kit.task

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.Signal
import mpbuilder.ui.kit.reactive.{UiRuntime, UiScope}

import scala.concurrent.{ExecutionContext, Future}

/** Background loads derived from UI state, scoped by [[UiScope]].
  *
  * Event handlers do not await network I/O (a waiting handler would hold back the click's re-render): they update
  * state, and loads *observe* that state:
  *
  *   - [[observe]] subscribes to an Airstream signal: every value of the key gets a fresh child [[UiScope]], closed
  *     before the next value is set up.
  *   - [[latest]] runs one scoped load per key value; [[latestEach]] one per map entry; [[fork]] runs a load in the
  *     current [[UiScope]]; [[spawn]] starts a one-off load from an event handler.
  *
  * Everything lives as long as the [[UiScope]] that started it (the page, a test). Async loads that complete with a
  * `Future` check `scope.isClosed` before publishing results; [[settled]] waits for [[UiRuntime.idle]] across two
  * consecutive ticks.
  */
final class Loaders private ():

  /** Runs `setup` for the current value of `key` and again on every change, each time inside a fresh child [[UiScope]]
    * closed before the next value is set up.
    */
  def observe[A](key: Signal[A])(setup: A => UiScope ?=> Unit)(using scope: UiScope): Unit =
    if scope.isClosed then return
    val owner                    = new ManualOwner
    var current: Option[UiScope] = None
    scope.onClose {
      owner.killSubscriptions()
      current.foreach(_.close())
      current = None
    }
    val _ = key.foreach { a =>
      if !scope.isClosed then
        current.foreach(_.close())
        val child = scope.child()
        current = Some(child)
        UiRuntime.runScoped(child)(setup(a)(using child))
    }(using owner)

  /** Runs `load` for the current value of `key` and again on every change; a change closes the previous load's
    * [[UiScope]].
    */
  def latest[A](key: Signal[A])(load: A => UiScope ?=> Any)(using scope: UiScope): Unit =
    observe(key)(a => fork(load(a)))

  /** [[latest]] for every entry of a map, independently: runs `load(k, a)` in its own child [[UiScope]] for each entry,
    * closing only stale or removed entries' scopes when the map changes. Every entry scope closes when `scope` closes.
    */
  def latestEach[K, A](entries: Signal[Map[K, A]])(load: (K, A) => UiScope ?=> Any)(using scope: UiScope): Unit =
    if scope.isClosed then return
    var running = Map.empty[K, (A, UiScope)]
    scope.onClose {
      val all = running
      running = Map.empty
      all.values.foreach(_._2.close())
    }
    observe(entries) { current =>
      val stale   = running.filter((k, entry) => !current.get(k).contains(entry._1))
      val started = current.filter((k, a) => !running.get(k).exists(_._1 == a))
      stale.values.foreach(_._2.close())
      val fresh = started.map { (k, a) =>
        val entryScope = scope.child()
        fork(load(k, a))(using entryScope)
        k -> (a, entryScope)
      }
      if scope.isClosed then fresh.values.foreach(_._2.close())
      else running = (running -- stale.keys) ++ fresh
    }

  /** Runs `load` in the current [[UiScope]], tracking any returned `Future` until it finishes or `scope` closes. */
  def fork(load: => UiScope ?=> Any)(using scope: UiScope): Unit =
    UiRuntime.runScoped(scope)(load(using scope))

  /** Starts a one-off `load` from an event handler (which has no [[UiScope]]); [[settled]] waits for any returned
    * `Future`.
    */
  def spawn(load: => Any): Unit =
    UiRuntime.run(load)

  /** Waits until [[UiRuntime.idle]] is true across two consecutive ticks, polling with a 1 ms delay while busy. */
  def settled(using ExecutionContext): Future[Unit] =
    for
      _ <- UiRuntime.nextTick()
      first = UiRuntime.idle
      _ <- UiRuntime.nextTick()
      second = UiRuntime.idle
      _ <- if first && second then Future.unit else UiRuntime.delay(1).flatMap(_ => settled)
    yield ()

object Loaders:
  def make(): Loaders = new Loaders
