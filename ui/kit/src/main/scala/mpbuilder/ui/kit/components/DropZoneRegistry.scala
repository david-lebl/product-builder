package mpbuilder.ui.kit.components

import scala.collection.mutable

/** Pure-Scala registry of drop zones keyed by element id, letting a thin platform listener (browser drag & drop,
  * native file inputs) dispatch picked items of type `F` into UI handlers without coupling to DOM details.
  */
class DropZoneRegistry[F]:

  private val handlers = mutable.HashMap.empty[String, F => Unit]

  def register(zoneId: String, handler: F => Unit): Unit =
    val _ = handlers.put(zoneId, handler)

  def unregister(zoneId: String): Unit =
    val _ = handlers.remove(zoneId)

  def lookup(zoneId: String): Option[F => Unit] =
    handlers.get(zoneId)

  def dispatch(zoneId: String, item: F): Unit =
    lookup(zoneId).foreach(_(item))

object DropZoneRegistry:
  def make[F](): DropZoneRegistry[F] = new DropZoneRegistry[F]
