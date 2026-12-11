package mpbuilder.ui.shared

import cats.data.EitherT
import cats.effect.IO
import cats.effect.unsafe.IORuntime
import kyo.*

/** Runs the backend's cats-effect computations (the facades) from Kyo UI code — the counterpart of kyo-cats'
  * `Cats.get`, which is not published for Kyo 1.0.0-RC7 (its last release is RC5).
  *
  * Like kyo-zio's `ZIOs.get`: the `IO` runs on the global cats-effect runtime and completes a Kyo promise; interrupting
  * the Kyo fiber cancels the `IO`. A failed `IO` (a defect) panics the Kyo computation; an `EitherT`'s `Left` becomes
  * an `Abort[E]` failure.
  *
  * Footgun (as with kyo-zio): an `IO` / `EitherT` used where a Kyo value is expected compiles — it is just a value —
  * and never runs. Every facade call goes through `Cats.get`.
  */
object Cats:

  private given runtime: IORuntime = IORuntime.global

  /** The result of `io`, run on the cats-effect runtime. */
  def get[A](io: => IO[A])(using Frame): A < Async =
    Sync.Unsafe.defer {
      val p                = Promise.Unsafe.init[A, Any]()
      val (future, cancel) = io.unsafeToFutureCancelable()
      future.onComplete(r => p.completeDiscard(r.fold(Result.panic, Result.succeed)))(
        scala.concurrent.ExecutionContext.parasitic
      )
      p.onInterrupt(_ => discard(cancel()))
      p.safe.get
    }

  /** The result of `effect`, its typed failure as `Abort[E]`. */
  def get[E, A](effect: => EitherT[IO, E, A])(using Frame, ConcreteTag[E]): A < (Async & Abort[E]) =
    get(effect.value).map {
      case Right(a) => a
      case Left(e)  => Abort.fail(e)
    }

  /** A Kyo computation as an `IO` (the other direction): it runs on its own Kyo fiber when the `IO` runs, a panic
    * fails the `IO`, and cancelling the `IO` interrupts the fiber.
    */
  def run[A](v: => A < Async)(using Frame): IO[A] =
    IO.async[A] { cb =>
      IO {
        import AllowUnsafe.embrace.danger
        val fiber = Fiber.Unsafe.init[Nothing, A](v)
        fiber.onComplete {
          case Result.Success(a) => cb(Right(a.asInstanceOf[A]))
          case Result.Panic(e)   => cb(Left(e))
          case other             => cb(Left(new IllegalStateException(s"Kyo computation failed: $other")))
        }
        Some(IO { discard(fiber.interrupt()) })
      }
    }

  private def discard(a: Any): Unit = ()
