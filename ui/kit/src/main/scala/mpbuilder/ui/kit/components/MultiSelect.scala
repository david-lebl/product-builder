package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.AppI18n

/** Several choices of many, with a search. The chosen ones are removable chips; Backspace in the empty input removes the
  * last. For a few choices use `CheckboxGroup`.
  *
  * {{{ MultiSelect(filter.customers, t("customers"))(customers, _.name)(_.meta(_.city)) }}}
  */
object MultiSelect:

  final case class Options[A] private[MultiSelect] (
      private[MultiSelect] val field: FieldConfig = FieldConfig(),
      private[MultiSelect] val list: OptionListConfig[A] = OptionListConfig[A]()
  ) extends OptionListOptions[A, Options[A]]:
    protected def withField(change: FieldConfig => FieldConfig): Options[A]                = copy(field = change(field))
    protected def withList(change: OptionListConfig[A] => OptionListConfig[A]): Options[A] = copy(list = change(list))

  def apply[A](port: FieldPort[Set[A]], label: Live[String])(values: Live[Seq[A]], text: A => Live[String])(
      mods: KitMod[Options[A]]*
  )(using AppI18n[?]): HtmlElement =
    val (o, extra) = KitMod.resolve(Options[A](), mods)
    val named      = label.signal
    val editable   = FieldChrome.editable(o.field)
    val chosen     = values.signal.combineLatest(port.raw).map((all, set) => all.filter(set)).distinct

    def toggle(a: A): Unit =
      val now = port.raw.peek()
      port.edit(if now(a) then now - a else now + a)

    lazy val list: OptionList[A] = OptionList(
      port.id,
      values,
      text,
      o.list,
      a => port.raw.map(_(a)),
      () => None,
      a => {
        toggle(a)
        if list.typed.exists(_.nonEmpty) then field.ref.select() // the next text replaces this one
      },
      editable,
      isMultiple = true
    )

    lazy val field: Input = input(
      typ := "text",
      controlled(value <-- list.query.map(_.getOrElse("")), onInput.mapToValue --> list.search),
      placeholder <-- OptionField
        .placeholder(o.field)
        .combineLatest(chosen)
        .map((text, some) => if some.isEmpty then text else ""),
      readOnly <-- o.field.readOnly,
      list.control,
      onKeyDown.filter(e => Keyboard.of(e) == Keyboard.Backspace && list.typed.forall(_.isEmpty)) --> { _ =>
        if editable.peek() then chosen.peek().lastOption.foreach(toggle)
      },
      onBlur --> (_ => list.close()),
      FieldChrome.control(port, named, o.field),
      extra
    )

    FieldChrome.shell(
      port,
      named,
      o.field,
      control = div(
        cls := "mp-chips",
        children <-- chosen.split(identity) { (a, _, _) =>
          val name = text(a).signal
          span(
            cls := "mp-chip",
            span(child.text <-- name),
            child.maybe <-- editable.map(Option.when(_) {
              FieldChrome.boxButton(Val(Icon.Close), FieldChrome.named(name)(_.clearField(_)))(toggle(a))
            })
          )
        },
        field
      ),
      trailing = UI.fragment(OptionField.chevron, list.popup(named, OptionField.boxOf(field.ref))),
      boxClass = "mp-input-box-combo",
      box = OptionField.openOnPress(field.ref, editable, list, select = false)
    )
  end apply
end MultiSelect
