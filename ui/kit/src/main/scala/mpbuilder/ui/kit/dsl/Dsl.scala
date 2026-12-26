package mpbuilder.ui.kit.dsl

import com.raquo.laminar.api.L.{*, given}
import com.raquo.laminar.codecs.StringAsIsCodec
import com.raquo.laminar.keys.{EventProcessor, EventProp, HtmlAttr, HtmlProp}
import com.raquo.laminar.modifiers.EventListener
import cats.data.EitherT
import cats.effect.IO
import scala.util.NotGiven
import mpbuilder.ui.kit.state.Ref
import mpbuilder.ui.kit.task.Run
import org.scalajs.dom
import scala.language.implicitConversions

/** A piece of view: an element, a text, several of them, or nothing — anything that can go into an element. */
type UI = Modifier[HtmlElement]

object UI:
  val empty: UI = emptyMod

  /** Several pieces rendered in place, in order. */
  def fragment(parts: UI*): UI = Modifier[HtmlElement](el => parts.foreach(_.apply(el)))

  /** `ui` while `cond` holds, nothing otherwise. */
  def when(cond: Signal[Boolean])(ui: => UI): UI = cond.distinct.render(on => if on then ui else empty)

/** Renders `ui` in a box that does not take part in layout (`display: contents`), so a reactive region can hold any
  * number of children (or none) without changing the flex layout or the CSS child selectors around it.
  */
def contents(ui: UI): HtmlElement = div(cls := "mp-contents", ui)

extension [A](signal: Signal[A])
  /** A reactive region: re-renders `f` with every new value (Airstream signals only emit on change).
    *
    * Re-rendering replaces the region's DOM, so the region carries over what the user was doing in it: the focused
    * control and its caret, and the scroll offsets of scrolled boxes (see [[Preserve]]).
    */
  def render(f: A => UI): UI =
    var current: Option[HtmlElement] = None
    // A fresh inserter (and fresh elements) on every mount: a Laminar `child <--` that re-mounts and gets back the
    // element it already shows drops it, and views are re-mounted (a route region re-wrapping a cached page view).
    onMountInsert[HtmlElement] { _ =>
      child <-- signal.map { a =>
        val snapshot = current.flatMap(el => Preserve.capture(el.ref))
        val next     = contents(f(a))
        snapshot.foreach(snap => next.amend(onMountCallback(ctx => snap.restore(ctx.thisNode.ref))))
        current = Some(next)
        next
      }
    }

  /** Pairs the latest values of both signals (nested, unlike Airstream's flattening `combineWith`). */
  def combineLatest[B](other: Signal[B]): Signal[(A, B)] = Signal.combineWithFn(signal, other)((a, b) => (a, b))
  def combineLatest[B](other: Ref[B]): Signal[(A, B)]    = combineLatest(other.signal)

  /** `map` that only emits when the projected value actually changes. */
  def mapDistinct[B](f: A => B): Signal[B] = signal.map(f).distinct

  /** The signal's current value, read once (inside an `IO` workflow). */
  def current: IO[A] = IO(peek())

  /** The signal's current value, read once: observes it for an instant, so a derived signal computes its value from
    * its sources' current values even when nothing else observes it.
    */
  def peek(): A =
    val owner = new com.raquo.airstream.ownership.ManualOwner
    try signal.observe(using owner).now()
    finally owner.killSubscriptions()

extension [A](ref: Ref[A])
  def render(f: A => UI): UI                             = ref.signal.render(f)
  def combineLatest[B](other: Signal[B]): Signal[(A, B)] = ref.signal.combineLatest(other)
  def combineLatest[B](other: Ref[B]): Signal[(A, B)]    = ref.signal.combineLatest(other.signal)
  def mapDistinct[B](f: A => B): Signal[B]               = ref.signal.mapDistinct(f)

/** A ref is a signal of its value (like Kyo's `SignalRef`), so it can go wherever a signal is expected. */
implicit def refToSignal[A](ref: Ref[A]): Signal[A] = ref.signal

/** A reactive translated (or otherwise derived) text renders as a text node. */
implicit def signalTextToUI(text: Signal[String]): UI = child.text <-- text

// ── Event handlers running IO workflows ─────────────────────────────────────────────────────────────────────────────

// `run` / `runWith` require a plain result: `io.map(x => otherIO)` (Kyo's flattening `map`, ported as is) yields an
// `IO[IO[…]]` whose inner effect would silently never run — such a handler does not compile.

extension [Ev <: dom.Event, V](events: EventProcessor[Ev, V])
  /** Runs `effect` on every event: synchronously inside the event as far as it goes (state changes), the rest on a
    * fiber from its first wait (see [[Run.handle]]) — handlers set state, they never await the network.
    */
  def run[A](effect: => IO[A])(using NotGiven[A <:< IO[?]], NotGiven[A <:< EitherT[?, ?, ?]]): EventListener[Ev, V] =
    events --> (_ => Run.handle(effect))

  /** Runs `f(value)` on every event (see [[run]]). */
  def runWith[A](f: V => IO[A])(using NotGiven[A <:< IO[?]], NotGiven[A <:< EitherT[?, ?, ?]]): EventListener[Ev, V] =
    events --> (v => Run.handle(f(v)))

extension [Ev <: dom.Event](event: EventProp[Ev])
  def run[A](effect: => IO[A])(using NotGiven[A <:< IO[?]], NotGiven[A <:< EitherT[?, ?, ?]]): EventListener[Ev, Ev] =
    EventProcessor.empty(event).run(effect)
  def runWith[A](f: Ev => IO[A])(using
      NotGiven[A <:< IO[?]],
      NotGiven[A <:< EitherT[?, ?, ?]]
  ): EventListener[Ev, Ev] =
    EventProcessor.empty(event).runWith(f)

/** Clicks on the element itself, not on its children (modal backdrops). */
def onClickSelf: EventProcessor[dom.MouseEvent, dom.MouseEvent] = onClick.filter(e => e.target == e.currentTarget)

/** The key belongs to an input method that is still composing a character. */
def isComposing(e: dom.KeyboardEvent): Boolean =
  e.asInstanceOf[scala.scalajs.js.Dynamic].isComposing.asInstanceOf[scala.scalajs.js.UndefOr[Boolean]].getOrElse(false)

/** Enter, but not the one that ends the composition of a character. */
def onEnter: EventProcessor[dom.KeyboardEvent, dom.KeyboardEvent] =
  onKeyDown.filter(e => e.key == "Enter" && !isComposing(e))

// ── Bindings: a constant, a signal, or two-way to a Ref ───────────────────────────────────────────────────────────

def bindValue(v: String): UI         = value := v
def bindValue(v: Signal[String]): UI = value <-- v

/** Two-way: shows the ref and writes every keystroke (or selected option) back synchronously. */
def bindValue(v: Ref[String]): UI = UI.fragment(value <-- v.signal, onInput.mapToValue --> v.writer)

def bindChecked(v: Boolean): UI         = checked := v
def bindChecked(v: Signal[Boolean]): UI = checked <-- v

/** Two-way: shows the ref and writes every toggle back synchronously. */
def bindChecked(v: Ref[Boolean]): UI = UI.fragment(checked <-- v.signal, onChange.mapToChecked --> v.writer)

extension [V, DomV](prop: HtmlProp[V, DomV])
  def bind(v: V): UI         = prop := v
  def bind(v: Signal[V]): UI = prop <-- v

extension [V](attr: HtmlAttr[V])
  def bind(v: V): UI         = attr := v
  def bind(v: Signal[V]): UI = attr <-- v

/** Trusted markup (e.g. an SVG rendered by the shared design renderer) as the element's content. */
def rawHtml(html: String): UI = htmlProp("innerHTML", StringAsIsCodec) := html

/** An `aria-*` attribute Laminar has no typed key for (`aria-modal`, ...). */
def ariaAttr(name: String): HtmlAttr[String] = htmlAttr(s"aria-$name", StringAsIsCodec)

/** The `indeterminate` property of a checkbox (a dash, not a tick). */
val indeterminate: HtmlProp[Boolean, Boolean] = htmlProp("indeterminate", com.raquo.laminar.codecs.BooleanAsIsCodec)

// ── Input filters ─────────────────────────────────────────────────────────────────────────────────────────────────

/** Characters a text input accepts while typing (numeric fields are text inputs so the caret survives re-renders). */
enum InputFilter derives CanEqual:
  case Digits, Decimal

  def accepts(c: Char): Boolean = this match
    case Digits  => c.isDigit
    case Decimal => c.isDigit || c == '.' || c == ','

/** Drops typed characters `filter` does not accept (keeping the caret in place). Put it before other input handlers. */
def inputFilter(filter: InputFilter): UI = UI.fragment(
  dataAttr("filter") := filter.toString.toLowerCase,
  onInput --> { ev =>
    ev.target match
      case el: dom.HTMLInputElement =>
        val raw     = el.value
        val cleaned = raw.filter(filter.accepts)
        if cleaned != raw then
          val caret = el.selectionStart - (raw.length - cleaned.length)
          el.value = cleaned
          el.setSelectionRange(caret.max(0), caret.max(0))
      case _ => ()
  }
)

// ── Keyboard ──────────────────────────────────────────────────────────────────────────────────────────────────────

/** The typed identity of a key: named non-printable keys, `Char` for printable ones, `Unknown` for anything else. */
enum Keyboard derives CanEqual:
  case Enter, Tab, Escape, Backspace, Delete, Space
  case Home, End, PageUp, PageDown
  case ArrowUp, ArrowDown, ArrowLeft, ArrowRight
  case Char(c: scala.Char)
  case Unknown(raw: String)

object Keyboard:
  def fromString(s: String): Keyboard = s match
    case "Enter"                => Enter
    case "Tab"                  => Tab
    case "Escape"               => Escape
    case "Backspace"            => Backspace
    case "Delete"               => Delete
    case " "                    => Space
    case "Home"                 => Home
    case "End"                  => End
    case "PageUp"               => PageUp
    case "PageDown"             => PageDown
    case "ArrowUp"              => ArrowUp
    case "ArrowDown"            => ArrowDown
    case "ArrowLeft"            => ArrowLeft
    case "ArrowRight"           => ArrowRight
    case one if one.length == 1 => Char(one.head)
    case other                  => Unknown(other)

  def of(e: dom.KeyboardEvent): Keyboard = fromString(e.key)

// ── Re-render preservation ───────────────────────────────────────────────────────────────────────────────────────

/** What a re-rendered region keeps: the focused control (with its caret / selection) and the scroll offsets of
  * scrolled boxes, found again in the new DOM by their position (child-element index path) inside the region —
  * the region re-renders the same view, so the structure matches.
  */
object Preserve:

  final class Snapshot(
      focus: Option[(List[Int], Option[(Int, Int)])],
      scrolls: List[(List[Int], Double, Double)]
  ):
    def restore(root: dom.Element): Unit =
      scrolls.foreach { (path, top, left) =>
        resolve(root, path).foreach { el =>
          el.scrollTop = top
          el.scrollLeft = left
        }
      }
      focus.foreach { (path, selection) =>
        resolve(root, path).foreach {
          case el: dom.HTMLElement =>
            el.focus()
            selection.foreach((start, end) => setSelection(el, start, end))
          case _ => ()
        }
      }

  def capture(root: dom.Element): Option[Snapshot] =
    val active  = Option(dom.document.activeElement).filter(a => a != root && root.contains(a))
    val focus   = active.flatMap(a => pathOf(root, a).map(p => p -> selectionOf(a)))
    val scrolls = List.newBuilder[(List[Int], Double, Double)]
    def walk(el: dom.Element, path: List[Int]): Unit =
      if el.scrollTop != 0 || el.scrollLeft != 0 then scrolls += ((path.reverse, el.scrollTop, el.scrollLeft))
      var i = 0
      val n = el.children.length
      while i < n do
        walk(el.children(i), i :: path)
        i += 1
    walk(root, Nil)
    val all = scrolls.result()
    if focus.isEmpty && all.isEmpty then None else Some(Snapshot(focus, all))

  private def pathOf(root: dom.Element, target: dom.Element): Option[List[Int]] =
    var path: List[Int]   = Nil
    var node: dom.Element = target
    var ok                = true
    while ok && node != root do
      node.parentNode match
        case parent: dom.Element =>
          path = parent.children.indexOf(node) :: path
          node = parent
        case _ => ok = false
    Option.when(ok)(path)

  private def resolve(root: dom.Element, path: List[Int]): Option[dom.Element] =
    path.foldLeft(Option(root))((el, i) => el.flatMap(e => Option.when(i < e.children.length)(e.children(i))))

  private def selectionOf(el: dom.Element): Option[(Int, Int)] =
    el match
      case input: dom.HTMLInputElement =>
        try Some((input.selectionStart, input.selectionEnd))
        catch case _: Throwable => None
      case area: dom.HTMLTextAreaElement => Some((area.selectionStart, area.selectionEnd))
      case _                             => None

  private def setSelection(el: dom.HTMLElement, start: Int, end: Int): Unit =
    el match
      case input: dom.HTMLInputElement =>
        try input.setSelectionRange(start, end)
        catch case _: Throwable => ()
      case area: dom.HTMLTextAreaElement => area.setSelectionRange(start, end)
      case _                             => ()
end Preserve
