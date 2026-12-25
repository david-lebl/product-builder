package mpbuilder.ui.kit.components

import kyo.*

object SignalOps:

  extension [A](source: Signal[A])
    /** Like `map`, but only emits when the projected value actually changes.
      *
      * Use it to give a sub-region or loader its own slice of a shared signal (e.g. one preset's quote out of
      * `Map[PresetId, QuoteStatus]`): unrelated keys arriving one by one no longer re-render that region or
      * restart unrelated loaders (`kyo.Signal.map` delegates `observe` without deduplicating the mapped output).
      *
      * Note: through `Signal.observe` / `UI.render`, Kyo's repairing loop reconciles any concurrent update between
      * `currentWith` and `nextWith`; direct `nextWith` callers share the same read-then-arm window as `Signal.switchMap`.
      */
    def mapDistinct[B](f: A => B)(using CanEqual[B, B], Frame): Signal[B] =
      Signal.initRaw[B](
        currentWith = [C, S] => (g: B => C < S) => source.currentWith(a => g(f(a))),
        nextWith = [C, S] =>
          (g: B => C < S) =>
            source.currentWith { a0 =>
              val start                 = f(a0)
              def loop: C < (S & Async) =
                source.nextWith(f).map(b => if b != start then g(b) else loop)
              loop
            }
      )

    /** The same signal, but an observer never misses a change for long.
      *
      * An observer (a render, `Loaders`) reads the value and then starts to wait for the next one. A change in between is
      * lost; kyo notices it only at its repair interval of ONE SECOND, which looks like a hanging page. A `SignalRef` and
      * its `map`s are not affected, but everything derived from two signals is (`combineLatest`, `switchMap`). This
      * checks again a few times after the wait started. Put it last, after all combining.
      *
      * It works for one observer at a time; more of them fall back to kyo's interval.
      */
    def prompt(using CanEqual[A, A], Frame): Signal[A] =
      val lastRead                              = new java.util.concurrent.atomic.AtomicReference[Option[A]](None)
      def missed(delay: Duration): Unit < Async =
        Async.sleep(delay).andThen {
          source.current.map { a =>
            if !lastRead.get.contains(a) then Kyo.unit
            else if delay > SignalOps.LastRecheck then Async.never
            else missed(delay * 4)
          }
        }
      Signal.initRaw[A](
        currentWith = [C, S] =>
          (g: A => C < S) =>
            source.currentWith { a =>
              lastRead.set(Some(a))
              g(a)
            },
        nextWith = [C, S] =>
          (g: A => C < S) =>
            Async.race(Seq(source.next.unit, missed(SignalOps.FirstRecheck))).andThen(source.currentWith(g))
      )

  /** Usually long enough for the wait to have started, too short to notice. The next checks (40 and 160 ms) are for a
    * busy page, where the wait starts late.
    */
  private val FirstRecheck: Duration = 10.millis
  private val LastRecheck: Duration  = 100.millis
