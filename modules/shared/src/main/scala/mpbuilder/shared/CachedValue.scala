package mpbuilder.shared

import cats.effect.{Deferred, IO, Ref}
import cats.syntax.all.*

/** A lazily loaded, invalidatable in-process copy of one value (read-through cache).
  *
  * Stores the in-flight or completed load as a [[Deferred]] in a single [[Ref]].
  *
  *   - The first [[get]] runs `load`; later calls return the same value without running it again.
  *   - Concurrent callers during a load share that single in-flight load (no thundering herd).
  *   - [[invalidate]] drops the slot; the next [[get]] reloads. A load that was already running
  *     when [[invalidate]] was called still answers its waiters, and never overwrites or evicts a
  *     newer entry.
  *   - A failed load is not cached; the next [[get]] retries.
  *
  * Used to keep document-shaped configuration (catalog, pricelists, …) in memory between requests.
  * The cache is per-process: it is only coherent while every write goes through the same instance
  * (one application instance per database — the current deployment model).
  */
final class CachedValue[A] private (
    slot: Ref[IO, Option[Deferred[IO, Either[Throwable, A]]]],
    load: => IO[A]
):

  def get: IO[A] =
    slot.get.flatMap {
      case Some(promise) => promise.get.rethrow
      case None          =>
        IO.deferred[Either[Throwable, A]].flatMap { fresh =>
          IO.uncancelable { poll =>
            slot
              .modify {
                case None     => (Some(fresh), true)
                case existing => (existing, false)
              }
              .flatMap { won =>
                if won then
                  // The load runs in its own fiber so an interrupted caller can't leave waiters hanging.
                  load.attempt.flatMap(settle(fresh, _)).start *> poll(fresh.get.rethrow)
                else poll(get)
              }
          }
        }
    }

  private def settle(promise: Deferred[IO, Either[Throwable, A]], result: Either[Throwable, A]): IO[Unit] =
    result match
      case Right(_) => promise.complete(result).void
      case Left(_)  => clearSlot(promise) *> promise.complete(result).void

  private def clearSlot(promise: Deferred[IO, Either[Throwable, A]]): IO[Unit] =
    slot.update {
      case Some(curr) if curr eq promise => None
      case other                         => other
    }

  /** Drops the cached value (call after every write of the underlying data). */
  def invalidate: IO[Unit] = slot.set(None)

object CachedValue:
  def init[A](load: => IO[A]): IO[CachedValue[A]] =
    IO.ref(Option.empty[Deferred[IO, Either[Throwable, A]]]).map(new CachedValue(_, load))
