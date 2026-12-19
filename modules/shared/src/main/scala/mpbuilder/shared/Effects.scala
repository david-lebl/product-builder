package mpbuilder.shared

import java.time.Instant
import java.util.concurrent.atomic.AtomicReference
import scala.util.boundary
import scala.util.boundary.{Label, break}

/** Capability for direct-style short-circuiting with a typed error `E` inside [[either]]. */
type Fail[E] = Label[Left[E, Nothing]]

/** Runs `body` in direct style, capturing any `.ok` / `fail` / `failWhen` / `orFail` as `Left(e)`. */
inline def either[E, A](inline body: Fail[E] ?=> A): Either[E, A] =
  boundary[Either[E, A]](Right(body))

/** Cross-platform direct-style `Either` & atomic-reference helpers shared by every bounded context. */
extension [E, A](e: Either[E, A])
  /** Unwraps `Right(a)` or short-circuits the enclosing [[either]] with `Left(err)`. */
  inline def ok(using Fail[E]): A = e match
    case Right(a)  => a
    case Left(err) => break(Left(err))

  /** Turns a failure into `None`. */
  def orNone: Option[A] = e.toOption

  /** Treats a failure as a thrown exception (wiring, seeding, and tests). */
  def orDieAny: A = e match
    case Right(a)           => a
    case Left(t: Throwable) => throw t
    case Left(other)        => throw new RuntimeException(String.valueOf(other))

  /** Runs `cleanup` when `Left`, then returns the same `Either`. */
  def onAbort(cleanup: => Any): Either[E, A] = e match
    case Left(err) =>
      val _ = cleanup
      Left(err)
    case right => right

  /** Maps the error type (alias for `.left.map`). */
  inline def mapError[E2](inline f: E => E2): Either[E2, A] = e.left.map(f)

extension [A](opt: Option[A])
  /** Unwraps `Some(a)` or short-circuits the enclosing [[either]] with `Left(error)`. */
  inline def orFail[E](inline error: => E)(using Fail[E]): A = opt match
    case Some(a) => a
    case None    => break(Left(error))

extension [E, A](validation: Validation[E, A])
  /** Unwraps `Success(a)` or short-circuits the enclosing [[either]] with all accumulated errors. */
  inline def ok(using Fail[NonEmptyChunk[E]]): A = validation.toEither.ok

extension [A](ref: AtomicReference[A])
  /** Atomically replaces the value using `f`, discarding the result. */
  def update(f: A => A): Unit =
    val _ = ref.updateAndGet(a => f(a))

  /** Atomically computes a result and the next value in one CAS loop. */
  @scala.annotation.tailrec
  def modify[B](f: A => (B, A)): B =
    val current     = ref.get()
    val (out, next) = f(current)
    if ref.compareAndSet(current, next) then out else ref.modify(f)

object Effects:

  /** Short-circuits the enclosing [[either]] with `error`. */
  inline def fail[E](inline error: => E)(using Fail[E]): Nothing = break(Left(error))

  /** Short-circuits the enclosing [[either]] with `error` when `cond` holds. */
  inline def failWhen[E](cond: Boolean)(inline error: => E)(using Fail[E]): Unit =
    if cond then break(Left(error))

  /** Short-circuits the enclosing [[either]] with `error` unless `cond` holds. */
  inline def failUnless[E](cond: Boolean)(inline error: => E)(using Fail[E]): Unit =
    if !cond then break(Left(error))

  /** Current wall-clock time (overrideable in tests via `ManualClock`). */
  def now: Instant = PlatformClock.now()

  /** Sequentially traverses an `Iterable`, preserving order and short-circuiting on the first `Left`. */
  def traverse[E, A, B](items: Iterable[A])(f: A => Either[E, B]): Either[E, List[B]] =
    either {
      val buf = List.newBuilder[B]
      items.foreach(a => buf += f(a).ok)
      buf.result()
    }

  /** Sequentially traverses an `Option`, short-circuiting on `Left`. */
  def traverseOption[E, A, B](opt: Option[A])(f: A => Either[E, B]): Either[E, Option[B]] =
    opt match
      case Some(a) => f(a).map(Some(_))
      case None    => Right(None)

  /** Runs a side-effect only when `cond` holds. */
  inline def when(cond: Boolean)(inline f: => Any): Unit =
    if cond then { val _ = f }
