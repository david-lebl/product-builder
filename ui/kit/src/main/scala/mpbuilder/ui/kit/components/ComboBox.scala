package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.Field
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom
import zio.*

/** Searchable single choice out of many, with rich options.
  *
  * {{{
  * ComboBox(material, materials)(_.name).label(i18n.t("material")).required.groupBy(_.family).meta(_.surface).ui
  * }}}
  *
  * Closed, it shows the choice as its options look. Open, it shows a search box over the options: ↑ ↓ Page Up Page Down
  * move, Enter picks, Escape and Tab leave the choice as it was.
  */
final case class ComboBox[A] private (
    private val binding: Binding[Option[A]],
    private val options: Signal[Seq[A]],
    protected val look: SearchLook[A],
    protected val settings: FieldSettings = FieldSettings(),
    private val handle: Option[ComboBox.Handle] = None,
    private val canClear: Boolean = false
)(using CanEqual[A, A])
    extends SearchBuilder[A, ComboBox[A]]:

  protected def withSettings(settings: FieldSettings): ComboBox[A] = copy(settings = settings)
  protected def withLook(look: SearchLook[A]): ComboBox[A]         = copy(look = look)

  /** Adds a button removing the choice. */
  def clearable: ComboBox[A] = copy(canClear = true)

  /** Keeps open state and query in `handle`, for a view that is rendered anew while the list is open. */
  def state(handle: ComboBox.Handle): ComboBox[A] = copy(handle = Some(handle))

  def ui(using i18n: AppI18n[?]): HtmlElement =
    val state  = handle.getOrElse(ComboBox.Handle())
    val locked = settings.disabled.combineWithFn(settings.readOnly)(_ || _)
    val isOpen = state.open.signal.distinct
    val list   = OptionList[A](
      s"${binding.id}-list",
      options,
      look,
      state.query,
      state.active,
      option => binding.value.map(_.contains(option)),
      option => state.close *> binding.set(Some(option))
    )
    val open: UIO[Unit] =
      ZIO.unlessZIO(locked.current)(state.query.set("") *> list.chosenIndex.flatMap(state.openAt)).unit

    lazy val trigger: HtmlElement = button(
      typ := "button",
      cls := "mp-combo-trigger",
      FieldChrome.control(binding.id, settings.copy(disabled = locked), binding.issue),
      role                  := "combobox",
      attr("aria-haspopup") := "listbox",
      attr("aria-expanded") <-- isOpen.map(_.toString),
      attr("aria-controls") <-- isOpen.map(if _ then list.id else ""),
      onClick.run(state.open.get.flatMap(if _ then state.close else open)),
      onKeyDown.filter(ev => ev.key == "ArrowDown" || ev.key == "ArrowUp").preventDefault.run(open),
      child <-- binding.value.distinct.map {
        case Some(option) => list.body(option, span(child.text <-- Live.signal(look.text(option))))
        case None         =>
          span(
            cls := "mp-combo-placeholder",
            child.text <-- look.placeholder.getOrElse(i18n.locale.map(KitLabels.of(_).choose))
          )
      },
      span(cls := "mp-combo-chevron", Icons(Icon.ChevronDown, 16))
    )

    FieldChrome.render(binding.id, settings, binding.issue, boxClass = "mp-input-box-combo")(
      FieldChrome.onFocusLeave(binding.blur),
      trigger,
      Option.when(canClear)(
        button(
          typ := "button",
          cls := "mp-input-action mp-combo-clear",
          aria.label <-- i18n.locale.map(KitLabels.of(_).clear),
          hidden <-- binding.value.combineWithFn(locked)(_.isEmpty || _),
          onClick.run(state.close *> binding.set(None) *> ZIO.succeed(trigger.ref.focus())),
          Icons(Icon.Close, 13)
        )
      ),
      child.maybe <-- isOpen.map(
        Option.when(_)(
          div(
            cls := "mp-popup mp-combo-panel",
            searchBox(state, list),
            list.ui,
            Overlay.popup(state.close, trigger.ref)
          )
        )
      )
    )

  private def searchBox(state: ComboBox.Handle, list: OptionList[A])(using i18n: AppI18n[?]): HtmlElement =
    val hint = look.searchPlaceholder.getOrElse(i18n.locale.map(KitLabels.of(_).search))
    div(
      cls := "mp-combo-search",
      Icons(Icon.Search, 16),
      input(
        idAttr := s"${binding.id}-search",
        cls    := "mp-input-native",
        list.inputMods(Val(true)),
        aria.label <-- settings.label.orElse(settings.ariaLabel).getOrElse(hint),
        L.placeholder <-- hint,
        onKeyDown.runWith(ev => if ev.key == "Tab" then state.close else list.onKey(ev))
      )
    )

object ComboBox:

  /** A choice that starts empty (`Rule.chosen` makes it required). */
  def apply[A](field: Field[Option[A], ?], options: Live[Seq[A]])(text: A => Text)(using CanEqual[A, A]): ComboBox[A] =
    new ComboBox(Binding.field(field), Live.signal(options), SearchLook(text))

  /** A choice that always has a value. */
  def always[A](field: Field[A, ?], options: Live[Seq[A]])(text: A => Text)(using CanEqual[A, A]): ComboBox[A] =
    new ComboBox(Binding.total(Binding.field(field)), Live.signal(options), SearchLook(text))

  def of[A](ref: VarRef[A], id: String, options: Live[Seq[A]])(text: A => Text)(using CanEqual[A, A]): ComboBox[A] =
    new ComboBox(Binding.total(Binding.ref(ref, id)), Live.signal(options), SearchLook(text))

  def controlled[A](value: Signal[Option[A]], onChange: Option[A] => UIO[Unit], id: String, options: Live[Seq[A]])(
      text: A => Text
  )(using CanEqual[A, A]): ComboBox[A] =
    new ComboBox(Binding(id, value, onChange), Live.signal(options), SearchLook(text))

  /** Whether the list is open, what is searched for, and the option Enter would pick. */
  final class Handle(val open: VarRef[Boolean], val query: VarRef[String], val active: VarRef[Int]):

    def openAt(index: Int): UIO[Unit] = query.set("") *> active.set(index.max(0)) *> open.set(true)

    def close: UIO[Unit] = open.set(false) *> query.set("")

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
