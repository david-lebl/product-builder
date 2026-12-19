package mpbuilder.testkit

import scala.collection.mutable.ListBuffer
import scala.concurrent.Future
import scala.concurrent.duration.*

/** Base class of every backend and UI spec: MUnit underneath, with a compact nested-block layout.
  *
  * {{{
  * class OrderSpec extends OxSpec:
  *   "Order placement" - {
  *     "rejects an empty cart" in {
  *       val res = service.place(cmd)
  *       assert(res == Left(OrderError.EmptyCart))
  *     }
  *   }
  * }}}
  *
  *   - A test body is a plain block (or returns `Either[E, A]` where `Left` fails, or `Future[Any]` in UI specs).
  *   - [[assert]] throws on failure, printing both sides of `==` / `!=`.
  *   - On the JVM, each test runs inside an Ox `supervised` scope with a timeout; [[scoped]] / [[autoClose]] register
  *     finalizers released in LIFO order when the test ends.
  */
abstract class OxSpec extends munit.Suite:

  protected def defaultTimeout: FiniteDuration = 2.minutes

  private val registered           = ListBuffer.empty[Test]
  private var groups: List[String] = Nil
  private val finalizers           = new java.util.ArrayDeque[() => Unit]()

  final override def munitTests(): Seq[Test] = registered.toList

  final class Leaf(name: String, limit: Option[FiniteDuration]):
    infix def timeout(d: FiniteDuration): Leaf = Leaf(name, Some(d))

    infix def in(body: => Any)(using loc: munit.Location): Unit =
      val fullName = (name :: groups).reverse.mkString(" / ")
      val within   = limit.getOrElse(defaultTimeout)
      val run: () => Future[Any] = () =>
        PlatformSpecRunner.run(within, () => drainFinalizers())(() => body)
      registered += new Test(fullName, run, Set.empty, loc): Unit

  private def drainFinalizers(): Unit =
    while true do
      val fn = finalizers.synchronized(finalizers.pollFirst())
      if fn == null then return
      try fn()
      catch case _: Throwable => ()

  /** Registers an `AutoCloseable` to be closed when the current test finishes. */
  protected def autoClose[A <: AutoCloseable](resource: A): A =
    finalizers.synchronized(finalizers.push(() => resource.close()))
    resource

  /** Registers an arbitrary cleanup callback to run when the current test finishes. */
  protected def onFinish(cleanup: => Unit): Unit =
    finalizers.synchronized(finalizers.push(() => cleanup))

  extension (name: String)
    def -(body: => Unit): Unit =
      groups = name :: groups
      try body
      finally groups = groups.tail

    infix def in(body: => Any)(using loc: munit.Location): Unit = Leaf(name, None).in(body)

    infix def timeout(d: FiniteDuration): Leaf = Leaf(name, Some(d))

  inline def assert(inline cond: Boolean, inline clue: Any = ""): Unit =
    ${ AssertMacro.impl('cond, 'clue) }

  def fail(message: String): Nothing = throw new AssertionError(message)

  val succeed: Unit = ()

object OxSpec:
  def failed(code: String, clue: Any): Nothing =
    val suffix = clue match
      case "" => ""
      case c  => s" — $c"
    throw new AssertionError(s"assertion failed: $code$suffix")

  private[testkit] def checkResult(value: Any): Unit = value match
    case Left(e) => throw new AssertionError(s"test returned Left($e)")
    case _       => ()
