package mpbuilder.ui.kit.components

import kyo.*

/** A component option given either as a plain value or as a signal, e.g. `.disabled(true)` or `.disabled(form.busy)`. */
type Prop[A] = A | Signal[A]

extension [A](prop: Prop[A])

  /** The option as a signal. */
  private[components] def asSignal(using CanEqual[A, A]): Signal[A] = prop match
    case s: Signal[?] => s.asInstanceOf[Signal[A]]
    case a            => Signal.initConst(a.asInstanceOf[A])
