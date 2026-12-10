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
