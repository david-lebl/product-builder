package mpbuilder.ui.kit.task

import cats.effect.{IO, Resource}
import cats.syntax.all.*
import com.raquo.airstream.core.Signal
import com.raquo.airstream.ownership.ManualOwner
import mpbuilder.ui.kit.state.Ref
import scala.concurrent.Future
import scala.concurrent.duration.*

import Run.runtime

/** Background loads derived from UI state: Airstream signals as keys, cats-effect fibers as loads.
  *
  * Event handlers only set state, and loads *observe* that state:
  *
  *   - [[observe]] subscribes to a key signal: every value of the key gets a fresh `Resource` scope in which `setup`
  *     starts its loads ([[fork]], [[latest]]); the previous value's scope is closed — cancelling what was forked in it
  *     and waiting for that to finish — before the next value is set up. A superseded load can therefore never publish
  *     a stale result.
  *   - [[latest]] forks one load per key value; [[latestEach]] one per map entry; [[spawn]] starts a one-off load.
  *
  * Everything lives as long as the `Resource` that created the `Loaders` (the page, a test) — and each observer also as
  * long as the `Resource` that started it. [[settled]] waits for quiescence, so tests and callers never sleep.
  */
final class Loaders private ():

  private val owner                     = new ManualOwner
  private var active: Set[Loaders.Busy] = Set.empty

  /** Runs `setup` for the current value of `key` and again on every change, each time inside a fresh scope that is
    * closed before the next value is set up. `setup` must only start work ([[fork]], [[latest]]) and return.
    */
  def observe[A](key: Signal[A])(setup: A => Resource[IO, Unit]): Resource[IO, Unit] =
    Resource.make(IO(subscribe(key, setup)))(stop => IO(stop())).void

  def observe[A](key: Ref[A])(setup: A => Resource[IO, Unit]): Resource[IO, Unit] =
    observe(key.signal)(setup)

  // Subscribes an observer; returns how to stop it.
  private def subscribe[A](key: Signal[A], setup: A => Resource[IO, Unit]): () => Unit = {
    var body: Option[() => Future[Unit]] = None
    val subscription                     = key.foreach { a =>
      val previous = body
      previous.foreach(cancel => discard(cancel()))
      // The value counts as busy until `setup` returned; its loads stay tracked by `fork` until they finish.
      val pending      = new Loaders.Busy
      val stopPrevious = previous.fold(IO.unit)(cancel => IO.fromFuture(IO(cancel())))
      active += pending
      body =
        Some(startTracked(pending, stopPrevious *> Run.logged(setup(a).use(_ => IO(active -= pending) *> IO.never))))
    }(using owner)
    () => {
      // `kill()` may already have stopped it when the page's scope closes first.
      if !subscription.isKilled then subscription.kill()
      body.foreach(cancel => discard(cancel()))
    }
  }

  def latest[A](key: Ref[A])(load: A => IO[Unit]): Resource[IO, Unit] =
    latest(key.signal)(load)

  /** Forks `load` for the current value of `key` and again on every change; a change cancels the running load. */
  def latest[A](key: Signal[A])(load: A => IO[Unit]): Resource[IO, Unit] =
    observe(key)(a => fork(load(a)))

  /** [[latest]] for every entry of a map, independently: forks `load(k, a)` for each entry, and when one entry's value
    * changes or the entry disappears cancels only that entry's load (and waits for it to stop) before forking the new
    * one — the other entries' loads keep running. Every load is cancelled when the calling scope closes.
    */
  def latestEach[K, A](entries: Signal[Map[K, A]])(load: (K, A) => IO[Unit]): Resource[IO, Unit] =
    Resource.make(IO(subscribeEach(entries, load)))(stop => IO(stop())).void

  private def subscribeEach[K, A](entries: Signal[Map[K, A]], load: (K, A) => IO[Unit]): () => Unit = {
    var running: Map[K, (A, () => Future[Unit])] = Map.empty
    val subscription                             = entries.foreach { current =>
      val stale   = running.filter((k, r) => !current.get(k).contains(r._1))
      val started = current.filter((k, a) => !running.get(k).exists(_._1 == a))
      stale.values.foreach((_, cancel) => discard(cancel()))
      val fresh = started.map { (k, a) =>
        val previous = stale.get(k).map(_._2)
        val stopPrev = previous.fold(IO.unit)(cancel => IO.fromFuture(IO(cancel())))
        k -> (a, start(stopPrev *> Run.logged(load(k, a))))
      }
      running = (running -- stale.keys) ++ fresh
    }(using owner)
    () => {
      if !subscription.isKilled then subscription.kill()
      running.values.foreach((_, cancel) => discard(cancel()))
      running = Map.empty
    }
  }

  /** Forks `load` in the current scope (cancelled when it closes), tracked by [[settled]]. Loads turn their own errors
    * into failed statuses; anything that still escapes is logged, never lost silently.
    */
  def fork(load: => IO[Unit]): Resource[IO, Unit] =
    Resource
      .make(IO {
        val busy = new Loaders.Busy
        active += busy
        busy
      }.flatMap(busy => Run.logged(load).guarantee(IO(active -= busy)).start.map(busy -> _))) { (busy, fiber) =>
        fiber.cancel *> IO(active -= busy)
      }
      .void

  /** Starts a one-off `load` from an event handler (which has no scope): it runs to completion — nothing supersedes
    * it — and [[settled]] waits for it. Prefer [[latest]] for anything a newer state should cancel.
    */
  def spawn(load: => IO[Unit]): IO[Unit] =
    IO { discard(start(Run.logged(load))) }

  /** Waits until every observer has set up its key's current value and every load has finished — confirmed by a
    * second look one tick later, because a finished load may have changed another observer's key meanwhile.
    */
  def settled: IO[Unit] =
    (IO.sleep(Loaders.SettlePoll) *> IO(active.isEmpty)).flatMap { idle =>
      if !idle then settled
      else (IO.sleep(Loaders.SettlePoll) *> IO(active.isEmpty)).flatMap(still => if still then IO.unit else settled)
    }

  /** Stops every observer. */
  def kill(): Unit = owner.killSubscriptions()

  // A fiber that `settled` waits for until it completes (or is cancelled before it ever ran); returns its canceller.
  private def start(body: IO[Unit]): () => Future[Unit] =
    val busy = new Loaders.Busy
    active += busy
    startTracked(busy, body)

  // Runs `body` on a fiber; `busy` is released when it completes or is cancelled (even before it ever ran).
  private def startTracked(busy: Loaders.Busy, body: IO[Unit]): () => Future[Unit] =
    val cancel = body.guarantee(IO(active -= busy)).unsafeRunCancelable()
    () => cancel().map(_ => active -= busy)(scala.concurrent.ExecutionContext.parasitic)

  private def discard(value: Any): Unit = ()
end Loaders

object Loaders:

  /** A running observer body or load, as `settled` sees it. */
  final private class Busy

  private val SettlePoll: FiniteDuration = 1.millis

  /** Loaders living as long as the returned `Resource`. */
  def init: Resource[IO, Loaders] =
    Resource.make(IO(new Loaders()))(l => IO(l.kill()))
end Loaders
