package mpbuilder.ui.kit.components

import scala.scalajs.js

import zio.*
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom

/** The values of the options [[ComboBox]] and [[MultiSelect]] share; [[OptionListOptions]] sets them. */
final case class OptionListConfig[A] private[components] (
    private[components] val group: A => Live[String] = (_: A) => "",
    private[components] val meta: Option[A => Live[String]] = None,
    private[components] val leading: Option[A => UI] = None,
    private[components] val trailing: Option[A => UI] = None,
    private[components] val search: Option[(Seq[A], String) => Seq[A]] = None,
    private[components] val highlight: String => List[String] = TextMatch.terms
)

/** What the list of a [[ComboBox]] or [[MultiSelect]] shows and how it is searched. */
trait OptionListOptions[A, Self] extends FieldOptions[Self]:
  protected def withList(change: OptionListConfig[A] => OptionListConfig[A]): Self

  /** Headings in the list. Groups are in the order of their first option. */
  def groupBy(group: A => Live[String]): Self = withList(_.copy(group = group))

  /** A second line under the name; found by the search too. */
  def meta(text: A => Live[String]): Self = withList(_.copy(meta = Some(text)))

  /** Content before the name, e.g. a colour or a picture. */
  def leading(content: A => UI): Self = withList(_.copy(leading = Some(content)))

  /** Content at the end, e.g. a weight or a price. */
  def trailing(content: A => UI): Self = withList(_.copy(trailing = Some(content)))

  /** A search of its own in place of the one in names, second lines and groups. */
  def search(find: (Seq[A], String) => Seq[A]): Self = withList(_.copy(search = Some(find)))

  /** The words of a query to highlight in the names; all of them by default. */
  def highlight(words: String => List[String]): Self = withList(_.copy(highlight = words))
end OptionListOptions

/** The searchable list under the input of a [[ComboBox]] or [[MultiSelect]], and its keyboard. The focus stays in the
  * input; the option that Enter takes is announced through `aria-activedescendant`.
  */
final private[components] class OptionList[A](
    fieldId: String,
    values: Live[Seq[A]],
    text: A => Live[String],
    c: OptionListConfig[A],
    isChosen: A => Signal[Boolean],
    firstChosen: () => Option[A],
    choose: A => Unit,
    editable: Signal[Boolean],
    isMultiple: Boolean
)(using i18n: AppI18n[?]):
  import OptionList.*

  private val listId = s"$fieldId-list"

  private val openRef = VarRef(false)
  private val active  = VarRef(0)

  /** What the user is searching for; `None` until they type. */
  private val queryRef = VarRef(Option.empty[String])

  val isOpen: Signal[Boolean]       = openRef.signal
  val query: Signal[Option[String]] = queryRef.signal
  def typed: Option[String]         = queryRef.now()

  private val entries: Signal[Seq[Entry[A]]] = values.signal.flatMapSwitch { all =>
    Signal.combineSeq(all.map { a =>
      val meta = c.meta.fold[Live[String]]("")(_(a)).signal
      Signal.combineWithFn(text(a).signal, c.group(a).signal, meta)(Entry(a, _, _, _))
    })
  }.distinct

  /** What matches the query, in the order shown. */
  private val found: Signal[Seq[Entry[A]]] = entries.combineLatest(queryRef.signal).map { (all, query) =>
    val searched = query.filterNot(_.isBlank)
    val hits     = (searched, c.search) match
      case (None, _)          => all
      case (Some(q), None)    => all.filter(e => TextMatch.matches(s"${e.name} ${e.group} ${e.meta}", q))
      case (Some(q), Some(f)) =>
        val byValue = all.map(e => e.value -> e).toMap
        f(all.map(_.value), q).flatMap(byValue.get)
    val order = hits.map(_.group).distinct.zipWithIndex.toMap
    hits.sortBy(e => order(e.group))
  }

  private val shown: Signal[Seq[Entry[A]]] = found.map(_.take(MaxShown))

  def open(): Unit = if !openRef.now() && editable.peek() then
    val at = firstChosen().fold(-1)(a => shown.peek().indexWhere(_.value == a))
    active.unsafeSet(at.max(0))
    openRef.unsafeSet(true)

  def close(): Unit =
    openRef.unsafeSet(false)
    queryRef.unsafeSet(None)

  def search(query: String): Unit =
    active.unsafeSet(0)
    queryRef.unsafeSet(Some(query))
    open()

  private def optionId(index: Int): String = s"$listId-$index"

  private def moveTo(index: Int): Unit =
    val last = shown.peek().size - 1
    if last >= 0 then
      active.unsafeSet(index.max(0).min(last))
      reveal(dom.document.getElementById(optionId(active.now())))

  private def move(by: Int, wrap: Boolean): Unit =
    val (at, n) = (active.now() + by, shown.peek().size)
    if n > 0 then moveTo(if wrap then (at + n) % n else at)

  /** What the input needs to work with the list. Escape comes from [[Overlay]]. */
  val control: UI = UI.fragment(
    role                     := "combobox",
    autoComplete             := "off",
    ariaAttr("autocomplete") := "list",
    ariaAttr("haspopup")     := "listbox",
    aria.controls            := listId,
    aria.expanded <-- isOpen,
    ariaAttr("activedescendant") <-- Signal
      .combineWithFn(isOpen, active.signal, shown)((on, at, all) => if on && at < all.size then optionId(at) else ""),
    onKeyDown --> { ev =>
      val searching = queryRef.now().exists(_.nonEmpty)
      if !isComposing(ev) && !ev.altKey && !ev.ctrlKey && !ev.metaKey && !ev.shiftKey then
        (Keyboard.of(ev), openRef.now()) match
          case (Keyboard.ArrowDown | Keyboard.ArrowUp, false) => ev.preventDefault(); open()
          case (Keyboard.ArrowDown, true)                     => ev.preventDefault(); move(1, wrap = true)
          case (Keyboard.ArrowUp, true)                       => ev.preventDefault(); move(-1, wrap = true)
          case (Keyboard.PageDown, true)                      => ev.preventDefault(); move(PageStep, wrap = false)
          case (Keyboard.PageUp, true)                        => ev.preventDefault(); move(-PageStep, wrap = false)
          case (Keyboard.Home, true) if !searching            => ev.preventDefault(); moveTo(0)
          case (Keyboard.End, true) if !searching             => ev.preventDefault(); moveTo(Int.MaxValue)
          case (Keyboard.Enter, true)                         =>
            ev.preventDefault() // not a submit of the form
            shown.peek().lift(active.now()).foreach(e => choose(e.value))
          case _ => ()
    }
  )

  /** Opens under the box of the field, which must be positioned. */
  def popup(label: Signal[String], anchor: => dom.Element): UI =
    child.maybe <-- isOpen.map(Option.when(_)(panel(label, anchor)))

  private def panel(label: Signal[String], anchor: => dom.Element): HtmlElement =
    val labels = i18n.locale.map(KitLabels.of(_))
    val placed = shown.map(_.zipWithIndex.map((e, i) => Placed(e, i)))
    val groups = placed.map { all =>
      all.map(_.entry.group).distinct.map(g => g -> all.filter(_.entry.group == g))
    }
    div(
      cls := "mp-popup mp-options",
      onMouseDown.preventDefault --> Observer.empty, // the focus stays in the input
      div(
        idAttr := listId,
        cls    := "mp-options-list",
        role   := "listbox",
        if isMultiple then ariaAttr("multiselectable") := "true" else UI.empty,
        aria.label <-- label,
        children <-- groups.split(_._1) { (group, _, updates) =>
          div(
            role       := "group",
            aria.label := group,
            if group.isEmpty then UI.empty else div(cls := "mp-options-group", aria.hidden := true, group),
            children <-- updates.map(_._2).split(_.entry.value)((value, _, placed) => row(value, placed))
          )
        }
      ),
      child.maybe <-- found
        .map(_.isEmpty)
        .distinct
        .map(Option.when(_)(div(cls := "mp-options-empty", child.text <-- labels.map(_.noOptions)))),
      div(
        cls := "mp-options-foot",
        span(
          aria.live := "polite",
          child.text <-- Signal.combineWithFn(shown, entries, labels)((s, all, l) => l.shownOf(s.size, all.size))
        ),
        span(cls := "mp-hide-sm", aria.hidden := true, child.text <-- labels.map(_.comboHint))
      ),
      onMountCallback(_ => reveal(dom.document.getElementById(optionId(active.now())))),
      Overlay.popup(ZIO.succeed(close()), anchor, takeFocus = false)
    )
  end panel

  private def row(value: A, placed: Signal[Placed[A]]): HtmlElement =
    val index = placed.map(_.index).distinct
    val on    = isChosen(value).distinct
    val words = queryRef.signal.map(_.fold(List.empty[String])(c.highlight)).distinct
    div(
      role := "option",
      cls  := "mp-option",
      idAttr <-- index.map(optionId),
      cls("mp-option-active") <-- index.combineLatest(active.signal).map(_ == _).distinct,
      ariaAttr("selected") <-- on.map(_.toString),
      // Not `mouseenter`, which also fires when the list scrolls under a pointer that rests.
      onMouseMove.compose(_.sample(index)) --> (i => if active.now() != i then active.unsafeSet(i)),
      onClick --> (_ => choose(value)),
      if isMultiple then
        span(cls := "mp-option-box", child.maybe <-- on.map(Option.when(_)(Icons(Icons.Icon.Check, 12))))
      else UI.empty,
      c.leading.fold(UI.empty)(_(value)),
      div(
        cls := "mp-option-text",
        div(
          cls := "mp-option-name",
          children <-- placed.map(_.entry.name).distinct.combineLatest(words).map { (name, terms) =>
            TextMatch.highlightSegments(name, terms).map((part, hit) => if hit then mark(part) else span(part))
          }
        ),
        c.meta.fold(UI.empty)(_ => div(cls := "mp-option-meta", child.text <-- placed.map(_.entry.meta)))
      ),
      c.trailing.fold(UI.empty)(content => span(cls := "mp-option-end", content(value))),
      if isMultiple then UI.empty
      else span(cls := "mp-option-tick", child.maybe <-- on.map(Option.when(_)(Icons(Icons.Icon.Check, 16))))
    )
  end row
end OptionList

private[components] object OptionList:

  final private case class Entry[A](value: A, name: String, group: String, meta: String)
  final private case class Placed[A](entry: Entry[A], index: Int)

  /** More would only slow the page down; the count under the list says that there are more. */
  private val MaxShown = 200
  private val PageStep = 6

  /** Scrolls only the list, never the page. */
  private def reveal(option: dom.Element | Null): Unit = option match
    case el: dom.HTMLElement =>
      el.closest(".mp-options-list") match
        case list: dom.HTMLElement =>
          val (row, box) = (el.getBoundingClientRect(), list.getBoundingClientRect())
          if row.top < box.top then list.scrollTop -= box.top - row.top + 30 // shows the heading of the group too
          else if row.bottom > box.bottom then list.scrollTop += row.bottom - box.bottom + 4
        case _ => ()
    case _ => ()
