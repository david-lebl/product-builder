package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.AppI18n

/** One choice of a few, all of them visible: native radios, so Tab stops once and the arrow keys move the choice. With
  * more than about seven choices, use `SelectField` or `ComboBox`.
  *
  * {{{
  * RadioGroup(session.delivery, t("delivery"))(methods, _.name)(_.cards(3), _.describe(_.eta), _.trailing(m => price(m)))
  * RadioGroup(quantity, t("quantity"))(Seq(25, 50, 100), _.toString)(_.pills)
  * RadioGroup.optional(form.reason, t("reason"))(Reason.values.toSeq, r => t(r.key))(_.required)   // Rule.chosen
  * }}}
  */
object RadioGroup:

  final case class Options[A] private[RadioGroup] (
      private[RadioGroup] val field: FieldConfig = FieldConfig(),
      private[RadioGroup] val choice: ChoiceConfig[A] = ChoiceConfig[A]()
  ) extends ChoiceOptions[A, Options[A]]:
    protected def withField(change: FieldConfig => FieldConfig): Options[A]          = copy(field = change(field))
    protected def withChoice(change: ChoiceConfig[A] => ChoiceConfig[A]): Options[A] = copy(choice = change(choice))

    /** One bar with a raised part: two to four short names, e.g. for views of a page. */
    def segmented: Options[A] = withChoice(_.copy(look = ChoiceLook.Segmented))

  /** A choice that always has a value. `text` is the name of a choice. */
  def apply[A](port: FieldPort[A], label: Live[String])(values: Live[Seq[A]], text: A => Live[String])(
      mods: KitMod[Options[A]]*
  )(using AppI18n[?]): HtmlElement =
    build(port, label, values.signal.map(_.map(Some(_))), text, "", port.raw.map(Some(_)), _.foreach(port.edit), mods)

  /** A choice that can be empty. With `empty`, the first choice of that name takes it back; without, nothing is chosen
    * until the user chooses, and it cannot be taken back.
    */
  def optional[A](port: FieldPort[Option[A]], label: Live[String], empty: Option[Live[String]] = None)(
      values: Live[Seq[A]],
      text: A => Live[String]
  )(mods: KitMod[Options[A]]*)(using AppI18n[?]): HtmlElement =
    val offered = values.signal.map(all => empty.map(_ => None).toList ++ all.map(Some(_)))
    build(port, label, offered, text, empty.getOrElse(""), port.raw, port.edit, mods)

  private def build[A](
      port: FieldPort[?],
      label: Live[String],
      values: Signal[Seq[Option[A]]],
      text: A => Live[String],
      empty: Live[String],
      chosen: Signal[Option[A]],
      choose: Option[A] => Unit,
      mods: Seq[KitMod[Options[A]]]
  )(using AppI18n[?]): HtmlElement =
    val (o, extra) = KitMod.resolve(Options[A](), mods)
    ChoiceGroup(port, label.signal, o.field, o.choice, "radio")(
      values,
      _.fold(empty)(text),
      value => chosen.map(_ == value).distinct,
      (value, on) => if on then choose(value),
      extra
    )
end RadioGroup

/** Several choices of a few, all of them visible. The value is the set of the ticked ones.
  *
  * {{{ CheckboxGroup(form.roles, t("roles"))(Role.values.toSeq, r => t(r.key))(_.horizontal, _.required)   // Rule.someChosen }}}
  */
object CheckboxGroup:

  final case class Options[A] private[CheckboxGroup] (
      private[CheckboxGroup] val field: FieldConfig = FieldConfig(),
      private[CheckboxGroup] val choice: ChoiceConfig[A] = ChoiceConfig[A]()
  ) extends ChoiceOptions[A, Options[A]]:
    protected def withField(change: FieldConfig => FieldConfig): Options[A]          = copy(field = change(field))
    protected def withChoice(change: ChoiceConfig[A] => ChoiceConfig[A]): Options[A] = copy(choice = change(choice))

  def apply[A](port: FieldPort[Set[A]], label: Live[String])(values: Live[Seq[A]], text: A => Live[String])(
      mods: KitMod[Options[A]]*
  )(using AppI18n[?]): HtmlElement =
    val (o, extra) = KitMod.resolve(Options[A](), mods)
    ChoiceGroup(port, label.signal, o.field, o.choice, "checkbox")(
      values.signal.map(_.map(Some(_))),
      _.fold[Live[String]]("")(text),
      value => port.raw.map(set => value.exists(set)).distinct,
      (value, on) => value.foreach(a => port.edit(if on then port.raw.peek() + a else port.raw.peek() - a)),
      extra
    )
end CheckboxGroup
