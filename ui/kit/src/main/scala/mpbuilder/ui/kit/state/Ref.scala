package mpbuilder.ui.kit.state

import cats.effect.IO
import com.raquo.airstream.core.{Observer, Signal}
import com.raquo.airstream.state.{StrictSignal, Var}

/** A piece of UI state: an Airstream [[Var]] that views bind to (`signal`, `writer`) and that state workflows —
  * `IO` programs interleaving facade calls with state changes — read and write as effects (`get`, `set`, `update`).
  *
  * The effectful accessors only touch the `Var` when the `IO` runs, never while it is being built, so a workflow
  * written as a `for` comprehension sees exactly the order it reads in. Views use [[setNow]] / [[writer]] for
  * synchronous updates (controlled inputs).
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

  def get: IO[A] = IO(underlying.now())

  def set(value: A): IO[Unit] = IO(underlying.set(value))

  def update(f: A => A): IO[Unit] = IO(updateNow(f))

  def updateAndGet(f: A => A): IO[A] =
    IO {
      val next = f(underlying.now())
      underlying.set(next)
      next
    }

  def getAndSet(value: A): IO[A] =
    IO {
      val prev = underlying.now()
      underlying.set(value)
      prev
    }

  def getAndUpdate(f: A => A): IO[A] =
    IO {
      val prev = underlying.now()
      underlying.set(f(prev))
      prev
    }

  /** Sets the next value and returns a result computed from the current one, atomically (`Ref.modify`). */
  def modify[B](f: A => (A, B)): IO[B] =
    IO {
      val (next, result) = f(underlying.now())
      underlying.set(next)
      result
    }

  /** A derived signal (`signal.map(f)`). */
  def map[B](f: A => B): Signal[B] = underlying.signal.map(f)

object Ref:

  /** A new ref holding `initial`, created synchronously (views, boot code). */
  def make[A](initial: A): Ref[A] = new Ref(Var(initial))

  /** A new ref holding `initial`, created when the `IO` runs. */
  def init[A](initial: A): IO[Ref[A]] = IO(make(initial))
