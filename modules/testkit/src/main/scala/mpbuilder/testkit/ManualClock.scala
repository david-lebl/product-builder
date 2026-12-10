package mpbuilder.testkit

import zio.*

import java.time.{Instant, LocalDateTime, OffsetDateTime, ZoneOffset}
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

/** A wall clock the test moves by hand (`set` / `advance`); `sleep` and the scheduler stay live.
  *
  * {{{
  * ManualClock.run(t0) { clock =>
  *   for
  *     session <- svc.login(…)
  *     _       <- clock.advance(2.hours)
  *     res     <- svc.validate(session).either
  *   yield assert(res.isLeft)
  * }
  * }}}
  */
final class ManualClock private (now: Ref[Instant]) extends Clock:

  def set(instant: Instant): UIO[Unit] = now.set(instant)
  def advance(d: Duration): UIO[Unit]  = now.update(_.plus(d))
  private def millis(using Trace)      = now.get.map(_.toEpochMilli)

  override def currentTime(unit: => TimeUnit)(implicit trace: Trace): UIO[Long] =
    millis.map(ms => unit.convert(ms, TimeUnit.MILLISECONDS))
  override def currentTime(unit: => ChronoUnit)(implicit trace: Trace, d: DummyImplicit): UIO[Long] =
    now.get.map(i => unit.between(Instant.EPOCH, i))
  override def currentDateTime(implicit trace: Trace): UIO[OffsetDateTime] =
    now.get.map(OffsetDateTime.ofInstant(_, ZoneOffset.UTC))
  override def instant(implicit trace: Trace): UIO[Instant]           = now.get
  override def javaClock(implicit trace: Trace): UIO[java.time.Clock] =
    now.get.map(java.time.Clock.fixed(_, ZoneOffset.UTC))
  override def localDateTime(implicit trace: Trace): UIO[LocalDateTime] =
    now.get.map(LocalDateTime.ofInstant(_, ZoneOffset.UTC))
  override def nanoTime(implicit trace: Trace): UIO[Long]                     = millis.map(_ * 1000000L)
  override def scheduler(implicit trace: Trace): UIO[Scheduler]               = Clock.ClockLive.scheduler
  override def sleep(duration: => Duration)(implicit trace: Trace): UIO[Unit] = Clock.ClockLive.sleep(duration)

object ManualClock:

  /** Runs `f` with a [[ManualClock]] starting at `start` installed as the fiber's clock. */
  def run[R, E, A](start: Instant)(f: ManualClock => ZIO[R, E, A]): ZIO[R, E, A] =
    Ref.make(start).flatMap { ref =>
      val clock = new ManualClock(ref)
      ZIO.withClock(clock)(f(clock))
    }
