package mpbuilder.ui.kit.reactive

import com.raquo.laminar.api.L.*
import com.raquo.laminar.codecs.StringAsIsCodec
import com.raquo.laminar.keys.{EventProcessor, EventProp, HtmlAttr, HtmlProp}
import com.raquo.laminar.modifiers.EventListener
import org.scalajs.dom
import zio.*

/** Runs the UI's ZIO programs: event handlers (`run` / `runWith` on Laminar event props) and background loads
  * ([[mpbuilder.ui.kit.task.Loaders]]).
  *
  * A program runs synchronously up to its first asynchronous step (so a click that only updates [[VarRef]]s is
  * rendered before the browser paints), then continues on a background fiber. Every such fiber is tracked until it
  * ends — [[idle]] tells tests and `Loaders.settled` whether anything is still running — and a program that dies is
  * logged, never lost silently.
  *
  * The browser runs one thread, so the bookkeeping here is plain mutable state.
  */
object UiRuntime:

  private val runtime: Runtime[Any] = Runtime.default

  private val running = scala.collection.mutable.Set.empty[Fiber.Runtime[Any, Any]]

  /** Starts `program`; returns at once (after its synchronous prefix). */
  def run(program: UIO[Any]): Unit =
    Unsafe.unsafe { implicit u =>
      runtime.unsafe.runOrFork(program) match
        case Right(exit) => report(exit)
        case Left(fiber) =>
          running += fiber
          fiber.unsafe.addObserver { exit =>
            running -= fiber
            report(exit)
          }
    }

  /** Runs a program that never waits (reads and writes of [[VarRef]]s) to completion right now, for browser glue that
    * needs its result inside a DOM callback. Fails loudly if `program` does suspend.
    */
  def runNow[A](program: UIO[A]): A =
    Unsafe.unsafe(implicit u => runtime.unsafe.run(program).getOrThrowFiberFailure())

  /** Forks `program` as a tracked daemon fiber (not interrupted with its caller) and hands back the fiber. */
  def fork[A](program: UIO[A]): UIO[Fiber.Runtime[Nothing, A]] =
    program.forkDaemon.tap(fiber => ZIO.succeed(track(fiber)))

  /** Tracks a fiber started elsewhere until it ends. */
  def track(fiber: Fiber.Runtime[Any, Any]): Unit =
    running += fiber
    Unsafe.unsafe(implicit u => fiber.unsafe.addObserver(_ => running -= fiber))

  /** No tracked fiber is running. */
  def idle: UIO[Boolean] = ZIO.succeed(running.isEmpty)

  private def report(exit: Exit[Any, Any]): Unit =
    exit match
      case Exit.Failure(cause) if !cause.isInterruptedOnly =>
        dom.console.error(s"UI program failed: ${cause.prettyPrint}")
      case _ => ()

/** Runs `program` when the event fires (`onClick.run(state.openCatalog)`). Programs return `Unit`, so a program
  * that would merely build another one (a `map` that should be a `flatMap`) does not compile.
  */
extension [Ev <: dom.Event, V](processor: EventProcessor[Ev, V])
  def run(program: => UIO[Unit]): EventListener[Ev, V] = processor --> (_ => UiRuntime.run(program))

  /** Runs `f` with the event's (processed) value (`onInput.mapToValue.runWith(state.setQuery)`). */
  def runWith(f: V => UIO[Unit]): EventListener[Ev, V] = processor --> (v => UiRuntime.run(f(v)))

extension [Ev <: dom.Event](prop: EventProp[Ev])
  def run(program: => UIO[Unit]): EventListener[Ev, Ev] = prop --> (_ => UiRuntime.run(program))

  def runWith(f: Ev => UIO[Unit]): EventListener[Ev, Ev] = prop --> (ev => UiRuntime.run(f(ev)))

/** Trusted markup rendered as the element's content (`div(innerHtml := svgMarkup)`); never user input. */
val innerHtml: HtmlProp[String, String] = htmlProp("innerHTML", StringAsIsCodec)

/** A plain string attribute (`attr("aria-modal") := "true"`). */
def attr(name: String): HtmlAttr[String] = htmlAttr(name, StringAsIsCodec)
