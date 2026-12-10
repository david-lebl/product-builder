package mpbuilder.ui.kit.state

import com.raquo.airstream.core.{Observer, Signal}
import com.raquo.airstream.state.{StrictSignal, Var}
import kyo.{<, Frame, Sync}

/** A piece of UI state: an Airstream [[Var]] that views bind to (`signal`, `writer`) and that state workflows — Kyo
  * programs interleaving facade calls with state changes — read and write as `Sync` effects (`get`, `set`, `update`).
  *
  * The effectful accessors only touch the `Var` when the Kyo computation runs, never while it is being built, so a
  * workflow written as a `for` comprehension sees exactly the order it reads in. Views use [[setNow]] / [[writer]]
  * for synchronous updates (controlled inputs).
  */
final class Ref[A] private (private val underlying: Var[A]):

  /** The current value and every change, for views (`child <-- ref.signal.map(...)`) and loads. */
  def signal: StrictSignal[A] = underlying.signal

  /** Writes from a view (`onInput.mapToValue --> ref.writer`). */
  def writer: Observer[A] = underlying.writer

  /** The current value, read synchronously (views, boot code). */
  def now(): A = underlying.now()

  /** Sets the value synchronously (views, boot code). */
  def setNow(value: A): Unit = underlying.set(value)

  /** Updates the value synchronously (views, boot code). */
  def updateNow(f: A => A): Unit = underlying.set(f(underlying.now()))

  def get(using Frame): A < Sync = Sync.defer(underlying.now())

  def set(value: A)(using Frame): Unit < Sync = Sync.defer(underlying.set(value))

  def update(f: A => A)(using Frame): Unit < Sync = Sync.defer(updateNow(f))

  def updateAndGet(f: A => A)(using Frame): A < Sync =
    Sync.defer {
      val next = f(underlying.now())
      underlying.set(next)
      next
    }

  def getAndSet(value: A)(using Frame): A < Sync =
    Sync.defer {
      val prev = underlying.now()
      underlying.set(value)
      prev
    }

  def getAndUpdate(f: A => A)(using Frame): A < Sync =
    Sync.defer {
      val prev = underlying.now()
      underlying.set(f(prev))
      prev
    }

  /** A derived signal (`signal.map(f)`). */
  def map[B](f: A => B): Signal[B] = underlying.signal.map(f)

object Ref:

  /** A new ref holding `initial`, created synchronously (views, boot code). */
  def make[A](initial: A): Ref[A] = new Ref(Var(initial))

  /** A new ref holding `initial`, created when the Kyo computation runs. */
  def init[A](initial: A)(using Frame): Ref[A] < Sync = Sync.defer(make(initial))
