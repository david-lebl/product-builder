package mpbuilder.shared

import cats.data.EitherT
import cats.effect.IO
import cats.syntax.all.*

/** The backend's effect vocabulary: `IO[A]` for effects that cannot fail with a domain error, `EitherT[IO, E, A]`
  * for effects that can (the typed error `E` travels in the `Left`; `IO`'s own error channel carries defects only).
  * The small combinators below keep both readable; everything else is plain cats / cats-effect.
  */
extension [A](io: IO[A])
  /** An `IO` step inside an `EitherT` computation (`E` is inferred from the surrounding for-comprehension). */
  inline def liftE[E]: EitherT[IO, E, A] = EitherT.liftF(io)

extension [A](io: IO[Option[A]])
  /** Fails with `error` when the effect yields `None`. */
  def someOrFail[E](error: => E): EitherT[IO, E, A] = EitherT.fromOptionF(io, error)

extension [E, A](effect: EitherT[IO, E, Option[A]])
  /** Fails with `error` when the effect yields `None`. */
  def someOrFail[E2 >: E](error: => E2): EitherT[IO, E2, A] =
    effect.leftWiden[E2].flatMap(opt => EitherT.fromOption[IO](opt, error))

extension [A](opt: Option[A])
  /** Lifts an `Option` into `EitherT`, failing with `error` when empty. */
  def orFail[E](error: => E): EitherT[IO, E, A] = EitherT.fromOption[IO](opt, error)

extension [E, A](either: Either[E, A])
  /** Lifts an `Either` into `EitherT`. */
  def liftE: EitherT[IO, E, A] = EitherT.fromEither[IO](either)

extension [E, A](effect: EitherT[IO, E, A])
  /** The outcome as an `Either` (defects keep propagating). */
  def either: IO[Either[E, A]] = effect.value

  /** Discards both the failure and the result (defects keep propagating). */
  def ignore: IO[Unit] = effect.value.void

  /** Turns a failure into `None` (defects keep propagating). */
  def orNone: IO[Option[A]] = effect.value.map(_.toOption)

  /** Turns a typed failure into a defect (for failures that cannot happen at this call site). */
  def orPanic: IO[A] = effect.value.flatMap {
    case Right(a) => IO.pure(a)
    case Left(e)  => IO.raiseError(new IllegalStateException(s"Unexpected failure: $e"))
  }

  /** Runs `cleanup` when `effect` fails with `E`, then fails with the same error (defects keep propagating). */
  def onAbort(cleanup: => IO[Any]): EitherT[IO, E, A] =
    EitherT(effect.value.flatTap {
      case Left(_)  => cleanup.void
      case Right(_) => IO.unit
    })

object Effects:

  /** Fails with `error`. */
  def fail[E, A](error: E): EitherT[IO, E, A] = EitherT.leftT[IO, A](error)

  /** Succeeds with `value`. */
  def pure[E, A](value: A): EitherT[IO, E, A] = EitherT.rightT[IO, E](value)

  /** Succeeds with `()`. */
  def unit[E]: EitherT[IO, E, Unit] = EitherT.rightT[IO, E](())

  /** Fails with `error` when `cond` holds. */
  def failWhen[E](cond: Boolean)(error: => E): EitherT[IO, E, Unit] =
    if cond then EitherT.leftT[IO, Unit](error) else EitherT.rightT[IO, E](())

  /** Fails with `error` unless `cond` holds. */
  def failUnless[E](cond: Boolean)(error: => E): EitherT[IO, E, Unit] = failWhen(!cond)(error)

  /** Current wall-clock time as a `java.time.Instant` (domain models use `java.time`). Cross-platform, unlike
    * `IO.realTimeInstant` (JVM only); virtual under `TestControl`.
    */
  def now: IO[java.time.Instant] = IO.realTime.map(d => java.time.Instant.ofEpochMilli(d.toMillis))
