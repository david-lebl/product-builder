package mpbuilder.ui.kit.task

import com.raquo.airstream.core.Signal
import com.raquo.airstream.ownership.ManualOwner
import kyo.{Signal as _, *}
import mpbuilder.ui.kit.state.Ref

/** Background loads derived from UI state: Airstream signals as keys, Kyo fibers as loads.
  *
  * Event handlers only set state, and loads *observe* that state:
  *
  *   - [[observe]] subscribes to a key signal: every value of the key gets a fresh Kyo `Scope` in which `setup` starts
  *     its loads ([[fork]], [[latest]]); the previous value's `Scope` is closed — interrupting what was forked in it and
  *     waiting for that to finish — before the next value is set up. A superseded load can therefore never publish a
  *     stale result.
  *   - [[latest]] forks one load per key value; [[latestEach]] one per map entry; [[spawn]] starts a one-off load.
  *
  * Everything lives as long as the Kyo `Scope` that created the `Loaders` (the page, a test) — and each observer also
  * as long as the `Scope` that started it. [[settled]] waits for quiescence, so tests and callers never sleep.
  */
final class Loaders private ():

  private val owner                     = new ManualOwner
  private var active: Set[Loaders.Busy] = Set.empty

  /** Runs `setup` for the current value of `key` and again on every change, each time inside a fresh `Scope` that is
    * closed before the next value is set up. `setup` must only start work ([[fork]], [[latest]]) and return.
    */
  def observe[A](key: Signal[A])(setup: A => Unit < (Async & Scope))(using Frame): Unit < (Sync & Scope) =
    Sync.defer(subscribe(key, setup)).map(stop => Scope.ensure(Sync.defer(stop())))

  // Subscribes an observer; returns how to stop it.
  private def subscribe[A](key: Signal[A], setup: A => Unit < (Async & Scope))(using Frame): () => Unit = {
    var body: Option[Fiber.Unsafe[Unit, Any]] = None
    val subscription                          = key.foreach { a =>
      val previous = body
      previous.foreach(interrupt)
      // The value counts as busy until `setup` returned; its loads stay tracked by `fork` until they finish.
      val pending      = new Loaders.Busy
      val stopPrevious = previous.fold(Kyo.unit)(_.safe.getResult.unit)
      active += pending
      body = Some(spawnUnsafe(stopPrevious.andThen(Scope.run {
        val logged = Abort.run[Throwable](setup(a)).map {
          case Result.Success(_) => Kyo.unit
          case failure           => Log.error(s"Background load setup failed: $failure")
        }
        logged.andThen(Sync.defer(active -= pending)).andThen(Async.never[Unit])
      }))(onDone = active -= pending))
    }(using owner)
    () => {
      // `kill()` may already have stopped it when the page's `Scope` closes first.
      if !subscription.isKilled then subscription.kill()
      body.foreach(interrupt)
    }
  }

  def observe[A](key: Ref[A])(setup: A => Unit < (Async & Scope))(using Frame): Unit < (Sync & Scope) =
    observe(key.signal)(setup)

  def latest[A](key: Ref[A])(load: A => Unit < Async)(using Frame): Unit < (Sync & Scope) =
    latest(key.signal)(load)

  /** Forks `load` for the current value of `key` and again on every change; a change interrupts the running load. */
  def latest[A](key: Signal[A])(load: A => Unit < Async)(using Frame): Unit < (Sync & Scope) =
    observe(key)(a => fork(load(a)))

  /** [[latest]] for every entry of a map, independently: forks `load(k, a)` for each entry, and when one entry's value
    * changes or the entry disappears interrupts only that entry's load (and waits for it to stop) before forking the
    * new one — the other entries' loads keep running. Every load is interrupted when the calling `Scope` closes.
    */
  def latestEach[K, A](entries: Signal[Map[K, A]])(load: (K, A) => Unit < Async)(using Frame): Unit < (Sync & Scope) =
    Sync.defer(subscribeEach(entries, load)).map(stop => Scope.ensure(Sync.defer(stop())))

  private def subscribeEach[K, A](entries: Signal[Map[K, A]], load: (K, A) => Unit < Async)(using Frame): () => Unit = {
    var running: Map[K, (A, Fiber.Unsafe[Unit, Any])] = Map.empty
    val subscription                                  = entries.foreach { current =>
      val stale   = running.filter((k, r) => !current.get(k).contains(r._1))
      val started = current.filter((k, a) => !running.get(k).exists(_._1 == a))
      stale.values.foreach((_, fiber) => interrupt(fiber))
      val fresh = started.map { (k, a) =>
        val previous = stale.get(k).map(_._2)
        k -> (a, start(previous.fold(Kyo.unit)(_.safe.getResult.unit).andThen(Run.logged(load(k, a)))))
      }
      running = (running -- stale.keys) ++ fresh
    }(using owner)
    () => {
      if !subscription.isKilled then subscription.kill()
      running.values.foreach((_, fiber) => interrupt(fiber))
      running = Map.empty
    }
  }

  /** Forks `load` in the current `Scope` (interrupted when it closes), tracked by [[settled]]. Loads turn their own
    * errors into failed statuses; anything that still escapes is logged, never lost silently.
    */
  def fork(load: => Unit < Async)(using Frame): Unit < (Sync & Scope) =
    Fiber.init(Run.logged(load)).map(fiber => Sync.defer(track(fiber.unsafe)))

  /** Starts a one-off `load` from an event handler (which has no `Scope`): it runs to completion — nothing supersedes
    * it — and [[settled]] waits for it. Prefer [[latest]] for anything a newer state should cancel.
    */
  def spawn(load: => Unit < Async)(using Frame): Unit < Sync =
    Sync.defer { start(Run.logged(load)); () }

  /** Waits until every observer has set up its key's current value and every load has finished — confirmed by a
    * second look one tick later, because a finished load may have changed another observer's key meanwhile.
    */
  def settled(using Frame): Unit < Async =
    Async.sleep(Loaders.SettlePoll).andThen(Sync.defer(active.isEmpty)).map { idle =>
      if !idle then settled
      else
        Async
          .sleep(Loaders.SettlePoll)
          .andThen(Sync.defer(active.isEmpty))
          .map(still => if still then Kyo.unit else settled)
    }

  /** Stops every observer and interrupts every load. */
  def kill(): Unit = owner.killSubscriptions()

  // A fiber that `settled` waits for until it completes (or is interrupted before it ever ran).
  private def start(body: => Unit < Async)(using Frame): Fiber.Unsafe[Unit, Any] =
    import AllowUnsafe.embrace.danger
    val fiber = Fiber.Unsafe.init(body)
    track(fiber)
    fiber

  private def track[A, S](fiber: Fiber.Unsafe[A, S])(using Frame): Unit =
    import AllowUnsafe.embrace.danger
    val busy = new Loaders.Busy
    active += busy
    fiber.onComplete(_ => active -= busy)

  // An untracked fiber running `body`, calling `onDone` when it completes or is interrupted (even before it ran).
  private def spawnUnsafe(body: => Unit < Async)(onDone: => Unit)(using Frame): Fiber.Unsafe[Unit, Any] =
    import AllowUnsafe.embrace.danger
    val fiber = Fiber.Unsafe.init(body)
    fiber.onComplete(_ => onDone)
    fiber

  private def interrupt[A, S](fiber: Fiber.Unsafe[A, S])(using Frame): Unit =
    import AllowUnsafe.embrace.danger
    fiber.interrupt(); ()
end Loaders

object Loaders:

  /** A running observer body or load, as `settled` sees it. */
  final private class Busy

  private val SettlePoll: Duration = 1.millis

  /** Loaders living as long as the calling `Scope`. */
  def init(using Frame): Loaders < (Sync & Scope) =
    Sync.defer(new Loaders()).map(l => Scope.ensure(Sync.defer(l.kill())).andThen(l))
end Loaders
