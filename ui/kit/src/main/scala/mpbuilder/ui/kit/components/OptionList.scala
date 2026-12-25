package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{Button as _, *}
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom
import zio.*

import scala.scalajs.js

/** How the options of a searchable control look and are found, set through [[SearchBuilder]]. */
final case class SearchLook[A](
    text: A => Text,
    group: Option[A => Text] = None,
    leading: Option[A => HtmlElement] = None,
    meta: Option[A => Text] = None,
    trailing: Option[A => HtmlElement] = None,
    search: Option[(Seq[A], String) => Seq[A]] = None,
    terms: String => List[String] = _.trim.split("\\s+").toList.filter(_.nonEmpty),
    placeholder: Option[Signal[String]] = None,
    searchPlaceholder: Option[Signal[String]] = None,
    noResults: Option[Signal[String]] = None,
    hint: Option[Signal[String]] = None,
    count: Option[(Int, Int) => Signal[String]] = None
)

/** The setters [[ComboBox]] and [[MultiSelect]] share, on top of those of every form control. */
trait SearchBuilder[A, Self] extends FieldBuilder[Self]:

  protected def look: SearchLook[A]
  protected def withLook(look: SearchLook[A]): Self

  /** What it says while nothing is chosen, instead of "Choose…". */
  def placeholder(text: Text): Self = withLook(look.copy(placeholder = Some(Live.signal(text))))

  /** Puts neighbouring options with the same title under a heading. */
  def groupBy(title: A => Text): Self = withLook(look.copy(group = Some(title)))

  /** Before the label: an icon, a swatch. */
  def leading(node: A => HtmlElement): Self = withLook(look.copy(leading = Some(node)))

  /** Smaller text under the label. */
  def meta(text: A => Text): Self = withLook(look.copy(meta = Some(text)))

  /** At the end of the option: a badge, a price. */
  def trailing(node: A => HtmlElement): Self = withLook(look.copy(trailing = Some(node)))

  /** Finds the options for a query (blank: all of them, in the order to show) instead of matching every word of it
    * somewhere in the label. `terms` are the parts of the query to highlight in the labels.
    */
  def search(find: (Seq[A], String) => Seq[A], terms: String => List[String] = look.terms): Self =
    withLook(look.copy(search = Some(find), terms = terms))

  def searchPlaceholder(text: Text): Self = withLook(look.copy(searchPlaceholder = Some(Live.signal(text))))
  def noResults(text: Text): Self         = withLook(look.copy(noResults = Some(Live.signal(text))))

  /** A line under the list, and the number of options found out of all. */
  def hint(text: Text): Self                                = withLook(look.copy(hint = Some(Live.signal(text))))
  def resultCount(text: (Int, Int) => Signal[String]): Self = withLook(look.copy(count = Some(text)))

/** The options under a search input: found by the query, with one of them active for the keyboard while the focus stays
  * in the input.
  */
private[components] final class OptionList[A](
    val id: String,
    options: Signal[Seq[A]],
    look: SearchLook[A],
    query: VarRef[String],
    active: VarRef[Int],
    isChosen: A => Signal[Boolean],
    pick: A => UIO[Unit],
    multiple: Boolean = false
)(using CanEqual[A, A]):

  private val labelled: Signal[Seq[(A, String)]] =
    options.distinct.flatMapSwitch { all =>
      if all.isEmpty then Val(Nil)
      else Signal.combineSeq(all.map(option => Live.signal(look.text(option)).map(option -> _)))
    }

  /** What the query finds, with the labels in the current language. */
  private val found: Signal[Seq[(A, String)]] = labelled.combineWithFn(query.signal) { (all, text) =>
    look.search match
      case Some(find) => find(all.map(_._1), text).flatMap(option => all.find(_._1 == option))
      case None       =>
        val words = ComboBox.fold(text).split("\\s+").filter(_.nonEmpty)
        all.filter((_, label) => words.forall(ComboBox.fold(label).contains))
  }

  /** Where the (first) chosen option is among those found; 0 without one. */
  def chosenIndex: UIO[Int] =
    found.current.flatMap(ZIO.foreach(_)((option, _) => isChosen(option).current)).map(_.indexOf(true).max(0))

  def indexOf(option: A): UIO[Int] = found.current.map(_.indexWhere(_._1 == option).max(0))

  def onKey(ev: dom.KeyboardEvent): UIO[Unit] =
    val editing = query.now().nonEmpty
    ev.key match
      case "ArrowDown"        => handled(ev, move((at, size) => (at + 1) % size))
      case "ArrowUp"          => handled(ev, move((at, size) => (at - 1 + size) % size))
      case "PageDown"         => handled(ev, move((at, size) => (at + 5).min(size - 1)))
      case "PageUp"           => handled(ev, move((at, _) => (at - 5).max(0)))
      case "Home" if !editing => handled(ev, move((_, _) => 0))
      case "End" if !editing  => handled(ev, move((_, size) => size - 1))
      case "Enter"            =>
        handled(ev, found.current.map(_.lift(active.now())).flatMap(ZIO.foreachDiscard(_)((option, _) => pick(option))))
      case _ => ZIO.unit

  private def handled(ev: dom.KeyboardEvent, program: UIO[Unit]): UIO[Unit] =
    ev.preventDefault()
    program

  private def move(step: (Int, Int) => Int): UIO[Unit] =
    found.current.flatMap(all => ZIO.when(all.nonEmpty)(active.update(step(_, all.size))).unit)

  /** What makes an `<input>` the search box of this list, except for its keys. */
  def inputMods(isOpen: Signal[Boolean]): Mod[Input] =
    Seq[Mod[Input]](
      typ                       := "text",
      role                      := "combobox",
      autoComplete              := "off",
      attr("aria-autocomplete") := "list",
      attr("aria-haspopup")     := "listbox",
      attr("aria-expanded") <-- isOpen.map(_.toString),
      attr("aria-controls") <-- isOpen.map(if _ then id else ""),
      attr("aria-activedescendant") <-- isOpen.combineWithFn(active.signal, found)((shown, index, all) =>
        if shown && index < all.size then s"$id-$index" else ""
      ),
      controlled(value <-- query.signal, onInput.mapToValue.runWith(text => query.set(text) *> active.set(0)))
    )

  def ui(using i18n: AppI18n[?]): HtmlElement =
    div(
      cls := "mp-combo-results",
      // A click on an option must not take the focus from the input.
      onMouseDown.preventDefault --> Observer.empty,
      div(
        idAttr := id,
        cls    := "mp-combo-scroll",
        role   := "listbox",
        Option.when(multiple)(attr("aria-multiselectable") := "true"),
        hidden <-- found.map(_.isEmpty),
        children <-- found.combineWithFn(query.signal)((all, text) => rows(all, look.terms(text))),
        active.signal.combineWithFn(found)((index, _) => index) --> scrollTo
      ),
      div(
        cls := "mp-combo-empty",
        hidden <-- found.map(_.nonEmpty),
        span(child.text <-- look.noResults.getOrElse(i18n.locale.map(KitLabels.of(_).noOptions))),
        Button(i18n.locale.map(KitLabels.of(_).clearSearch), query.set("") *> active.set(0)).small
          .mods(hidden <-- query.map(_.isEmpty))
          .ui
      ),
      Option.when(look.hint.isDefined || look.count.isDefined)(
        div(
          cls := "mp-combo-footer",
          look.count.map(text =>
            span(
              child.text <-- found
                .combineWithFn(labelled)((some, all) => (some.size, all.size))
                .distinct
                .flatMapSwitch((some, all) => text(some, all))
            )
          ),
          look.hint.map(text => span(cls := "mp-hide-sm", child.text <-- text))
        )
      )
    )

  /** An option as it looks in the list and, chosen, in a closed combo box. */
  def body(option: A, label: HtmlElement): HtmlElement =
    div(
      cls := "mp-combo-body",
      look.leading.map(node => span(cls := "mp-combo-leading", node(option))),
      div(
        cls := "mp-combo-text",
        div(cls := "mp-combo-label", label),
        look.meta.map(text => div(cls := "mp-combo-meta", child.text <-- Live.signal(text(option))))
      ),
      look.trailing.map(node => span(cls := "mp-combo-trailing", node(option)))
    )

  private def rows(all: Seq[(A, String)], terms: List[String]): Seq[HtmlElement] =
    val elements = all.zipWithIndex.map { case ((option, label), index) => option -> row(option, label, index, terms) }
    look.group match
      case None        => elements.map(_._2)
      case Some(title) =>
        SelectField.runs(elements)((option, _) => title(option)).map { (heading, entries) =>
          val name = Live.signal(heading)
          div(
            role := "group",
            aria.label <-- name,
            div(cls := "mp-combo-group", aria.hidden := true, child.text <-- name),
            entries.map(_._2)
          )
        }

  private def row(option: A, label: String, index: Int, terms: List[String]): HtmlElement =
    val on = isChosen(option)
    div(
      idAttr := s"$id-$index",
      cls    := "mp-combo-option",
      role   := "option",
      cls("mp-combo-option-active") <-- active.map(_ == index),
      cls("mp-combo-option-selected") <-- on,
      attr("aria-selected") <-- on.map(_.toString),
      onClick.run(active.set(index) *> pick(option)),
      body(
        option,
        span(
          cls := "mp-combo-match",
          ComboBox
            .highlightSegments(label, terms)
            .map((text, hit) => span(cls := (if hit then "mp-combo-mark" else ""), text))
        )
      ),
      span(cls := "mp-combo-check", span(hidden <-- on.map(!_), Icons(Icons.Icon.Check, 16)))
    )

  private def scrollTo(index: Int): Unit =
    Option(dom.document.getElementById(s"$id-$index")).foreach { element =>
      val target = element.asInstanceOf[js.Dynamic]
      if js.typeOf(target.scrollIntoView) == "function" then
        val _ = target.scrollIntoView(js.Dynamic.literal(block = "nearest"))
    }
