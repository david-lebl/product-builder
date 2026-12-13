package mpbuilder.ui.kit.components

import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import scala.collection.mutable

/** Pure-Scala registry of drop zones keyed by element id, letting a thin platform listener (browser drag & drop,
  * native file inputs) dispatch picked items of type `F` into `IO` handlers.
  */
class DropZoneRegistry[F]:

  private val handlers = mutable.HashMap.empty[String, F => IO[Unit]]

  def register(zoneId: String, handler: F => IO[Unit]): Unit =
    handlers.synchronized {
      handlers.put(zoneId, handler)
      ()
    }

  def unregister(zoneId: String): Unit =
    handlers.synchronized {
      handlers.remove(zoneId)
      ()
    }

  def lookup(zoneId: String): Option[F => IO[Unit]] =
    handlers.synchronized(handlers.get(zoneId))

  def dispatch(zoneId: String, item: F): IO[Unit] =
    lookup(zoneId) match
      case Some(fn) => fn(item)
      case None     => IO.unit
