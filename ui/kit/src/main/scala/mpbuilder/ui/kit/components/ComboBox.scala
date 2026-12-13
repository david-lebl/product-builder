package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.ui.kit.task.Run
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import org.scalajs.dom

/** Rich, searchable single-select combo box (Vaadin-style).
  *
  * Closed, it shows the selected item as a rich trigger (leading visual, label, meta line, trailing badge).
  * Open, it shows a search input plus a grouped listbox of rich options with match highlighting, keyboard
  * navigation (↑ / ↓ / Home / End / Enter / Esc / Tab) and a result counter. Filtering is supplied by the
  * caller (`search`), so domain-specific matching (e.g. paper weight ranges) stays outside the component.
  *
  * The trigger is rendered inside a reactive region keyed on [[Handle.open]] only, and the result list in a
  * nested region keyed on the query + active index, so typing never re-creates (and never blurs) the input.
  */
object ComboBox:

  final case class Item[K](
      key: K,
      label: String,
      group: Option[String] = None,
      leading: Option[UI] = None,
      meta: Option[UI] = None,
      trailing: Option[UI] = None
  )

  /** Localized copy. Plain signals so `AppI18n` bundles can drive them reactively. */
  final case class Labels(
      searchPlaceholder: Signal[String],
      emptyTrigger: Signal[String],
      noResults: Signal[String],
      clearSearch: Signal[String],
      keyboardHint: Signal[String],
      resultCount: (Int, Int) => Signal[String]
  )

  /** Per-instance open / query / active-index state (lives in the owning controller so it survives re-renders). */
  final class Handle(
      val open: Ref[Boolean],
      val query: Ref[String],
      val active: Ref[Int]
  ):
    def openAt(index: Int): IO[Unit] =
      query.set("").flatMap(_ => active.set(index.max(0))).flatMap(_ => open.set(true))

    def close: IO[Unit] =
      open.set(false).flatMap(_ => query.set(""))

  object Handle:
    def make: IO[Handle] =
      for
        open   <- Ref.init(false)
        query  <- Ref.init("")
        active <- Ref.init(0)
      yield new Handle(open, query, active)

  // ── Text folding & highlighting ────────────────────────────────────────────

  private val diacritics: Map[Char, Char] =
    List(
      "aáàâäãåā",
      "cčćç",
      "dď",
      "eéèêëěē",
      "iíìîïī",
      "lľĺł",
      "nňńñ",
      "oóòôöõő",
      "rřŕ",
      "sšś",
      "tť",
      "uúùûüůűū",
      "yýÿ",
      "zžźż",
      "2²",
      "3³"
    ).flatMap(group => group.tail.map(_ -> group.head)).toMap

  /** Lower-cases and strips diacritics **char-for-char**, so indices into the folded string map back 1:1. */
  def fold(s: String): String =
    s.map { ch =>
      val lc = Character.toLowerCase(ch)
      diacritics.getOrElse(lc, lc)
    }

  /** Splits `text` into (segment, isMatch) runs for every (diacritic/case-insensitive) occurrence of any term. */
  def highlightSegments(text: String, terms: List[String]): List[(String, Boolean)] =
    val folded  = fold(text)
    val needles = terms.map(fold).filter(_.nonEmpty).distinct
    val marks   = Array.fill(text.length)(false)
    needles.foreach { n =>
      var from = folded.indexOf(n)
      while from >= 0 do
        (from until (from + n.length)).foreach(marks(_) = true)
        from = folded.indexOf(n, from + 1)
    }
    if text.isEmpty then Nil
    else
      val out   = List.newBuilder[(String, Boolean)]
      var start = 0
      (1 to text.length).foreach { i =>
        if i == text.length || marks(i) != marks(start) then
          out += (text.substring(start, i) -> marks(start))
          start = i
      }
      out.result()

  def highlight(text: String, terms: List[String]): UI =
    UI.fragment(
      highlightSegments(text, terms).map { case (seg, hit) =>
        if hit then span(cls := "mp-combo-mark", seg) else span(seg)
      }*
    )

  // ── Rendering ──────────────────────────────────────────────────────────────

  /** @param search        returns the filtered, display-ordered items for a query (empty query → all items)
    * @param totalCount    number of items available without a query (for the "x of y" counter)
    * @param highlightTerms text fragments of a query to highlight in labels
    */
  def render[K](
      handle: Handle,
      selected: Option[Item[K]],
      search: String => List[Item[K]],
      totalCount: Int,
      onSelect: K => IO[Any],
      labels: Labels,
      highlightTerms: String => List[String] = q => q.trim.split("\\s+").toList.filter(_.nonEmpty),
      ariaLabel: String = "",
      idKey: String = "combo"
  )(using CanEqual[K, K]): UI =
    val listboxId = s"mp-combo-list-$idKey"

    def selectedIndexIn(items: List[Item[K]]): Int =
      selected.map(s => items.indexWhere(_.key == s.key)).filter(_ >= 0).getOrElse(0)

    def choose(key: K): IO[Unit] =
      handle.close.flatMap(_ => onSelect(key)).void

    def move(delta: Int): IO[Unit] =
      for
        q <- handle.query.get
        n = search(q).size
        cur <- handle.active.get
        _   <- if n == 0 then IO.unit else handle.active.set(((cur + delta) % n + n) % n)
      yield ()

    def chooseActive: IO[Unit] =
      for
        q   <- handle.query.get
        cur <- handle.active.get
        _   <- search(q).lift(cur) match
          case Some(it) => choose(it.key)
          case None     => IO.unit
      yield ()

    def onKey(ev: dom.KeyboardEvent): Unit =
      def run(effect: => IO[Unit], prevent: Boolean = true): Unit =
        if prevent then ev.preventDefault()
        Run.fork(effect)
      Keyboard.of(ev) match
        case Keyboard.ArrowDown => run(move(1))
        case Keyboard.ArrowUp   => run(move(-1))
        case Keyboard.PageDown  => run(move(5))
        case Keyboard.PageUp    => run(move(-5))
        case Keyboard.Enter     => run(chooseActive)
        case Keyboard.Escape    => run(handle.close)
        case Keyboard.Tab       => run(handle.close, prevent = false)
        case _                  => ()

    def itemBody(item: Item[K], terms: List[String]): UI =
      UI.fragment(
        item.leading.map(l => div(cls := "mp-combo-leading", l)).getOrElse(UI.empty),
        div(
          cls := "mp-combo-text",
          div(cls := "mp-combo-label", highlight(item.label, terms)),
          item.meta.map(m => div(cls := "mp-combo-meta", m)).getOrElse(UI.empty)
        ),
        item.trailing.map(t => div(cls := "mp-combo-trailing", t)).getOrElse(UI.empty)
      )

    def trigger: UI =
      button(
        cls                  := "mp-combo-trigger",
        ariaAttr("haspopup") := "listbox",
        aria.expanded        := false,
        aria.label           := ariaLabel,
        onKeyDown --> { ev =>
          Keyboard.of(ev) match
            case Keyboard.ArrowDown | Keyboard.Enter =>
              ev.preventDefault()
              Run.fork(handle.openAt(selectedIndexIn(search(""))))
            case _ => ()
        },
        onClick.run(handle.openAt(selectedIndexIn(search("")))),
        selected match
          case Some(it) => itemBody(it, Nil)
          case None     => div(cls := "mp-combo-text", span(color := inkMuted, labels.emptyTrigger))
        ,
        span(cls := "mp-combo-chevron", Icons(Icons.Icon.ChevronDown, 16))
      )

    def results(query: String, active: Int): UI =
      val items = search(query)
      val terms = highlightTerms(query)
      if items.isEmpty then
        div(
          cls := "mp-combo-empty",
          span(labels.noResults),
          button(
            cls := "mp-btn mp-btn-secondary mp-btn-sm",
            onClick.run(handle.query.set("").flatMap(_ => handle.active.set(0))),
            labels.clearSearch
          )
        )
      else
        val indexed = items.zipWithIndex
        // Group consecutive items sharing a group label (caller controls ordering)
        val groups: List[(Option[String], List[(Item[K], Int)])] =
          indexed.foldRight(List.empty[(Option[String], List[(Item[K], Int)])]) { case (entry @ (it, _), acc) =>
            acc match
              case (g, xs) :: rest if g == it.group => (g, entry :: xs) :: rest
              case _                                => (it.group, List(entry)) :: acc
          }
        div(
          cls    := "mp-combo-scroll",
          idAttr := listboxId,
          role   := "listbox",
          groups.map { case (g, entries) =>
            div(
              role       := "group",
              aria.label := g.getOrElse(""),
              g.map(lbl => div(cls := "mp-combo-group", lbl)).getOrElse(UI.empty),
              UI.fragment(
                entries.map { case (it, idx) =>
                  val isSel    = selected.exists(_.key == it.key)
                  val isActive = idx == active
                  val classes  =
                    List("mp-combo-option") ++
                      Option.when(isActive)("mp-combo-option-active") ++
                      Option.when(isSel)("mp-combo-option-selected")
                  button(
                    cls                  := classes.mkString(" "),
                    role                 := "option",
                    ariaAttr("selected") := isSel.toString,
                    tabIndex             := -1,
                    onClick.run(choose(it.key)),
                    itemBody(it, terms),
                    span(cls := "mp-combo-check", if isSel then Icons(Icons.Icon.Check, 16) else UI.empty)
                  )
                }*
              )
            )
          }
        )
      end if
    end results

    handle.open.render { isOpen =>
      div(
        cls := "mp-combo",
        if !isOpen then trigger
        else
          UI.fragment(
            div(cls := "mp-action-menu-backdrop", onClick.run(handle.close)),
            div(
              cls := "mp-combo-open",
              div(
                cls := "mp-combo-search",
                span(flexDirection.row, color := inkMuted, flexShrink := "0", Icons(Icons.Icon.Search, 16)),
                input(
                  cls               := "mp-combo-input",
                  role              := "combobox",
                  aria.expanded     := true,
                  aria.controls     := listboxId,
                  aria.autoComplete := "list",
                  aria.label        := ariaLabel,
                  bindValue(handle.query),
                  placeholder <-- labels.searchPlaceholder,
                  onMountCallback(ctx => ctx.thisNode.ref.focus()),
                  onInput --> (_ => handle.active.setNow(0)),
                  onKeyDown --> (ev => onKey(ev))
                ),
                button(
                  cls        := "mp-icon-btn mp-icon-btn-sm",
                  aria.label := "Close",
                  onClick.run(handle.close),
                  Icons(Icons.Icon.Close, 14)
                )
              ),
              div(
                cls := "mp-combo-panel",
                handle.query.combineLatest(handle.active).render { case (q, a) => results(q, a) },
                div(
                  cls := "mp-combo-footer",
                  handle.query.render(q => span(labels.resultCount(search(q).size, totalCount))),
                  span(cls := "mp-hide-sm", labels.keyboardHint)
                )
              )
            )
          )
      )
    }
  end render
end ComboBox
