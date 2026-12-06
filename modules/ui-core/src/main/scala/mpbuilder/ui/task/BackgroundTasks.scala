package mpbuilder.ui.task

import kyo.*
import mpbuilder.shared.*

/** Latest-wins background loads for UI state, one slot per key.
  *
  * Kyo UI's DOM backend runs every event handler on ONE sequential drain fiber, so a handler that awaits network I/O
  * freezes every later click until it returns. Handlers therefore only update state and hand their loads to
  * [[start]], which forks them and returns at once. Starting a key again interrupts that key's previous run, and a
  * superseded run that is still in flight can no longer publish: results go through [[BackgroundTasks.Run.publish]],
  * which is a no-op once a newer run (or a [[cancel]]) owns the slot.
  *
  * Loads must turn their own errors into failed statuses; anything that still escapes is logged, never lost silently.
  */
final class BackgroundTasks[K] private (
    counter: AtomicLong,
    slots: AtomicRef[Map[K, BackgroundTasks.Slot]],
):
  import BackgroundTasks.*

  /** Forks `task` as the latest run of `key`, superseding the previous one. Returns immediately. */
  def start(key: K)(task: Run => Unit < Async)(using Frame): Unit < Sync =
    for
      gen   <- counter.incrementAndGet
      stale <- slots.modify(m => (m.get(key).flatMap(_.fiber), m.updated(key, Slot(gen, None))))
      _     <- interrupt(stale)
      run    = new Run(isCurrent(key, gen))
      fiber <- Fiber.initUnscoped(supervised(key, task(run)))
      // Register the fiber unless a newer run already took the slot meanwhile (then this one is stale at birth).
      late  <- slots.modify { m =>
                 if m.get(key).exists(_.generation == gen) then (None, m.updated(key, Slot(gen, Some(fiber))))
                 else (Some(fiber), m)
               }
      _     <- interrupt(late)
    yield ()

  /** Stops `key`'s run (if any); a result it still has in flight is dropped. */
  def cancel(key: K)(using Frame): Unit < Sync =
    slots.modify(m => (m.get(key).flatMap(_.fiber), m - key)).map(interrupt)

  /** Waits until no run is in flight (including runs started by runs). For tests and initial loads. */
  def settled(using Frame): Unit < Async =
    slots.get.map { snapshot =>
      Effects
        .foreachDiscard(snapshot.values.flatMap(_.fiber))(_.getResult)
        .andThen(slots.get.map(now => if now == snapshot then Kyo.unit else settled))
    }

  private def isCurrent(key: K, gen: Long)(using Frame): Boolean < Sync =
    slots.get.map(_.get(key).exists(_.generation == gen))

  private def interrupt(fiber: Option[Fiber[Unit, Any]])(using Frame): Unit < Sync =
    Effects.traverse(fiber)(_.interrupt).unit

  private def supervised(key: K, task: Unit < Async)(using Frame): Unit < Async =
    Abort.run[Throwable](task).map {
      case Result.Success(_) => Kyo.unit
      case other             => Log.error(s"Background task $key failed: $other")
    }

object BackgroundTasks:

  private final case class Slot(generation: Long, fiber: Option[Fiber[Unit, Any]])

  /** Handle of one run: publishes its results only while it is still the latest run of its key. */
  final class Run private[BackgroundTasks] (current: Boolean < Sync):

    /** Whether this run still owns its slot (re-read on every evaluation). */
    def isCurrent: Boolean < Sync = current

    /** Runs `effect` (a state update) only if this run has not been superseded or cancelled. */
    def publish[S](effect: => Unit < S)(using Frame): Unit < (Sync & S) =
      current.map(ok => if ok then effect else Kyo.unit)

  def init[K](using Frame): BackgroundTasks[K] < Sync =
    for
      counter <- AtomicLong.init(0L)
      slots   <- AtomicRef.init(Map.empty[K, Slot])
    yield new BackgroundTasks(counter, slots)
