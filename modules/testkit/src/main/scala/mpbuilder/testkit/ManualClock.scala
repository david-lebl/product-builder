package mpbuilder.testkit

import cats.effect.IO
import cats.effect.testkit.TestControl

import java.time.Instant
import scala.concurrent.duration.*

/** A wall clock the test moves by hand (`set` / `advance`), on cats-effect's virtual time (`TestControl`).
  *
  * {{{
  * ManualClock.run(t0) { clock =>
  *   for
  *     session <- svc.login(…).value
  *     _       <- clock.advance(2.hours)
  *     res     <- svc.validate(session).value
  *   yield assert(res.isLeft)
  * }
  * }}}
  *
  * The body runs on `TestControl`'s mocked runtime: `IO.realTime` starts at `start`, time moves only through
  * `advance` / `set` / `IO.sleep`, and the body must not wait for anything outside the runtime (real I/O, `Future`s).
  */
final class ManualClock private ():

  /** Moves the clock forward to `instant` (never backwards). */
  def set(instant: Instant): IO[Unit] =
    IO.realTime.map(d => Instant.ofEpochMilli(d.toMillis)).flatMap { now =>
      val gap = java.time.Duration.between(now, instant)
      if gap.isNegative || gap.isZero then IO.unit else IO.sleep(gap.toNanos.nanos)
    }

  def advance(d: FiniteDuration): IO[Unit] = IO.sleep(d)

object ManualClock:

  /** Runs `f` on virtual time starting at `start`. */
  def run[A](start: Instant)(f: ManualClock => IO[A]): IO[A] =
    TestControl.executeEmbed(IO.sleep(start.toEpochMilli.millis) *> f(new ManualClock))

  /** [[run]] for any test body (`IO`, `EitherT`, …, see [[CESpec.asIO]]). */
  def runBody(start: Instant)(f: ManualClock => Any): IO[Unit] =
    run(start)(clock => CESpec.asIO(f(clock)))
