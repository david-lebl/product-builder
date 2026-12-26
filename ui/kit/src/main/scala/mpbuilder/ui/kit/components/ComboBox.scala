package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.mpkit.*
import mpbuilder.ui.kit.components.ComboBox.{Handle, Item}
import mpbuilder.ui.kit.components.SignalOps.prompt
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}

/** A choice from many options, with a search. For fewer than about ten plain options use `SelectField`.
  *
  * {{{
  * ComboBox(material, state.materialPicker, t("material"))(materials.map(m => ComboBox.Item(m.id, m.name)))
  *   .searchHint(t("material-search")).required.ui
  * }}}
  *
  * Closed it shows the chosen item, open a search box above a list with groups, marked matches and keyboard control (↑ ↓
  * PageUp PageDown Enter Esc). By default an item matches when all typed words are in its label, group or keywords;
  * accents and case do not matter. [[search]] replaces that.
  */
final case class ComboBox[A] private (
    port: FieldPort[Option[A]],
    handle: Handle,
    options: FieldOptions,
    items: Signal[Seq[Item[A]]],
    finder: (Seq[Item[A]], String) => Seq[Item[A]],
    terms: String => List[String],
    hintText: Prop[String]
)(using CanEqual[A, A])
    extends FieldBuilder[ComboBox[A]]:

  protected def withOptions(change: FieldOptions => FieldOptions): ComboBox[A] = copy(options = change(options))

  /** What can be searched for, shown in the empty search box. */
  def searchHint(text: Prop[String]): ComboBox[A] = copy(hintText = text)

  /** Finds the items for a query, in display order; `marked` gives the parts of a query to mark in the labels. */
  def search(find: String => Seq[Item[A]], marked: String => List[String] = ComboBox.words): ComboBox[A] =
    copy(finder = (_, query) => find(query), terms = marked)

  def ui(using i18n: AppI18n[?]): UI =
    FieldChrome.group(
      port,
      options,
      FieldChrome.controlWith(port, options, items) { (s, all) =>
        val chosen  = s.value.flatMap(v => all.find(_.key == v))
        val blocked = s.disabled || s.readOnly
        handle.open.render { isOpen =>
          div.cssClass("mp-combo")(
            if isOpen && !blocked then popup(all, chosen, s.label) else trigger(all, chosen, s, blocked)
          )
        }
      }
    )

  private def listId               = s"${port.id}-list"
  private def optionId(index: Int) = s"${port.id}-option-$index"

  private def open(all: Seq[Item[A]], chosen: Option[Item[A]]): Unit < Async =
    val index = chosen.map(c => finder(all, "").indexWhere(_.key == c.key)).getOrElse(0).max(0)
    handle.openAt(index).andThen(KitDom.reveal(optionId(index)))

  private def choose(key: A): Unit < Async = handle.close.andThen(port.edit(Some(key))).andThen(KitDom.focus(port.id))
  private def close: Unit < Async          = handle.close.andThen(port.blur).andThen(KitDom.focus(port.id))

  private def trigger(
      all: Seq[Item[A]],
      chosen: Option[Item[A]],
      s: FieldChrome.ControlState[?],
      blocked: Boolean
  )(using i18n: AppI18n[?]): UI =
    val empty =
      s.placeholder match
        case ""   => i18n.locale.map(l => KitLabels.of(l).choose)
        case text => Signal.initConst(text)
    val base = FieldChrome
      .describe(button.notSubmit.id(port.id).cssClass("mp-combo-trigger"), port, options, s)
      .aria("haspopup", "listbox")
      .aria("expanded", "false")
      .disabled(blocked)
    // The label of the field and the chosen item.
    val named =
      if options.labelHidden then base else base.aria("labelledby", s"${FieldChrome.labelId(port.id)} ${port.id}")
    named
      .onKeyDown(e => if e.key == Keyboard.ArrowDown then open(all, chosen) else Kyo.unit)
      .onClick(open(all, chosen))(
        chosen.fold[UI](div.cssClass("mp-combo-text")(span(empty).cssClass("mp-combo-none")))(itemBody(_, Nil)),
        span.cssClass("mp-combo-chevron")(Icons(Icons.Icon.ChevronDown, 16))
      )

  private def popup(all: Seq[Item[A]], chosen: Option[Item[A]], name: String)(using i18n: AppI18n[?]): UI =
    val labels = i18n.locale.map(KitLabels.of)

    def move(delta: Int): Unit < Async =
      for
        query <- handle.query.get
        n = finder(all, query).size
        now <- handle.active.get
        next = if n == 0 then 0 else ((now + delta) % n + n) % n
        _ <- handle.active.set(next)
        _ <- KitDom.reveal(optionId(next))
      yield ()

    def chooseActive: Unit < Async =
      for
        query <- handle.query.get
        now   <- handle.active.get
        _     <- finder(all, query).lift(now).fold(Kyo.unit: Unit < Async)(item => choose(item.key))
      yield ()

    def find(query: String): Unit < Async =
      handle.query.set(query).andThen(handle.active.set(0)).andThen(KitDom.reveal(optionId(0)))

    // One region with one element, like every kit input (see `FieldChrome`).
    val searchBox = handle.query
      .combineLatest(handle.active)
      .combineLatest(hintText.asSignal)
      .combineLatest(labels.map(_.comboSearch))
      .prompt
      .render { case (((query, active), hint), search) =>
        FieldChrome.onKeys(
          input
            .cssClass("mp-combo-input mp-input-native")
            .role("combobox")
            .aria("expanded", "true")
            .aria("controls", listId)
            .aria("autocomplete", "list")
            .aria("activedescendant", optionId(active))
            .aria("label", name)
            .value(query)
            .placeholder(if hint.isEmpty then search else hint)
            .focusAuto(true)
            .onInput(find)
        ) {
          case Keyboard.ArrowDown             => move(1)
          case Keyboard.ArrowUp               => move(-1)
          case Keyboard.PageDown              => move(5)
          case Keyboard.PageUp                => move(-5)
          case Keyboard.Enter                 => chooseActive
          case Keyboard.Escape | Keyboard.Tab => close
        }
      }

    UI.fragment(
      div.cssClass("mp-action-menu-backdrop").onClick(close)(),
      div.cssClass("mp-combo-open")(
        div.cssClass("mp-combo-search")(
          span.cssClass("mp-input-addon")(Icons(Icons.Icon.Search, 16)),
          searchBox,
          IconButton(Icons.Icon.Close, labels.map(_.close)).small.onClick(close).ui
        ),
        div.cssClass("mp-combo-panel")(
          // The scrolling element stays when the results change, or the list would jump to its start.
          div
            .cssClass("mp-combo-scroll")
            .id(listId)
            .role("listbox")
            .aria("label", name)(
              handle.query
                .combineLatest(handle.active)
                .prompt
                .render((query, active) => results(finder(all, query), terms(query), active, chosen, labels))
            ),
          div.cssClass("mp-combo-footer")(
            handle.query
              .combineLatest(labels)
              .prompt
              .render((query, l) => span(l.comboCount(finder(all, query).size, all.size)).aria("live", "polite")),
            span.cssClass("mp-hide-sm")(labels.map(_.comboKeys))
          )
        )
      )
    )
  end popup

  private def results(
      found: Seq[Item[A]],
      marked: List[String],
      active: Int,
      chosen: Option[Item[A]],
      labels: Signal[KitLabels]
  ): UI =
    if found.isEmpty then
      div.cssClass("mp-combo-empty")(
        span(labels.map(_.comboNoResults)),
        Button(labels.map(_.clearSearch)).small.onClick(handle.query.set("").andThen(handle.active.set(0))).ui
      )
    else
      // Neighbours with the same group share a heading; the caller decides the order.
      val groups = found.zipWithIndex.foldRight(List.empty[(Option[String], List[(Item[A], Int)])]) {
        case (entry @ (item, _), (group, entries) :: rest) if group == item.group => (group, entry :: entries) :: rest
        case (entry @ (item, _), rest)                                            => (item.group, List(entry)) :: rest
      }
      UI.fragment(groups.map { (group, entries) =>
        val options = UI.fragment(entries.map((item, i) => option(item, i, i == active, chosen, marked))*)
        group.fold[UI](options)(g =>
          div.role("group").aria("label", g)(div.cssClass("mp-combo-group").aria("hidden", "true")(g), options)
        )
      }*)

  private def option(item: Item[A], index: Int, isActive: Boolean, chosen: Option[Item[A]], marked: List[String]): UI =
    val isChosen = chosen.exists(_.key == item.key)
    val classes  = List("mp-combo-option") ++
      Option.when(isActive)("mp-combo-option-active") ++
      Option.when(isChosen)("mp-combo-option-selected")
    button.notSubmit
      .id(optionId(index))
      .cssClass(classes.mkString(" "))
      .role("option")
      .aria("selected", isChosen.toString)
      .tabIndex(-1)
      .onClick(choose(item.key))(
        itemBody(item, marked),
        span.cssClass("mp-combo-check")(if isChosen then Icons(Icons.Icon.Check, 16) else UI.empty)
      )

  private def itemBody(item: Item[A], marked: List[String]): UI =
    UI.fragment(
      item.leading.fold(UI.empty)(l => div.cssClass("mp-combo-leading")(l)),
      div.cssClass("mp-combo-text")(
        div.cssClass("mp-combo-label")(ComboBox.highlight(item.label, marked)),
        item.meta.fold(UI.empty)(m => div.cssClass("mp-combo-meta")(m))
      ),
      item.trailing.fold(UI.empty)(t => div.cssClass("mp-combo-trailing")(t))
    )
end ComboBox

object ComboBox:

  /** One option. `keywords` are found by the search but not shown. */
  final case class Item[+A](
      key: A,
      label: String,
      group: Option[String] = None,
      leading: Option[UI] = None,
      meta: Option[UI] = None,
      trailing: Option[UI] = None,
      keywords: String = ""
  )
  object Item:
    given [A] => CanEqual[Item[A], Item[A]] = CanEqual.derived

  /** `handle` keeps whether the list is open. Create it once, with the field. */
  def apply[A](port: FieldPort[Option[A]], handle: Handle, label: Prop[String])(items: Prop[Seq[Item[A]]])(using
      CanEqual[A, A]
  ): ComboBox[A] =
    val all: Signal[Seq[Item[A]]] = items match
      case signal: Signal[?] => signal.asInstanceOf[Signal[Seq[Item[A]]]]
      case plain             => Signal.initConst(plain.asInstanceOf[Seq[Item[A]]])
    new ComboBox(port, handle, FieldOptions(label), all, matching, words, "")

  /** What is open, searched and marked now. */
  final class Handle private[ComboBox] (
      val open: SignalRef[Boolean],
      val query: SignalRef[String],
      val active: SignalRef[Int]
  ):
    def openAt(index: Int): Unit < Async =
      query.set("").andThen(active.set(index.max(0))).andThen(open.set(true))

    def close: Unit < Async =
      open.set(false).andThen(query.set(""))

  object Handle:
    def make: Handle < Sync =
      for
        open   <- Signal.initRef(false)
        query  <- Signal.initRef("")
        active <- Signal.initRef(0)
      yield new Handle(open, query, active)

  /** The words of a query. */
  def words(query: String): List[String] = query.trim.split("\\s+").toList.filter(_.nonEmpty)

  private def matching[A](items: Seq[Item[A]], query: String): Seq[Item[A]] =
    val wanted = words(fold(query))
    if wanted.isEmpty then items
    else
      items.filter { item =>
        val text = fold(s"${item.label} ${item.group.getOrElse("")} ${item.keywords}")
        wanted.forall(text.contains)
      }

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
        if hit then span.cssClass("mp-combo-mark")(seg) else span(seg)
      }*
    )
end ComboBox
