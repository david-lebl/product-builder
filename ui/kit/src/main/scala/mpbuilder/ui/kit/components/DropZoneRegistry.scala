package mpbuilder.ui.kit.components

import kyo.*
import scala.collection.mutable

/** Pure-Scala registry of drop zones keyed by element id, letting a thin platform listener (browser drag & drop,
  * native file inputs) dispatch picked items of type `F` into Kyo UI handlers without the UI importing any DOM API.
  */
class DropZoneRegistry[F]:

  private val handlers = mutable.HashMap.empty[String, F => Unit < Async]

  def register(zoneId: String, handler: F => Unit < Async): Unit =
    handlers.synchronized {
      handlers.put(zoneId, handler)
      ()
    }

  def unregister(zoneId: String): Unit =
    handlers.synchronized {
      handlers.remove(zoneId)
      ()
    }

  def lookup(zoneId: String): Option[F => Unit < Async] =
    handlers.synchronized(handlers.get(zoneId))

  def dispatch(zoneId: String, item: F): Unit < Async =
    lookup(zoneId) match
      case Some(fn) => fn(item)
      case None     => Kyo.unit
