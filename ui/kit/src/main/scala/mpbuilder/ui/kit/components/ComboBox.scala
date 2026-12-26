package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import org.scalajs.dom

/** One choice of many, with a search: click or press an arrow key to see all, type to search. For a few choices use
  * `SelectField` or `RadioGroup`.
  *
  * {{{
  * ComboBox(draft.material, t("material"))(materials, _.name)(_.groupBy(_.family), _.meta(_.surface))
  * ComboBox.optional(form.customer, t("customer"))(customers, _.name)(_.required)           // starts empty
  * }}}
  */
object ComboBox:

  final case class Options[A] private[ComboBox] (
      private[ComboBox] val field: FieldConfig = FieldConfig(),
      private[ComboBox] val list: OptionListConfig[A] = OptionListConfig[A]()
  ) extends OptionListOptions[A, Options[A]]:
    protected def withField(change: FieldConfig => FieldConfig): Options[A]                = copy(field = change(field))
    protected def withList(change: OptionListConfig[A] => OptionListConfig[A]): Options[A] = copy(list = change(list))

  /** A choice that always has a value. `text` is the name of an option. */
  def apply[A](port: FieldPort[A], label: Live[String])(values: Live[Seq[A]], text: A => Live[String])(
      mods: KitMod[Options[A]]*
  )(using AppI18n[?]): HtmlElement =
    build(port, label.signal, values, text, port.raw.map(Some(_)), port.edit, None, mods)

  /** A choice that can be empty: the clear button, or leaving the field with no text in it, takes it back. */
  def optional[A](port: FieldPort[Option[A]], label: Live[String])(values: Live[Seq[A]], text: A => Live[String])(
      mods: KitMod[Options[A]]*
  )(using AppI18n[?]): HtmlElement =
    build(port, label.signal, values, text, port.raw, a => port.edit(Some(a)), Some(() => port.edit(None)), mods)

  private def build[A](
      port: FieldPort[?],
      label: Signal[String],
      values: Live[Seq[A]],
      text: A => Live[String],
      chosen: Signal[Option[A]],
      choose: A => Unit,
      clear: Option[() => Unit],
      mods: Seq[KitMod[Options[A]]]
  )(using i18n: AppI18n[?]): HtmlElement =
    val (o, extra)               = KitMod.resolve(Options[A](), mods)
    val editable                 = FieldChrome.editable(o.field)
    val name                     = chosen.flatMapSwitch(_.fold[Signal[String]](Val(""))(text(_).signal)).distinct
    lazy val list: OptionList[A] = OptionList(
      port.id,
      values,
      text,
      o.list,
      a => chosen.map(_.contains(a)),
      () => chosen.peek(),
      a => { list.close(); choose(a) },
      editable,
      isMultiple = false
    )
    lazy val field: Input = input(
      typ := "text",
      controlled(value <-- list.query.combineLatest(name).map(_.getOrElse(_)), onInput.mapToValue --> list.search),
      placeholder <-- OptionField.placeholder(o.field),
      readOnly <-- o.field.readOnly,
      list.control,
      onBlur --> { _ =>
        if list.typed.contains("") then clear.foreach(_())
        list.close()
      },
      FieldChrome.control(port, label, o.field),
      extra
    )

    /** Built again for another choice; what belongs to it does not change by itself. */
    def ofChosen(part: Option[A => UI], place: String): UI = part.fold(UI.empty) { content =>
      child.maybe <-- chosen.distinct.map(_.map(a => span(cls := place, content(a))))
    }
    FieldChrome.shell(
      port,
      label,
      o.field,
      control = UI.fragment(
        ofChosen(o.list.leading, "mp-option-start"),
        o.list.meta.fold[UI](field) { meta =>
          div(
            cls := "mp-combo-value",
            field,
            child.maybe <-- chosen.distinct
              .map(_.map(a => span(cls := "mp-option-meta", child.text <-- meta(a).signal)))
          )
        }
      ),
      trailing = UI.fragment(
        ofChosen(o.list.trailing, "mp-option-end"),
        clear.fold(UI.empty) { empty =>
          child.maybe <-- chosen
            .map(_.isDefined)
            .combineLatest(editable)
            .map(_ && _)
            .distinct
            .map(Option.when(_) {
              FieldChrome.boxButton(Val(Icon.Close), FieldChrome.named(label)(_.clearField(_)), "mp-input-clear") {
                list.close()
                empty()
                KitDom.focusNow(port.id)
              }
            })
        },
        OptionField.chevron,
        list.popup(label, OptionField.boxOf(field.ref))
      ),
      boxClass = "mp-input-box-combo",
      box = OptionField.openOnPress(field.ref, editable, list, select = true)
    )
  end build
end ComboBox

/** What [[ComboBox]] and [[MultiSelect]] share around their input. */
private[components] object OptionField:

  def boxOf(input: dom.Element): dom.Element = input.closest(".mp-input-box")

  def chevron: UI = span(cls := "mp-input-chevron", aria.hidden := true, Icons(Icon.ChevronDown, 14))

  def placeholder(c: FieldConfig)(using i18n: AppI18n[?]): Signal[String] =
    c.placeholder
      .combineLatest(i18n.locale)
      .map((own, locale) => if own.isEmpty then KitLabels.of(locale).choose else own)

  /** The whole box opens the list, as in a native select; pressed outside its input, it closes it again. */
  def openOnPress(input: => dom.HTMLInputElement, editable: Signal[Boolean], list: OptionList[?], select: Boolean): UI =
    UI.fragment(
      onMouseDown --> { ev =>
        val onButton = ev.target match
          case at: dom.Element => at.closest("button, .mp-popup") != null
          case _               => false
        if !onButton && editable.peek() && ev.button == 0 then
          val wasOpen = list.isOpen.peek()
          if ev.target != input then
            ev.preventDefault()
            input.focus()
            if wasOpen then list.close()
          if !wasOpen then
            list.open()
            if select then
              // After the press has put the caret somewhere.
              val _ = dom.window.setTimeout(() => if list.typed.isEmpty then input.select(), 0)
      }
    )
end OptionField
