package mpbuilder.testkit

import zio.*
import zio.test.*

import scala.collection.mutable.ListBuffer

/** Base class of every backend spec: ZIO Test underneath, with a compact nested-block layout.
  *
  * {{{
  * object OrderSpec extends ZSpec: // an object: ZIO Test discovers only objects
  *   "Order placement" - {
  *     "rejects an empty cart" in {
  *       for res <- service.place(cmd).either
  *       yield assert(res == Left(OrderError.EmptyCart))
  *     }
  *   }
  * }}}
  *
  *   - A test body is either a plain block (assertions only) or a `ZIO` (run inside a `Scope`); the test passes when
  *     it completes and fails on a typed failure, a defect or a broken [[assert]].
  *   - [[assert]] throws, so several may follow each other (the message shows the failing expression).
  *   - Tests run sequentially within a spec, on the live clock/random/system (domain code reads `Clock.instant`).
  */
abstract class ZSpec extends ZIOSpecDefault:

  private val roots                                  = ListBuffer.empty[Spec[Any, Any]]
  private var open: List[ListBuffer[Spec[Any, Any]]] = List(roots)

  private def register(spec: Spec[Any, Any]): Unit = open.head += spec: Unit

  /** A test name with options (`"slow path".timeout(2.minutes) in { … }`). */
  final class Leaf(name: String, aspects: List[TestAspectPoly]):
    infix def timeout(d: Duration): Leaf = Leaf(name, aspects :+ TestAspect.timeout(d))
    infix def in(body: => Any): Unit     =
      val base: Spec[Any, Any] = test(name)(ZIO.scoped[Any](ZSpec.asEffect(body)).as(assertCompletes))
      register(aspects.foldLeft(base)(_ @@ _))

  extension (name: String)
    /** A group of tests. */
    def -(body: => Unit): Unit =
      val children = ListBuffer.empty[Spec[Any, Any]]
      open = children :: open
      try body
      finally open = open.tail
      register(suite(name)(children.toSeq*))

    /** A test. */
    infix def in(body: => Any): Unit = Leaf(name, Nil).in(body)

    infix def timeout(d: Duration): Leaf = Leaf(name, List(TestAspect.timeout(d)))

  /** Fails the test with `cond`'s source text (and `clue`) when `cond` is false. */
  inline def assert(inline cond: Boolean, inline clue: Any = ""): Unit =
    ${ AssertMacro.impl('cond, 'clue) }

  /** Fails the test unconditionally. */
  def fail(message: String): Nothing = throw new AssertionError(message)

  /** An explicit "nothing to check" test result. */
  val succeed: Unit = ()

  final override def spec: Spec[TestEnvironment & Scope, Any] =
    suite(getClass.getSimpleName.stripSuffix("$"))(
      roots.toSeq*
    ) @@ TestAspect.withLiveEnvironment @@ TestAspect.sequential

object ZSpec:
  def failed(code: String, clue: Any): Nothing =
    val suffix = clue match
      case "" => ""
      case c  => s" — $c"
    throw new AssertionError(s"assertion failed: $code$suffix")

  private[testkit] def asEffect(body: => Any): ZIO[Scope, Any, Any] =
    ZIO.suspendSucceed {
      body match
        case z: ZIO[?, ?, ?] => z.asInstanceOf[ZIO[Scope, Any, Any]]
        case _               => ZIO.unit
    }
