package mpbuilder.ui.kit.reactive

import com.raquo.laminar.api.L.*
import com.raquo.laminar.codecs.StringAsIsCodec
import com.raquo.laminar.keys.{EventProcessor, EventProp, HtmlAttr, HtmlProp}
import com.raquo.laminar.modifiers.EventListener
import org.scalajs.dom

import scala.concurrent.{ExecutionContext, Future, Promise}
import scala.util.Failure
import scala.util.control.NonFatal

/** Runs UI event handlers (`run` / `runWith` on Laminar event props) and background loads
  * ([[mpbuilder.ui.kit.task.Loaders]]), tracking any returned `Future`s until they finish and logging failures.
  *
  * The browser runs one thread, so the bookkeeping here is plain mutable state.
  */
object UiRuntime:

  private var inFlight = 0

  /** Executes `program`; if it returns a `Future`, tracks it until completion and logs any failure. Synchronous
    * `NonFatal` exceptions are caught and logged to the console.
    */
  def run(program: => Any): Unit =
    try
      program match
        case f: Future[?] =>
          f.onComplete {
            case Failure(e) => report(e)
            case _          => ()
          }(using ExecutionContext.parasitic)
          val _ = track(f)
        case _ => ()
    catch case NonFatal(e) => report(e)

  /** Like [[run]], but stops tracking (and suppresses failure logging of) a returned `Future` if `scope` closes first,
    * so [[idle]] and `Loaders.settled` do not wait on superseded or abandoned loads.
    */
  private[kit] def runScoped(scope: UiScope)(program: => Any): Unit =
    if scope.isClosed then return
    try
      program match
        case f: Future[?] =>
          if !scope.isClosed then
            var done = false
            def finish(): Unit =
              if !done then
                done = true
                inFlight = math.max(0, inFlight - 1)
            inFlight += 1
            scope.onClose(finish())
            f.onComplete {
              case Failure(e) =>
                if !scope.isClosed then report(e)
                finish()
              case _ => finish()
            }(using ExecutionContext.parasitic)
        case _ => ()
    catch case NonFatal(e) => if !scope.isClosed then report(e)

  /** Tracks a `Future` started elsewhere until it completes. */
  def track[A](f: Future[A]): Future[A] =
    inFlight += 1
    f.onComplete(_ => inFlight = math.max(0, inFlight - 1))(using ExecutionContext.parasitic)
    f

  /** No tracked `Future` is currently running. */
  def idle: Boolean = inFlight == 0

  /** Completes after `ms` milliseconds via `window.setTimeout` (not tracked in [[inFlight]]). */
  def delay(ms: Int): Future[Unit] =
    val p = Promise[Unit]()
    val _ = dom.window.setTimeout(() => { val _ = p.trySuccess(()) }, ms.toDouble)
    p.future

  /** Completes on the next macrotask turn via `setTimeout(0)` (draining pending microtasks first). */
  def nextTick(): Future[Unit] = delay(0)

  private def report(e: Throwable): Unit =
    dom.console.error(s"UI program failed: $e")

/** Runs `program` when the event fires (`onClick.run(state.openCatalog())`), tracking any returned `Future`. */
extension [Ev <: dom.Event, V](processor: EventProcessor[Ev, V])
  def run(program: => Any): EventListener[Ev, V] = processor --> (_ => UiRuntime.run(program))

  /** Runs `f` with the event's (processed) value (`onInput.mapToValue.runWith(state.setQuery)`). */
  def runWith(f: V => Any): EventListener[Ev, V] = processor --> (v => UiRuntime.run(f(v)))

extension [Ev <: dom.Event](prop: EventProp[Ev])
  def run(program: => Any): EventListener[Ev, Ev] = prop --> (_ => UiRuntime.run(program))

  def runWith(f: Ev => Any): EventListener[Ev, Ev] = prop --> (ev => UiRuntime.run(f(ev)))

/** Trusted markup rendered as the element's content (`div(innerHtml := svgMarkup)`); never user input. */
val innerHtml: HtmlProp[String, String] = htmlProp("innerHTML", StringAsIsCodec)

/** A plain string attribute (`attr("aria-modal") := "true"`). */
def attr(name: String): HtmlAttr[String] = htmlAttr(name, StringAsIsCodec)
