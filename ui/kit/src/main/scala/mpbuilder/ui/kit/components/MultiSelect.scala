package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.Field
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom
import zio.*

/** Searchable choice of any number of options; each choice is a chip with a button removing it.
  *
  * {{{
  * MultiSelect(tags, allTags)(_.name).label(i18n.t("tags")).groupBy(_.kind).ui       // Rule.someChosen if required
  * }}}
  *
  * Typing filters; ↑ ↓ move, Enter picks or unpicks and leaves the list open, Escape closes it, Backspace in the empty
  * input removes the last choice.
  */
final case class MultiSelect[A] private (
    private val binding: Binding[Set[A]],
    private val options: Signal[Seq[A]],
    protected val look: SearchLook[A],
    protected val settings: FieldSettings = FieldSettings()
)(using CanEqual[A, A])
    extends SearchBuilder[A, MultiSelect[A]]:

  protected def withSettings(settings: FieldSettings): MultiSelect[A] = copy(settings = settings)
  protected def withLook(look: SearchLook[A]): MultiSelect[A]         = copy(look = look)

  def ui(using i18n: AppI18n[?]): HtmlElement =
    val state  = ComboBox.Handle()
    val isOpen = state.open.signal.distinct
    val locked = settings.disabled.combineWithFn(settings.readOnly)(_ || _)
    // In the order of the options, followed by choices that are no longer offered.
    val chosen = options.combineWithFn(binding.value)((all, set) =>
      all.distinct.filter(set.contains) ++ set.filterNot(all.contains(_))
    )

    def change(edit: Set[A] => Set[A]): UIO[Unit] = binding.value.current.map(edit).flatMap(binding.set)

    lazy val list: OptionList[A] = OptionList[A](
      s"${binding.id}-list",
      options,
      look,
      state.query,
      state.active,
      option => binding.value.map(_.contains(option)),
      option =>
        change(set => if set.contains(option) then set - option else set + option) *>
          state.query.set("") *> list.indexOf(option).flatMap(state.active.set),
      multiple = true
    )

    val open: UIO[Unit] = ZIO.unlessZIO(locked.current.zipWith(state.open.get)(_ || _))(state.openAt(0)).unit

    def onKey(ev: dom.KeyboardEvent): UIO[Unit] =
      ev.key match
        case "Backspace" if state.query.now().isEmpty =>
          chosen.current.flatMap(all => ZIO.foreachDiscard(all.lastOption)(last => change(_ - last)))
        case "ArrowDown" | "ArrowUp" if !state.open.now() =>
          ev.preventDefault()
          open
        case _ if state.open.now() => list.onKey(ev)
        case _                     => ZIO.unit

    lazy val native: Input = input(
      cls := "mp-input-native mp-token-input",
      FieldChrome.control(binding.id, settings.copy(disabled = locked), binding.issue),
      list.inputMods(isOpen),
      L.placeholder <-- chosen
        .map(_.isEmpty)
        .combineWithFn(look.placeholder.getOrElse(i18n.locale.map(KitLabels.of(_).choose)))((none, text) =>
          if none then text else ""
        ),
      onInput.mapToValue.runWith(text => ZIO.when(text.nonEmpty)(state.open.set(true)).unit),
      onClick.run(open),
      onKeyDown.runWith(onKey)
    )
    val focusInput = ZIO.succeed(native.ref.focus())

    def chip(option: A): HtmlElement =
      val label = Live.signal(look.text(option))
      span(
        cls := "mp-token",
        span(cls := "mp-token-text", child.text <-- label),
        button(
          typ := "button",
          cls := "mp-token-remove",
          aria.label <-- label.combineWithFn(i18n.locale)((name, locale) => KitLabels.of(locale).remove(name)),
          hidden <-- locked,
          onClick.run(change(_ - option) *> focusInput),
          Icons(Icon.Close, 11)
        )
      )

    FieldChrome.render(binding.id, settings, binding.issue, boxClass = "mp-input-box-tokens")(
      FieldChrome.onFocusLeave(state.close *> binding.blur),
      div(
        cls := "mp-tokens",
        onClick.filter(ev => ev.target == ev.currentTarget).run(focusInput *> open),
        children <-- chosen.split(identity)((option, _, _) => chip(option)),
        native
      ),
      span(cls := "mp-combo-chevron", Icons(Icon.ChevronDown, 16)),
      child.maybe <-- isOpen.map(
        Option.when(_)(
          div(
            cls := "mp-popup mp-combo-panel",
            list.ui,
            Overlay.popup(state.close, native.ref.closest(".mp-input-box"), takeFocus = false)
          )
        )
      )
    )

object MultiSelect:

  def apply[A](field: Field[Set[A], ?], options: Live[Seq[A]])(text: A => Text)(using CanEqual[A, A]): MultiSelect[A] =
    new MultiSelect(Binding.field(field), Live.signal(options), SearchLook(text))

  def of[A](ref: VarRef[Set[A]], id: String, options: Live[Seq[A]])(text: A => Text)(using
      CanEqual[A, A]
  ): MultiSelect[A] = new MultiSelect(Binding.ref(ref, id), Live.signal(options), SearchLook(text))

  def controlled[A](value: Signal[Set[A]], onChange: Set[A] => UIO[Unit], id: String, options: Live[Seq[A]])(
      text: A => Text
  )(using CanEqual[A, A]): MultiSelect[A] =
    new MultiSelect(Binding(id, value, onChange), Live.signal(options), SearchLook(text))
