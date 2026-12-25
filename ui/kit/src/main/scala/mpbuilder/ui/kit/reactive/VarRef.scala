package mpbuilder.ui.kit.reactive

import com.raquo.laminar.api.L.*
import zio.*

import scala.language.implicitConversions

/** Reactive state for ZIO code and Laminar views: an Airstream [[Var]] with an effectful, `Ref`-like API.
  *
  * State classes read and write it inside ZIO programs ([[get]], [[set]], [[update]], [[modify]] — each a lazy
  * effect, so a `for` comprehension stays referentially transparent); views bind its [[signal]] (`child <-- …`,
  * `value <-- …`) and write through [[writer]].
  *
  * Writing the value it already holds notifies nobody (as for any change-based state), so re-setting a form field or
  * a route to its current value re-renders nothing and restarts no [[mpbuilder.ui.kit.task.Loaders]] load.
  */
final class VarRef[A] private (underlying: Var[A]):

  /** The current value and every later change. */
  def signal: StrictSignal[A] = underlying.signal

  /** The current value, read synchronously (event handlers, render code). Prefer [[get]] in ZIO programs. */
  def now(): A = underlying.now()

  def get: UIO[A]                       = ZIO.succeed(underlying.now())
  def set(a: A): UIO[Unit]              = ZIO.succeed(unsafeSet(a))
  def update(f: A => A): UIO[Unit]      = ZIO.succeed(unsafeSet(f(underlying.now())))
  def updateAndGet(f: A => A): UIO[A]   = ZIO.succeed { val next = f(underlying.now()); unsafeSet(next); next }
  def getAndSet(a: A): UIO[A]           = ZIO.succeed { val prev = underlying.now(); unsafeSet(a); prev }
  def getAndUpdate(f: A => A): UIO[A]   = ZIO.succeed { val prev = underlying.now(); unsafeSet(f(prev)); prev }
  def modify[B](f: A => (B, A)): UIO[B] = ZIO.succeed { val (b, next) = f(underlying.now()); unsafeSet(next); b }

  /** Writes from views (`onInput.mapToValue --> ref.writer`). */
  val writer: Observer[A] = Observer[A](unsafeSet)

  /** Sets the value synchronously, notifying observers only when it differs from the current one. */
  def unsafeSet(a: A): Unit =
    if underlying.now() != a then underlying.set(a)

  def map[B](f: A => B): Signal[B] = underlying.signal.map(f)

  /** [[map]] as a signal whose current value can be read at any time (`current`), without an owner. */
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

  def make[A](initial: A): UIO[VarRef[A]] = ZIO.succeed(VarRef(initial))

  /** A [[VarRef]] wherever a [[Signal]] is expected (`hidden <-- ref`, `a.combineLatest(ref)`). */
  given toSignal[A]: Conversion[VarRef[A], StrictSignal[A]] = _.signal

/** The current value of any signal (a derived one is read through a short-lived observer). */
extension [A](source: Signal[A])
  def current: UIO[A] = ZIO.succeed(source.unsafeCurrent)

  /** [[current]], synchronously (event handlers, code already inside a program). */
  def unsafeCurrent: A = source match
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

  /** The latest value `pick` accepts. A sub-view of one case (the selected element, one kind of dimensions) reads its
    * state through this, so it never sees the state of the case that is about to replace it.
    */
  def lastOf[B](initial: => B)(pick: A => Option[B]): Signal[B] =
    source.scanLeft(a => pick(a).getOrElse(initial))((last, a) => pick(a).getOrElse(last)).distinct
