package mpbuilder.ui.kit.reactive

import scala.collection.mutable.ListBuffer
import scala.util.control.NonFatal

/** Cooperative cancellation and resource-lifetime scope for UI observations and loads.
  *
  * Finalizers registered via [[onClose]] run once in LIFO order when [[close]] is called (or immediately if the scope
  * is already closed). Child scopes created via [[child]] are closed automatically when their parent closes.
  */
final class UiScope extends AutoCloseable:
  private var closed     = false
  private val finalizers = ListBuffer.empty[() => Unit]

  def isClosed: Boolean = closed

  /** Registers `fn` to run when this scope closes. If already closed, runs `fn` immediately. */
  def onClose(fn: => Unit): Unit =
    if closed then runSafe(() => fn)
    else
      val _ = finalizers += (() => fn)

  /** Creates a child scope automatically closed when this scope closes (and detached if closed earlier). */
  def child(): UiScope =
    val c = new UiScope
    if closed then c.close()
    else
      val entry: () => Unit = () => c.close()
      val _                 = finalizers += entry
      c.onClose {
        if !closed then
          val _ = finalizers -= entry
      }
    c

  /** Idempotently closes this scope and runs registered finalizers in LIFO order, catching `NonFatal`. */
  def close(): Unit =
    if !closed then
      closed = true
      val snapshot = finalizers.toList.reverse
      finalizers.clear()
      snapshot.foreach(runSafe)

  private def runSafe(fn: () => Unit): Unit =
    try fn()
    catch case NonFatal(_) => ()
