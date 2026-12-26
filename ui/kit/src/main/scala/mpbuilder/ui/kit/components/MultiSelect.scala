package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.MultiSelect.Handle
import mpbuilder.ui.kit.components.SignalOps.{mapDistinct, prompt}
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}

/** Any number of values from a long list: the chosen ones as tags, and a search box that opens a checklist. For up to
  * about seven options use `CheckboxGroup`.
  *
  * {{{
  * MultiSelect(tags, state.tagPicker, t("tags"))(allTags)(_.name).ui
  * }}}
  */
final case class MultiSelect[A] private (
    port: FieldPort[Set[A]],
    handle: Handle,
    options: FieldOptions,
    values: Seq[A],
    text: A => String
)(using CanEqual[A, A])
    extends FieldBuilder[MultiSelect[A]]:

  protected def withOptions(change: FieldOptions => FieldOptions): MultiSelect[A] = copy(options = change(options))

  def ui(using i18n: AppI18n[?]): UI =
    given CanEqual[Set[A], Set[A]] = CanEqual.derived
    val blocked                    = options.disabled.asSignal.combineLatest(options.readOnly.asSignal).map(_ || _)
    val searchPort                 = FieldPort.of[String](
      port.id,
      handle.query,
      v => handle.search(v).andThen(if v.isEmpty then Kyo.unit else handle.show(true)),
      port.issue,
      port.blur
    )
    val hint = port.raw
      .combineLatest(options.placeholder.asSignal)
      .combineLatest(i18n.locale)
      .map { case ((chosen, placeholder), l) =>
        if chosen.nonEmpty then KitLabels.of(l).filterAdd
        else if placeholder.isEmpty then KitLabels.of(l).choose
        else placeholder
      }
      .prompt
    val chevron = handle.open.combineLatest(FieldChrome.named(options)((_, l) => l)).prompt.render { (isOpen, name) =>
      FieldChrome.boxButton(if isOpen then Icon.ChevronUp else Icon.ChevronDown, name, handle.show(!isOpen))
    }
    val search = SearchField(searchPort, options.label)
      .placeholder(hint)
      .size(options.size)
      .disabled(options.disabled)
      .readOnly(options.readOnly)
      .action(chevron)
    FieldChrome.group(
      port,
      options,
      div.cssClass("mp-ms")(
        port.raw.combineLatest(blocked).prompt.render { (chosen, off) =>
          val shown = values.filter(chosen.contains)
          if shown.isEmpty then UI.empty: UI
          else
            div.cssClass("mp-ms-tags")(
              UI.fragment(
                shown
                  .map(a => if off then span.cssClass("mp-tag")(span(text(a))) else RemovableTag(text(a))(edit(_ - a)))*
              )
            )
        },
        div.cssClass("mp-ms-box")(
          search.bare,
          UI.when(handle.open)(menu)
        )
      )
    )

  /** Changes the current set, not the one of the last render. */
  private def edit(change: Set[A] => Set[A]): Unit < Async = port.raw.current.map(chosen => port.edit(change(chosen)))

  private def menu(using i18n: AppI18n[?]): UI =
    val matching = handle.query.map { query =>
      val words = ComboBox.words(ComboBox.fold(query))
      values.filter(a => words.forall(ComboBox.fold(text(a)).contains))
    }
    val list = FieldPort.of[Set[A]](s"${port.id}-options", port.raw, port.edit)
    UI.fragment(
      div.cssClass("mp-action-menu-backdrop").onClick(handle.close)(),
      div.cssClass("mp-ms-menu")(
        div.cssClass("mp-ms-options")(
          CheckboxGroup(list, options.label)(matching)(text).hideLabel.small.ui,
          matching.combineLatest(i18n.locale).prompt.render { (found, l) =>
            if found.isEmpty then span(KitLabels.of(l).noOptions).cssClass("mp-field-help"): UI else UI.empty: UI
          }
        ),
        port.raw.combineLatest(i18n.locale).prompt.render { (chosen, l) =>
          div.cssClass("mp-ms-foot")(
            if chosen.isEmpty then span()
            else Button(KitLabels.of(l).clear).ghost.extraSmall.onClick(port.edit(Set.empty)).ui,
            Button(KitLabels.of(l).done).primary.extraSmall.onClick(handle.close.andThen(KitDom.focus(port.id))).ui
          )
        }
      )
    )
end MultiSelect

object MultiSelect:

  /** `handle` keeps whether the list is open. Create it once, with the field. */
  def apply[A](port: FieldPort[Set[A]], handle: Handle, label: Prop[String])(values: Seq[A])(text: A => String)(using
      CanEqual[A, A]
  ): MultiSelect[A] =
    new MultiSelect(port, handle, FieldOptions(label), values, text)

  /** The query and whether the list is open, kept here or, with [[Handle.of]], in state of the owner. */
  trait Handle:
    def query: Signal[String]
    def open: Signal[Boolean]
    def search(query: String): Unit < Async
    def show(open: Boolean): Unit < Async
    def close: Unit < Async = show(false).andThen(search(""))

  object Handle:
    def make: Handle < Sync =
      for
        text  <- Signal.initRef("")
        shown <- Signal.initRef(false)
      yield of(text, shown)(text.set(_), shown.set(_))

    def of(text: Signal[String], shown: Signal[Boolean])(
        onSearch: String => Unit < Async,
        onShow: Boolean => Unit < Async
    ): Handle =
      new Handle:
        def query: Signal[String]               = text
        def open: Signal[Boolean]               = shown
        def search(query: String): Unit < Async = onSearch(query)
        def show(open: Boolean): Unit < Async   = onShow(open)
end MultiSelect
