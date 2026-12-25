package mpbuilder.ui.kit.reactive

import com.raquo.laminar.api.L.{Signal, Val}

/** A component setting that is either fixed or follows a signal: `.disabled(true)`, `.disabled(state.busy)`. */
type Live[A] = A | Signal[A]

/** Visible copy: a constant, or a translation following the language (`i18n.t("checkout-email")`). */
type Text = Live[String]

object Live:

  /** The setting as a signal. */
  def signal[A](setting: Live[A]): Signal[A] = setting match
    case live: Signal[?] => live.asInstanceOf[Signal[A]]
    case fixed           => Val(fixed.asInstanceOf[A])

  /** The setting's current value. */
  def now[A](setting: Live[A]): A = signal(setting).unsafeCurrent
