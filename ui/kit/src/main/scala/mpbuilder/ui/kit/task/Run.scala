package mpbuilder.ui.kit.task

import kyo.*
import scala.concurrent.Future

/** The bridge from Laminar callbacks (event handlers, mount hooks, boot code) into Kyo computations.
  *
  * Event handlers never await network I/O: they [[fork]] a short workflow that sets state, and background loads
  * observe that state ([[Loaders]]). A failure that escapes a forked workflow is logged, never lost silently.
  */
object Run:

  /** Runs a synchronous Kyo computation now and returns its value. */
  def now[A](v: => A < Sync)(using Frame): A =
    import AllowUnsafe.embrace.danger
    Sync.Unsafe.evalOrThrow(v)

  /** Starts `v` on a fresh fiber (the next macrotask) and returns immediately. */
  def fork(v: => Any < Async)(using Frame): Unit =
    import AllowUnsafe.embrace.danger
    Fiber.Unsafe.init(logged(v)); ()

  /** Starts `v` on a fresh fiber and completes the future with its result. */
  def future[A](v: => A < (Async & Abort[Throwable]))(using Frame): Future[A] =
    import AllowUnsafe.embrace.danger
    Fiber.Unsafe.init(v).toFuture()

  /** `v` with any escaping failure logged instead of propagated. */
  def logged(v: => Any < Async)(using Frame): Unit < Async =
    Abort.run[Throwable](Sync.defer(v)).map {
      case Result.Success(_) => Kyo.unit
      case failure           => Log.error(s"UI task failed: $failure")
    }
end Run
