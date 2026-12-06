package mpbuilder.ui.components

import kyo.*

object SignalOps:

  extension [A](source: Signal[A])
    /** Like `map`, but only emits when the projected value actually changes.
      *
      * Use it to give a sub-region its own slice of a shared map signal (e.g. one preset's quote out of
      * `Map[PresetId, QuoteStatus]`): unrelated keys arriving one by one no longer re-render that region.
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
