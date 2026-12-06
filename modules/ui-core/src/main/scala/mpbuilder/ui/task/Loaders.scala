package mpbuilder.ui.task

import kyo.*
import mpbuilder.shared.*

/** Background loads derived from UI state, on Kyo's structured concurrency.
  *
  * Kyo UI's DOM backend runs every event handler on ONE sequential drain fiber, so a handler that awaits network I/O
  * freezes every later click. Handlers therefore only set signals, and loads *observe* those signals:
  *
  *   - [[observe]] is `Signal.observe` run on a `Fiber.init` fiber: every value of the key gets a fresh `Scope`, which
  *     Kyo closes — interrupting whatever was forked in it and waiting for that to finish — before the next value is
  *     set up. A superseded load can therefore never publish a stale result.
  *   - [[latest]] forks one load per key value; [[fork]] forks a load in the current `Scope`; [[spawn]] starts a
  *     one-off load from an event handler.
  *
  * Everything lives as long as the `Scope` that started it (the page, a route value, a test). This class only adds
  * failure logging and [[settled]], which tests and callers use to wait for quiescence instead of sleeping.
  */
final class Loaders private (active: AtomicRef[Set[Loaders.Entry]]):
  import Loaders.Entry

  /** Runs `setup` for the current value of `key` and again on every change, each time inside a fresh `Scope` that is
    * closed before the next value is set up. `setup` must only start work ([[fork]], [[latest]]) and return.
    */
  def observe[A](key: Signal[A])(setup: A => Unit < (Async & Scope))(using CanEqual[A, A], Frame): Unit < (Sync & Scope) =
    for
      seen <- AtomicRef.init(Maybe.empty[A])
      _    <- track(new Entry(() => key.current.map(cur => seen.get.map(_.exists(_ == cur)))))
      _    <- Fiber.init(key.observe(a => Sync.ensure(seen.set(Present(a)))(logged(setup(a))))).unit
    yield ()

  /** Forks `load` for the current value of `key` and again on every change; a change interrupts the running load. */
  def latest[A](key: Signal[A])(load: A => Unit < Async)(using CanEqual[A, A], Frame): Unit < (Sync & Scope) =
    observe(key)(a => fork(load(a)))

  /** Forks `load` in the current `Scope` (interrupted when it closes). Loads turn their own errors into failed
    * statuses; anything that still escapes is logged, never lost silently.
    */
  def fork(load: => Unit < Async)(using Frame): Unit < (Sync & Scope) =
    Fiber.init(logged(load)).map(fiber => track(new Entry(() => fiber.getResult.andThen(true))))

  /** Starts a one-off `load` from an event handler (which has no `Scope`): it runs to completion — nothing supersedes
    * it — and [[settled]] waits for it. Prefer [[latest]] for anything a newer state should cancel.
    */
  def spawn(load: => Unit < Async)(using Frame): Unit < Sync =
    for
      done  <- Latch.init(1)
      entry  = new Entry(() => done.await.andThen(true))
      _     <- active.update(_ + entry)
      _     <- Fiber.initUnscoped(Sync.ensure(active.update(_ - entry).andThen(done.release))(logged(load))).unit
    yield ()

  /** Waits until every observer has set up its key's current value and every load has finished — confirmed by a
    * second pass, because a finished load may have changed another observer's key meanwhile.
    */
  def settled(using Frame): Unit < Async =
    pass.map { (first, snapshot) =>
      pass.map { (second, now) =>
        if first && second && now == snapshot then Kyo.unit
        else Async.sleep(Loaders.SettlePoll).andThen(settled)
      }
    }

  private def pass(using Frame): (Boolean, Set[Entry]) < Async =
    active.get.map(snapshot => Kyo.foreach(snapshot.toList)(_.ready()).map(ready => (ready.forall(identity), snapshot)))

  private def logged[S](load: => Unit < (Async & S))(using Frame): Unit < (Async & S) =
    Abort.run[Throwable](load).map {
      case Result.Success(_) => Kyo.unit
      case other             => Log.error(s"Background load failed: $other")
    }

  private def track(entry: Entry)(using Frame): Unit < (Sync & Scope) =
    active.update(_ + entry).andThen(Scope.ensure(active.update(_ - entry)))

object Loaders:

  /** An observer or load `settled` checks: `ready` waits for a load, or tells whether an observer is up to date. */
  private final class Entry(val ready: () => Boolean < Async)

  private val SettlePoll: Duration = 1.millis

  def init(using Frame): Loaders < Sync =
    AtomicRef.init(Set.empty[Entry]).map(new Loaders(_))
