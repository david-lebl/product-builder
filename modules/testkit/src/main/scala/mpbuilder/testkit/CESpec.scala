package mpbuilder.testkit

import cats.data.EitherT
import cats.effect.{IO, Resource}
import cats.syntax.all.*
import cats.effect.unsafe.IORuntime

import scala.collection.mutable.ListBuffer
import scala.concurrent.Future
import scala.concurrent.duration.*

/** Base class of every backend spec: munit underneath, running cats-effect test bodies in a compact nested layout.
  *
  * {{{
  * class OrderSpec extends CESpec:
  *   "Order placement" - {
  *     "rejects an empty cart" in {
  *       for res <- service.place(cmd).value
  *       yield assert(res == Left(OrderError.EmptyCart))
  *     }
  *   }
  * }}}
  *
  *   - A test body is a plain block (assertions only), an `IO`, an `EitherT[IO, E, A]` (a `Left` fails the test) or a
  *     `Resource[IO, A]` (acquired and released); the test passes when it completes and fails on an error, a `Left`
  *     or a broken [[assert]].
  *   - [[assert]] throws, so several may follow each other (the message shows the failing expression and, for
  *     `==` / `!=`, both values).
  *   - Tests run sequentially within a spec, on the global `IORuntime` and the real clock (domain code reads
  *     `IO.realTimeInstant`); [[ManualClock]] runs a body under virtual time instead.
  *
  * It extends `munit.Suite` rather than `FunSuite`, so the only `assert` in scope is the macro below.
  */
abstract class CESpec extends munit.Suite:

  /** The runtime test bodies run on. */
  protected given testIORuntime: IORuntime = IORuntime.global

  /** Applied to every test that sets no `timeout` of its own. */
  protected def defaultTimeout: FiniteDuration = 2.minutes

  private val registered                     = ListBuffer.empty[Test]
  private val finalizers                     = new CESpec.Finalizers
  private var groups: List[String]           = Nil
  final override def munitTests(): Seq[Test] = registered.toList

  /** A test name with options (`"slow path".timeout(5.minutes) in { … }`). */
  final class Leaf(name: String, limit: Option[FiniteDuration]):
    infix def timeout(d: FiniteDuration): Leaf = Leaf(name, Some(d))

    infix def in(body: => Any)(using loc: munit.Location): Unit =
      val fullName          = (name :: groups).reverse.mkString(" / ")
      val within            = limit.getOrElse(defaultTimeout)
      val release: IO[Unit] = IO.defer {
        Iterator.continually(Option(finalizers.pollFirst())).takeWhile(_.isDefined).flatten.toList.sequence_
      }
      val run: () => Future[Any] = () =>
        CESpec
          .asIO(body)
          .timeoutTo(within, IO.raiseError(new AssertionError(s"timed out after $within")))
          .guarantee(release)
          .unsafeToFuture()
      registered += new Test(fullName, run, Set.empty, loc): Unit

  extension (name: String)
    /** A group of tests. */
    def -(body: => Unit): Unit =
      groups = name :: groups
      try body
      finally groups = groups.tail

    /** A test. */
    infix def in(body: => Any)(using loc: munit.Location): Unit = Leaf(name, None).in(body)

    infix def timeout(d: FiniteDuration): Leaf = Leaf(name, Some(d))

  /** Fails the test with `cond`'s source text (and `clue`) when `cond` is false. */
  inline def assert(inline cond: Boolean, inline clue: Any = ""): Unit =
    ${ AssertMacro.impl('cond, 'clue) }

  /** Fails the test unconditionally. */
  def fail(message: String): Nothing = throw new AssertionError(message)

  /** An explicit "nothing to check" test result. */
  val succeed: Unit = ()

  extension [A](resource: Resource[IO, A])
    /** Acquires `resource` for the rest of the running test (released, last acquired first, when the test ends) —
      * the counterpart of a Kyo `Scope` around a test body.
      */
    def scoped: IO[A] =
      resource.allocated.flatMap((a, release) => IO(finalizers.push(release)).as(a))

  /** Runs `body` and then releases what it acquired with [[scoped]] (a nested Kyo `Scope.run`); resources acquired
    * before stay open until the test ends.
    */
  def scope[A](body: => IO[A]): IO[A] =
    IO(finalizers.size).flatMap { before =>
      IO.defer(body)
        .guarantee(IO.defer {
          List.fill((finalizers.size - before).max(0))(Option(finalizers.pollFirst())).flatten.sequence_
        })
    }

  extension [E, A](effect: EitherT[IO, E, A])
    /** The success value; a typed failure fails the test (keeps specs in plain `IO` for-comprehensions). */
    def ok: IO[A] = effect.value.flatMap {
      case Right(a) => IO.pure(a)
      case Left(e)  => IO.raiseError(new AssertionError(s"unexpected failure: $e"))
    }

object CESpec:

  /** The finalizers of the running test's [[CESpec.scoped]] resources, last acquired first. A synchronized deque
    * (not `ConcurrentLinkedDeque`, which Scala.js lacks), so the same spec runs on the JVM and on Node.
    */
  final private[testkit] class Finalizers:
    private val deque           = new java.util.ArrayDeque[IO[Unit]]()
    def push(f: IO[Unit]): Unit = deque.synchronized(deque.push(f))
    def pollFirst(): IO[Unit]   = deque.synchronized(deque.pollFirst())
    def size: Int               = deque.synchronized(deque.size)
  def failed(code: String, clue: Any): Nothing =
    val suffix = clue match
      case "" => ""
      case c  => s" — $c"
    throw new AssertionError(s"assertion failed: $code$suffix")

  /** A test body as an effect: `IO` and `Resource` run, an `EitherT`'s `Left` fails, anything else is done. Test
    * helpers that wrap a body (fixtures, `ManualClock.run`) take it as `=> Any` and run it through this.
    */
  def asIO(body: => Any): IO[Unit] =
    IO.defer {
      body match
        case io: IO[?]            => io.flatMap(neverRan)
        case et: EitherT[?, ?, ?] =>
          et.asInstanceOf[EitherT[IO, Any, Any]].value.flatMap {
            case Left(e)  => IO.raiseError(new AssertionError(s"failed with $e"))
            case Right(a) => neverRan(a)
          }
        case r: Resource[?, ?] => r.asInstanceOf[Resource[IO, Any]].use(neverRan)
        case _                 => IO.unit
    }

  /** A body whose result is itself an effect built one `map` too early (`IO[IO[…]]`): that inner effect never ran, so
    * the test would pass without checking anything.
    */
  private def neverRan(result: Any): IO[Unit] = result match
    case _: IO[?] | _: EitherT[?, ?, ?] | _: Resource[?, ?] =>
      IO.raiseError(new AssertionError(s"the test body produced an effect that never ran: $result (map → flatMap?)"))
    case _ => IO.unit
