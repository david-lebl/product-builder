package mpbuilder.shared

import zio.*
import zio.prelude.Validation

/** Small ZIO combinators shared by every bounded context (kept deliberately tiny). */
extension [A](opt: Option[A])
  /** Lifts an `Option` into `IO`, failing with `error` when empty. */
  def orFail[E](error: => E): IO[E, A] = ZIO.fromOption(opt).orElseFail(error)

extension [E, A](either: Either[E, A])
  /** Lifts an `Either` into `IO`. */
  def orAbort: IO[E, A] = ZIO.fromEither(either)

extension [E, A](validation: Validation[E, A])
  /** Fails with ALL accumulated errors. */
  def toIO: IO[NonEmptyChunk[E], A] = validation.toZIOParallelErrors

extension [R, E, A](effect: ZIO[R, E, A])
  /** Turns a failure into `None` (defects keep propagating). */
  def orNone: URIO[R, Option[A]] = effect.option

  /** Treats a failure as a defect whatever its type (wiring, seeding and tests: `orDie` needs a `Throwable`). */
  def orDieAny: URIO[R, A] =
    effect.orDieWith {
      case t: Throwable => t
      case other        => new RuntimeException(String.valueOf(other))
    }

  /** Runs `cleanup` when `effect` fails, then fails with the same error. */
  def onAbort[R1 <: R](cleanup: => URIO[R1, Any]): ZIO[R1, E, A] = effect.tapError(_ => cleanup)

object Effects:

  /** Fails with `error` when `cond` holds. */
  def failWhen[E](cond: Boolean)(error: => E): IO[E, Unit] =
    if cond then ZIO.fail(error) else ZIO.unit

  /** Fails with `error` unless `cond` holds. */
  def failUnless[E](cond: Boolean)(error: => E): IO[E, Unit] =
    if cond then ZIO.unit else ZIO.fail(error)

  /** Sequentially traverses an `Option`. */
  def traverse[R, E, A, B](opt: Option[A])(f: A => ZIO[R, E, B]): ZIO[R, E, Option[B]] =
    ZIO.foreach(opt)(f)

  /** Sequentially traverses any collection, preserving its type and order. */
  def traverse[R, E, A, B, CC[+X] <: Iterable[X]](source: CC[A])(f: A => ZIO[R, E, B])(using
      bf: scala.collection.BuildFrom[CC[A], B, CC[B]]
  ): ZIO[R, E, CC[B]] =
    ZIO.foreach(source)(f)

  /** Runs `f` for every element, discarding results. */
  def foreachDiscard[R, E, A](items: Iterable[A])(f: A => ZIO[R, E, Any]): ZIO[R, E, Unit] =
    ZIO.foreachDiscard(items)(f)

  /** Runs an effect only when `cond` holds. */
  def when[R, E](cond: Boolean)(f: => ZIO[R, E, Any]): ZIO[R, E, Unit] =
    if cond then f.unit else ZIO.unit

  /** A failure as text: the typed error through `show`, or a defect's message. */
  def describe[E](cause: Cause[E])(show: E => String): String =
    cause.failureOrCause match
      case Left(e)       => show(e)
      case Right(defect) =>
        val ex = defect.squash
        Option(ex.getMessage).getOrElse(ex.getClass.getSimpleName)

  /** Current wall-clock time (domain models use `java.time`). */
  val now: UIO[java.time.Instant] = Clock.instant
