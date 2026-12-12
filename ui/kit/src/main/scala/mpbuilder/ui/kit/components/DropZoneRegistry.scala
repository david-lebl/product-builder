package mpbuilder.ui.kit.components

import zio.*
import mpbuilder.ui.kit.reactive.*

import scala.collection.mutable

/** Pure-Scala registry of drop zones keyed by element id, letting a thin platform listener (browser drag & drop,
  * native file inputs) dispatch picked items of type `F` into ZIO UI handlers without coupling to DOM details.
  */
class DropZoneRegistry[F]:

  private val handlers = mutable.HashMap.empty[String, F => UIO[Unit]]

  def register(zoneId: String, handler: F => UIO[Unit]): Unit =
    handlers.synchronized {
      handlers.put(zoneId, handler)
      ()
    }

  def unregister(zoneId: String): Unit =
    handlers.synchronized {
      handlers.remove(zoneId)
      ()
    }

  def lookup(zoneId: String): Option[F => UIO[Unit]] =
    handlers.synchronized(handlers.get(zoneId))

  def dispatch(zoneId: String, item: F): UIO[Unit] =
    lookup(zoneId) match
      case Some(fn) => fn(item)
      case None     => ZIO.unit
