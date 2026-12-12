package mpbuilder.ui.kit.task

import com.raquo.laminar.api.L.{Owner, Signal}
import com.raquo.airstream.ownership.ManualOwner
import mpbuilder.ui.kit.reactive.UiRuntime
import zio.*

/** Background loads derived from UI state, on ZIO's structured concurrency.
  *
  * Event handlers never await network I/O (a waiting handler would hold back the click's re-render): they only set
  * state, and loads *observe* that state:
  *
  *   - [[observe]] subscribes to an Airstream signal: every value of the key gets a fresh ZIO `Scope`, closed —
  *     interrupting whatever was forked in it and waiting for that to finish — before the next value is set up. A
  *     superseded load can therefore never publish a stale result.
  *   - [[latest]] forks one load per key value; [[latestEach]] one per map entry; [[fork]] forks a load in the current
  *     `Scope`; [[spawn]] starts a one-off load from an event handler.
  *
  * Everything lives as long as the `Scope` that started it (the page, a test). This class only adds failure logging
  * and [[settled]], which tests and callers use to wait for quiescence instead of sleeping.
  */
final class Loaders private (active: Ref[Set[Loaders.Entry]]):
  import Loaders.Entry

  /** Runs `setup` for the current value of `key` and again on every change, each time inside a fresh `Scope` that is
    * closed before the next value is set up. `setup` must only start work ([[fork]], [[latest]]) and return.
    */
  def observe[A](key: Signal[A])(setup: A => URIO[Scope, Unit]): URIO[Scope, Unit] =
    for
      inbox   <- Queue.sliding[A](1)
      pending <- Ref.make(0) // values handed over by the signal and not set up yet
      _       <- track(new Entry(pending.get.map(_ == 0)))
      owner   <- ZIO.acquireRelease(ZIO.succeed(new ManualOwner))(o => ZIO.succeed(o.killSubscriptions()))
      _       <- ZIO.succeed(subscribe(key, owner)(a => UiRuntime.run(pending.update(_ + 1) *> inbox.offer(a))))
      current <- Ref.make(Option.empty[Scope.Closeable])
      _       <- ZIO.addFinalizer(current.get.flatMap(ZIO.foreachDiscard(_)(_.close(Exit.unit))))
      step =
        for
          a     <- inbox.take
          prev  <- current.getAndSet(None)
          _     <- ZIO.foreachDiscard(prev)(_.close(Exit.unit))
          scope <- Scope.make
          _     <- current.set(Some(scope))
          _     <- logged(scope.extend[Any](setup(a)))
          _     <- inbox.size.flatMap(n => pending.update(p => if n == 0 then 0 else math.max(n, p - 1)))
        yield ()
      _ <- step.forever.forkScoped
    yield ()

  /** Forks `load` for the current value of `key` and again on every change; a change interrupts the running load. */
  def latest[A](key: Signal[A])(load: A => UIO[Unit]): URIO[Scope, Unit] =
    observe(key)(a => fork(load(a)))

  /** [[latest]] for every entry of a map, independently: forks `load(k, a)` for each entry, and when one entry's value
    * changes or the entry disappears interrupts only that entry's load (and waits for it to stop) before forking
    * the new one — the other entries' loads keep running. Every load is interrupted when the calling `Scope` closes.
    */
  def latestEach[K, A](entries: Signal[Map[K, A]])(load: (K, A) => UIO[Unit]): URIO[Scope, Unit] =
    for
      running <- Ref.make(Map.empty[K, Loaders.Running[A]])
      _       <- ZIO.addFinalizer(running.getAndSet(Map.empty).flatMap(all => ZIO.foreachDiscard(all.values)(_.stop)))
      _       <- observe(entries) { current =>
        running.get.flatMap { before =>
          val stale   = before.filter((k, r) => !current.get(k).contains(r.value))
          val started = current.filter((k, a) => !before.get(k).exists(_.value == a))
          for
            _     <- ZIO.foreachDiscard(stale.values)(_.stop)
            fresh <- ZIO.foreach(started.toList)((k, a) => start(a)(load(k, a)).map(k -> _))
            _     <- running.update(m => (m -- stale.keys) ++ fresh)
          yield ()
        }
      }
    yield ()

  /** Forks `load` (for `value`) outside any `Scope`, tracked by [[settled]], with how to interrupt it and wait until it
    * stopped.
    */
  private def start[A](value: A)(load: UIO[Unit]): UIO[Loaders.Running[A]] =
    for
      fiber <- logged(load).forkDaemon
      _     <- untilDone(fiber)
    yield Loaders.Running(value, fiber.interrupt.unit)

  /** Forks `load` in the current `Scope` (interrupted when it closes). Loads turn their own errors into failed
    * statuses; anything that still escapes is logged, never lost silently.
    */
  def fork(load: UIO[Unit]): URIO[Scope, Unit] =
    logged(load).forkScoped.flatMap(untilDone)

  /** Starts a one-off `load` from an event handler (which has no `Scope`): it runs to completion — nothing supersedes
    * it — and [[settled]] waits for it. Prefer [[latest]] for anything a newer state should cancel.
    */
  def spawn(load: UIO[Unit]): UIO[Unit] =
    logged(load).forkDaemon.flatMap(untilDone)

  /** Waits until every observer has set up its key's current value, every load has finished and no event handler is
    * still running — confirmed by a second pass, because a finished load may have changed another observer's key
    * meanwhile.
    */
  def settled: UIO[Unit] =
    pass.flatMap { (first, snapshot) =>
      pass.flatMap { (second, now) =>
        if first && second && now == snapshot then ZIO.unit
        else ZIO.sleep(Loaders.SettlePoll) *> settled
      }
    }

  private def pass: UIO[(Boolean, Set[Entry])] =
    for
      _        <- ZIO.yieldNow
      snapshot <- active.get
      ready    <- ZIO.foreach(snapshot.toList)(_.ready)
      idle     <- UiRuntime.idle
    yield (idle && ready.forall(identity), snapshot)

  /** Tracks `fiber` until it ends. */
  private def untilDone(fiber: Fiber.Runtime[Nothing, Unit]): UIO[Unit] =
    val entry = new Entry(fiber.poll.map(_.isDefined))
    active.update(_ + entry) *> fiber.await.flatMap(_ => active.update(_ - entry)).forkDaemon.unit

  private def logged(load: UIO[Unit]): UIO[Unit] =
    load.catchAllCause(cause =>
      if cause.isInterruptedOnly then ZIO.refailCause(cause) else ZIO.logErrorCause("Background load failed", cause)
    )

  private def track(entry: Entry): URIO[Scope, Unit] =
    ZIO.acquireRelease(active.update(_ + entry))(_ => active.update(_ - entry))

  private def subscribe[A](key: Signal[A], owner: Owner)(onValue: A => Unit): Unit =
    key.foreach(onValue)(using owner): Unit

object Loaders:

  /** A load of [[latestEach]]: the value it runs for and how to stop it. */
  private final case class Running[A](value: A, stop: UIO[Unit])

  /** An observer or load `settled` checks: `ready` tells whether a load finished or an observer is up to date. */
  private final class Entry(val ready: UIO[Boolean])

  private val SettlePoll: Duration = 1.millis

  def make: UIO[Loaders] =
    Ref.make(Set.empty[Entry]).map(new Loaders(_))
