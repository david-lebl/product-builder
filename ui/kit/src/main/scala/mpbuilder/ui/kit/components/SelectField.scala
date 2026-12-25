package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.mpkit.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}

/** Native select over typed values: best on phones, for up to about ten options. With more, or to search in them, use
  * `ComboBox`.
  *
  * {{{
  * SelectField(session.country, t("country"))(Country.values.toSeq)(c => t(c.key)).ui      // always a value
  * SelectField.optional(session.reason, t("reason"))(reasons)(_.name).required.ui          // starts empty
  * }}}
  */
final case class SelectField[A] private (
    port: FieldPort[A],
    options: FieldOptions,
    choices: AppI18n[?] => Signal[Seq[(A, String)]]
)(using CanEqual[A, A])
    extends FieldBuilder[SelectField[A]]:

  protected def withOptions(change: FieldOptions => FieldOptions): SelectField[A] = copy(options = change(options))

  def ui(using i18n: AppI18n[?]): UI =
    FieldChrome.shell(
      port,
      options,
      control = FieldChrome.controlWith(port, options, choices(i18n)) { (s, all) =>
        val current = all.indexWhere(_._1 == s.value)
        if s.readOnly then
          // A select cannot be read-only; an input can, and its text can be copied.
          val text = if current < 0 then "" else all(current)._2
          FieldChrome.wire(input.value(text).readOnly(true).disabled(s.disabled), port, options, s)
        else
          // Without an empty option the browser would show the first choice for a value that is not offered.
          val missing = if current < 0 then Seq(option.value("").selected(true)("")) else Seq.empty
          val offered = all.zipWithIndex.map { case ((_, text), i) =>
            option.value(i.toString).selected(i == current)(text)
          }
          val e = select
            .disabled(s.disabled)
            .onChange(key => key.toIntOption.flatMap(all.lift).fold(Kyo.unit: Unit < Async)((a, _) => port.edit(a)))
          FieldChrome.wire(e, port, options, s).onBlur(port.blur)(UI.fragment((missing ++ offered)*))
      },
      trailing = span.cssClass("mp-input-chevron")(Icons(Icon.ChevronDown, 14)),
      boxClass = "mp-input-box-select"
    )
end SelectField

object SelectField:

  /** A choice that always has a value. `text` is the name of an option. */
  def apply[A](port: FieldPort[A], label: Prop[String])(values: Prop[Seq[A]])(text: A => Prop[String])(using
      CanEqual[A, A]
  ): SelectField[A] =
    new SelectField(port, FieldOptions(label), _ => named(values, text))

  /** A choice that can be empty: the first option means "nothing chosen". With `Rule.chosen` it must be made. */
  def optional[A](
      port: FieldPort[Option[A]],
      label: Prop[String],
      empty: Option[Prop[String]] = None
  )(values: Prop[Seq[A]])(text: A => Prop[String])(using CanEqual[A, A]): SelectField[Option[A]] =
    given CanEqual[Option[A], Option[A]] = CanEqual.derived
    new SelectField(
      port,
      FieldOptions(label),
      i18n =>
        val none = empty.fold(i18n.locale.map(l => KitLabels.of(l).choose))(_.asSignal)
        none.combineLatest(named(values, text)).map((n, all) => (None, n) +: all.map((a, t) => (Some(a), t)))
    )

  private def named[A](values: Prop[Seq[A]], text: A => Prop[String]): Signal[Seq[(A, String)]] =
    given sameValues: CanEqual[Seq[A], Seq[A]]                    = CanEqual.derived
    given sameNames: CanEqual[Seq[(A, String)], Seq[(A, String)]] = CanEqual.derived
    def all(as: Seq[A]): Signal[Seq[(A, String)]]                 =
      as.foldLeft[Signal[Seq[(A, String)]]](Signal.initConst(Seq.empty)) { (acc, a) =>
        text(a) match
          case plain: String     => acc.map(_ :+ (a, plain))
          case signal: Signal[?] =>
            acc.combineLatest(signal.asInstanceOf[Signal[String]]).map((named, t) => named :+ (a, t))
      }
    values match
      case signal: Signal[?] => signal.asInstanceOf[Signal[Seq[A]]].switchMap(all)
      case as                => all(as.asInstanceOf[Seq[A]])
end SelectField
