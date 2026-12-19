package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom

import mpbuilder.ui.kit.i18n.{KitLabels, Locale}
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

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
      leading: Option[Node] = None,
      meta: Option[Node] = None,
      trailing: Option[Node] = None
  )

  /** Localized copy. Plain signals so Fluent bundles (`AppI18n.t`) can drive them reactively. */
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
      val open: VarRef[Boolean],
      val query: VarRef[String],
      val active: VarRef[Int]
  ):
    def openAt(index: Int): UIO[Unit] =
      (query.set("") *> active.set(index.max(0))) *> open.set(true)

    def close: UIO[Unit] =
      open.set(false) *> query.set("")

  object Handle:
    def apply(): Handle = new Handle(VarRef(false), VarRef(""), VarRef(0))

    def make: UIO[Handle] = ZIO.succeed(apply())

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

  def highlight(text: String, terms: List[String]): Node =
    div(
      display.contents,
      highlightSegments(text, terms).map { case (seg, hit) =>
        if hit then span(cls := "mp-combo-mark", seg) else span(seg)
      }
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
      onSelect: K => UIO[Unit],
      labels: Labels,
      highlightTerms: String => List[String] = q => q.trim.split("\\s+").toList.filter(_.nonEmpty),
      ariaLabel: String = "",
      idKey: String = "combo"
  )(using CanEqual[K, K]): Node =
    val listboxId = s"mp-combo-list-$idKey"

    def selectedIndexIn(items: List[Item[K]]): Int =
      selected.map(s => items.indexWhere(_.key == s.key)).filter(_ >= 0).getOrElse(0)

    def choose(key: K): UIO[Unit] =
      (handle.close *> onSelect(key)).unit

    def move(delta: Int): UIO[Unit] =
      for
        q <- handle.query.get
        n = search(q).size
        cur <- handle.active.get
        _   <- if n == 0 then ZIO.unit else handle.active.set(((cur + delta) % n + n) % n)
      yield ()

    def chooseActive: UIO[Unit] =
      for
        q   <- handle.query.get
        cur <- handle.active.get
        _   <- search(q).lift(cur) match
          case Some(it) => choose(it.key)
          case None     => ZIO.unit
      yield ()

    def onKey(ev: dom.KeyboardEvent): UIO[Unit] =
      ev.key match
        case "ArrowDown" => move(1)
        case "ArrowUp"   => move(-1)
        case "PageDown"  => move(5)
        case "PageUp"    => move(-5)
        case "Enter"     => ev.preventDefault(); chooseActive
        case "Escape"    => handle.close
        case "Tab"       => handle.close
        case _           => ZIO.unit

    def itemBody(item: Item[K], terms: List[String]): Node =
      div(
        display.contents,
        item.leading.map(l => div(cls := "mp-combo-leading", l)).getOrElse(emptyNode),
        div(
          cls := "mp-combo-text",
          div(cls := "mp-combo-label", highlight(item.label, terms)),
          item.meta.map(m => div(cls := "mp-combo-meta", m)).getOrElse(emptyNode)
        ),
        item.trailing.map(t => div(cls := "mp-combo-trailing", t)).getOrElse(emptyNode)
      )

    def trigger: Node =
      button(
        cls                   := "mp-combo-trigger",
        attr("aria-haspopup") := "listbox",
        aria.expanded         := false,
        aria.label            := ariaLabel,
        onKeyDown.runWith({ ev =>
          ev.key match
            case "ArrowDown" | "Enter" => handle.openAt(selectedIndexIn(search("")))
            case _                     => ZIO.unit
        }),
        onClick.run(handle.openAt(selectedIndexIn(search("")))),
        selected match
          case Some(it) => itemBody(it, Nil)
          case None     => div(cls := "mp-combo-text", span(color := inkMuted, child.text <-- labels.emptyTrigger)),
        span(cls := "mp-combo-chevron", Icons(Icons.Icon.ChevronDown, 16))
      )

    def results(query: String, active: Int): Node =
      val items = search(query)
      val terms = highlightTerms(query)
      if items.isEmpty then
        div(
          cls := "mp-combo-empty",
          span(child.text <-- labels.noResults),
          button(
            cls := "mp-btn mp-btn-secondary mp-btn-sm",
            onClick.run(handle.query.set("") *> handle.active.set(0)),
            child.text <-- labels.clearSearch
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
              g.map(lbl => div(cls := "mp-combo-group", lbl)).getOrElse(emptyNode),
              entries.map { case (it, idx) =>
                val isSel    = selected.exists(_.key == it.key)
                val isActive = idx == active
                val classes  =
                  List("mp-combo-option") ++
                    Option.when(isActive)("mp-combo-option-active") ++
                    Option.when(isSel)("mp-combo-option-selected")
                button(
                  cls           := classes.mkString(" "),
                  role          := "option",
                  aria.selected := isSel,
                  tabIndex      := -1,
                  onClick.run(choose(it.key)),
                  itemBody(it, terms),
                  span(cls := "mp-combo-check", if isSel then Icons(Icons.Icon.Check, 16) else emptyNode)
                )
              }
            )
          }
        )
      end if
    end results

    div(
      display.contents,
      child <-- handle.open.map({ isOpen =>
        div(
          cls := "mp-combo",
          if !isOpen then trigger
          else
            div(
              display.contents,
              div(cls := "mp-action-menu-backdrop", onClick.run(handle.close)),
              div(
                cls := "mp-combo-open",
                div(
                  cls := "mp-combo-search",
                  span(flexDirection.row, color := inkMuted, flexShrink := 0.0, Icons(Icons.Icon.Search, 16)),
                  input(
                    cls               := "mp-combo-input",
                    role              := "combobox",
                    aria.expanded     := true,
                    aria.controls     := listboxId,
                    aria.autoComplete := "list",
                    aria.label        := ariaLabel,
                    value <-- handle.query.signal,
                    placeholder <-- labels.searchPlaceholder,
                    onMountCallback(ctx => ctx.thisNode.ref.focus()),
                    onInput.mapToValue.runWith(q => handle.query.set(q) *> handle.active.set(0)),
                    onKeyDown.runWith(onKey)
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
                  child <-- handle.query.combineLatest(handle.active).map({ case (q, a) => results(q, a) }),
                  div(
                    cls := "mp-combo-footer",
                    child <-- handle.query.map(q =>
                      span(child.text <-- labels.resultCount(search(q).size, totalCount))
                    ),
                    span(cls := "mp-hide-sm", child.text <-- labels.keyboardHint)
                  )
                )
              )
            )
        )
      })
    )
  end render

  /** Renders [[ComboBox.render]] wrapped in consistent field chrome: label, required indicator, tooltip, optional
    * clear button, helper text, inline validation error, and read-only / disabled guards.
    */
  def field[K](
      handle: Handle,
      selected: Option[Item[K]],
      search: String => List[Item[K]],
      totalCount: Int,
      onSelect: K => UIO[Unit],
      labels: Labels,
      label: Option[Node] = None,
      required: Boolean = false,
      tooltip: Option[Signal[String]] = None,
      helperText: Option[Node] = None,
      error: Signal[Option[String]] = Val(None),
      onClear: Option[UIO[Unit]] = None,
      readOnly: Boolean = false,
      disabled: Boolean = false,
      highlightTerms: String => List[String] = q => q.trim.split("\\s+").toList.filter(_.nonEmpty),
      ariaLabel: String = "",
      idKey: String = "combo",
      locale: Signal[Locale] = Val(Locale("en"))
  )(using CanEqual[K, K]): Node =
    val descId = s"mp-combo-desc-$idKey"
    val core   =
      if readOnly || disabled then
        div(
          cls := (if disabled then "mp-input-box mp-input-box-disabled" else "mp-input-box mp-input-box-readonly"),
          selected match
            case Some(it) => span(flexGrow := 1.0, fontSize := "14px", fontWeight := "600", it.label)
            case None     => span(flexGrow := 1.0, color := inkMuted, child.text <-- labels.emptyTrigger)
        )
      else
        div(
          flexDirection.row,
          alignItems := "center",
          gap        := "6px",
          width      := "100%",
          div(
            flexGrow := 1.0,
            minWidth := "0",
            render(handle, selected, search, totalCount, onSelect, labels, highlightTerms, ariaLabel, idKey)
          ),
          (onClear, selected) match
            case (Some(clearEff), Some(_)) =>
              button(
                typ        := "button",
                cls        := "mp-icon-btn mp-icon-btn-sm mp-field-clear",
                aria.label <-- locale.map(l => KitLabels.of(l).clearField),
                onClick.run(handle.close *> clearEff),
                Icons(Icons.Icon.Close, 14)
              )
            case _ => emptyNode
        )

    div(
      cls := "mp-field",
      label.map { lbl =>
        div(
          cls := "mp-field-head",
          div(
            cls := "mp-field-label",
            span(lbl),
            if required then span(cls := "mp-field-required", aria.hidden := true, "*") else emptyNode,
            tooltip.map(tip => Tooltip.help(tip, Tooltip.Placement.Top, locale)).getOrElse(emptyNode)
          )
        )
      }.getOrElse(emptyNode),
      core,
      child <-- error.map {
        case Some(msg) =>
          div(
            cls    := "mp-field-error",
            idAttr := descId,
            role   := "alert",
            span(marginTop := "1px", flexShrink := 0.0, Icons(Icons.Icon.AlertTriangle, 13)),
            span(msg)
          )
        case None =>
          helperText.map(h => div(cls := "mp-field-helper", idAttr := descId, h)).getOrElse(emptyNode)
      }
    )
end ComboBox
