package mpbuilder.testkit

import mpbuilder.shared.PlatformClock

import java.time.{Duration as JDuration, Instant}
import java.util.concurrent.atomic.AtomicReference
import scala.concurrent.duration.FiniteDuration

/** A wall clock a test moves by hand (`set` / `advance`). */
final class ManualClock private (ref: AtomicReference[Instant]):
  def now: Instant                        = ref.get()
  def set(instant: Instant): Unit         = ref.set(instant)
  def advance(d: JDuration): Unit         = { val _ = ref.updateAndGet(_.plus(d)) }
  def advance(d: FiniteDuration): Unit    = advance(JDuration.ofNanos(d.toNanos))

object ManualClock:
  /** Runs `f` with a [[ManualClock]] starting at `start` installed via `PlatformClock`. */
  def run[A](start: Instant)(f: ManualClock => A): A =
    val clock = new ManualClock(new AtomicReference(start))
    PlatformClock.withClock(() => clock.now)(f(clock))
