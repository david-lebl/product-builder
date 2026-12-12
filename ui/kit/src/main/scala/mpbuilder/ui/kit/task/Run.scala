package mpbuilder.ui.kit.task

import cats.data.EitherT
import cats.effect.IO
import cats.effect.unsafe.IORuntime
import scala.concurrent.Future
import scala.util.NotGiven

/** The bridge from Laminar callbacks (event handlers, mount hooks, boot code) into `IO` workflows, on the global
  * cats-effect runtime.
  *
  * Event handlers never await network I/O: they [[handle]] a short workflow that sets state, and background loads
  * observe that state ([[Loaders]]). A failure that escapes a started workflow is logged, never lost silently.
  */
object Run:

  given runtime: IORuntime = IORuntime.global

  /** Runs `io` synchronously and returns its value: for workflows that only touch UI state (no timers, no I/O).
    * Throws when `io` would have to wait.
    */
  def now[A](io: IO[A]): A =
    io.syncStep(Int.MaxValue).unsafeRunSync() match
      case Right(a) => a
      case Left(_)  => throw new IllegalStateException("Run.now: the workflow suspended (it waits for I/O or time)")

  /** What an event handler does with its workflow: runs it inside the event as far as it goes synchronously (state
    * changes, so controlled inputs never lag), then continues on a fiber from the first point where it would wait
    * (a facade call, a timer). Failures are logged. `io`'s result must be a plain value (an `IO[IO[…]]` built by a
    * `map` that should have been a `flatMap` does not compile).
    */
  def handle[A](io: IO[A])(using NotGiven[A <:< IO[?]], NotGiven[A <:< EitherT[?, ?, ?]]): Unit =
    try
      io.void.syncStep(Int.MaxValue).unsafeRunSync() match
        case Right(_)   => ()
        case Left(rest) => logged(rest).unsafeRunAndForget()
    catch case e: Throwable => logError("UI handler failed", e)

  /** Starts `io` on a fresh fiber and returns immediately. */
  def fork[A](io: IO[A])(using NotGiven[A <:< IO[?]], NotGiven[A <:< EitherT[?, ?, ?]]): Unit =
    logged(io).unsafeRunAndForget()

  /** Starts `io` on a fresh fiber and completes the future with its result. */
  def future[A](io: IO[A]): Future[A] = io.unsafeToFuture()

  /** `io` with any escaping failure logged instead of propagated. */
  def logged(io: IO[Any]): IO[Unit] =
    IO.defer(io).void.handleErrorWith(e => IO(logError("UI task failed", e)))

  private[kit] def logError(what: String, e: Throwable): Unit =
    System.err.println(s"$what: $e")
end Run
