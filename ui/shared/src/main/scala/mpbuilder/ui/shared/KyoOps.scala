package mpbuilder.ui.shared

import kyo.*

/** Small Kyo combinators for the UI (the backend's `mpbuilder.shared` helpers are cats-effect). */
object KyoOps:

  extension [A](opt: Option[A])
    /** Lifts an `Option` into `Abort`, failing with `error` when empty. */
    def orAbortWith[E](error: => E)(using Frame): A < Abort[E] =
      opt match
        case Some(a) => a
        case None    => Abort.fail(error)

  extension [A, S](effect: Option[A] < S)
    /** Fails with `error` when the effect yields `None`. */
    def someOrAbort[E](error: => E)(using Frame): A < (S & Abort[E]) =
      effect.map {
        case Some(a) => a
        case None    => Abort.fail(error)
      }

  extension [A, S](effect: A < S)
    /** Replaces the result of `effect` with `value`. */
    inline def as[B](inline value: => B)(using inline frame: Frame): B < S = effect.map(_ => value)

  extension [A](ref: AtomicRef[A])
    /** Atomically updates the value, discarding the result. */
    inline def update(inline f: A => A)(using inline frame: Frame): Unit < Sync = ref.updateAndGet(f).unit

    /** Atomically computes a result and the next value in one step. */
    def modify[B](f: A => (B, A))(using Frame): B < Sync =
      Sync.defer {
        @scala.annotation.tailrec
        def loop(): B =
          import AllowUnsafe.embrace.danger
          val current     = ref.unsafe.get()
          val (out, next) = f(current)
          if ref.unsafe.compareAndSet(current, next) then out else loop()
        loop()
      }

  /** Current wall-clock time as a `java.time.Instant` (domain models use `java.time`). */
  def now(using Frame): java.time.Instant < Sync = Clock.now.map(_.toJava)
