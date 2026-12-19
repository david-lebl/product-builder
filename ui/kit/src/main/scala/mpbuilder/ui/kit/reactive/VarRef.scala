package mpbuilder.ui.kit.reactive

import com.raquo.laminar.api.L.*

import scala.language.implicitConversions

/** Reactive state for Laminar views and UI controllers: a synchronous wrapper around an Airstream [[Var]].
  *
  * State classes read and write it directly ([[get]], [[set]], [[update]], [[modify]]); views bind its [[signal]]
  * (`child <-- …`, `value <-- …`) and write through [[writer]].
  *
  * Writing the value it already holds notifies nobody (as for any change-based state), so re-setting a form field or
  * a route to its current value re-renders nothing and restarts no [[mpbuilder.ui.kit.task.Loaders]] load.
  */
final class VarRef[A] private (underlying: Var[A]):

  /** The current value and every later change. */
  def signal: StrictSignal[A] = underlying.signal

  /** The current value, read synchronously. */
  def now(): A = underlying.now()

  def get: A                       = underlying.now()
  def set(a: A): Unit              = unsafeSet(a)
  def update(f: A => A): Unit      = unsafeSet(f(underlying.now()))
  def updateAndGet(f: A => A): A   = { val next = f(underlying.now()); unsafeSet(next); next }
  def getAndSet(a: A): A           = { val prev = underlying.now(); unsafeSet(a); prev }
  def getAndUpdate(f: A => A): A   = { val prev = underlying.now(); unsafeSet(f(prev)); prev }
  def modify[B](f: A => (B, A)): B = { val (b, next) = f(underlying.now()); unsafeSet(next); b }

  /** Writes from views (`onInput.mapToValue --> ref.writer`). */
  val writer: Observer[A] = Observer[A](unsafeSet)

  /** Sets the value synchronously, notifying observers only when it differs from the current one. */
  def unsafeSet(a: A): Unit =
    if underlying.now() != a then underlying.set(a)

  def map[B](f: A => B): Signal[B] = underlying.signal.map(f)

  /** [[map]] as a signal whose current value can be read at any time ([[current]]), without an owner. */
  def mapStrict[B](f: A => B): StrictSignal[B] = underlying.signal.mapLazy(f)

  /** [[map]] that emits only when the projected value changes. */
  def mapDistinct[B](f: A => B): Signal[B] = underlying.signal.map(f).distinct

  /** The pair of this value and `other`'s, updated when either changes (nesting, unlike Airstream's tuple-flattening
    * `combineWith`).
    */
  def combineLatest[B](other: Signal[B]): Signal[(A, B)] = underlying.signal.combineLatest(other)
  def combineLatest[B](other: VarRef[B]): Signal[(A, B)] = underlying.signal.combineLatest(other.signal)

object VarRef:

  def apply[A](initial: A): VarRef[A] = new VarRef(Var(initial))

  def make[A](initial: A): VarRef[A] = VarRef(initial)

  /** A [[VarRef]] wherever a [[Signal]] is expected (`hidden <-- ref`, `a.combineLatest(ref)`). */
  given toSignal[A]: Conversion[VarRef[A], StrictSignal[A]] = _.signal

/** The current value of a signal (a derived signal is read through a short-lived observer). */
extension [A](source: Signal[A])
  def current: A =
    source match
      case strict: StrictSignal[A @unchecked] => strict.now()
      case derived                            =>
        val owner = new com.raquo.airstream.ownership.ManualOwner
        try derived.observe(using owner).now()
        finally owner.killSubscriptions()

/** Signal combinators shared by the UI libraries. */
extension [A](source: Signal[A])

  /** The pair of both current values, updated when either changes. Nested (`((a, b), c)`) when chained. */
  def combineLatest[B](other: Signal[B]): Signal[(A, B)] = source.combineWithFn(other)((a, b) => (a, b))
  def combineLatest[B](other: VarRef[B]): Signal[(A, B)] = source.combineWithFn(other.signal)((a, b) => (a, b))

  /** Like `map`, but only emits when the projected value actually changes: gives a sub-region or loader its own slice
    * of a shared signal (e.g. one preset's quote out of `Map[PresetId, QuoteStatus]`), so unrelated keys arriving one
    * by one neither re-render that region nor restart its loads.
    */
  def mapDistinct[B](f: A => B): Signal[B] = source.map(f).distinct
