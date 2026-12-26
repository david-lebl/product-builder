package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}

/** Native select over typed values: best on phones, for up to about ten options. With more, or to search in them, use
  * `ComboBox`.
  *
  * {{{
  * SelectField(session.country, t("country"))(Country.values.toSeq, c => t(c.key))()          // always a value
  * SelectField.optional(session.reason, t("reason"))(reasons, _.name)(_.required)             // starts empty
  * }}}
  */
object SelectField:

  final case class Options private[SelectField] (
      private[SelectField] val field: FieldConfig = FieldConfig()
  ) extends FieldOptions[Options]:
    protected def withField(change: FieldConfig => FieldConfig): Options = copy(field = change(field))

  /** A choice that always has a value. `text` is the name of an option. */
  def apply[A](port: FieldPort[A], label: Live[String])(values: Live[Seq[A]], text: A => Live[String])(
      mods: KitMod[Options]*
  )(using AppI18n[?]): HtmlElement = build(port, label, named(values, text), mods)

  /** A choice that can be empty: the first option (`empty`, or "Choose…") means "nothing chosen". With `Rule.chosen` it
    * must be made.
    */
  def optional[A](port: FieldPort[Option[A]], label: Live[String], empty: Option[Live[String]] = None)(
      values: Live[Seq[A]],
      text: A => Live[String]
  )(mods: KitMod[Options]*)(using i18n: AppI18n[?]): HtmlElement =
    val none    = empty.fold(i18n.locale.map(KitLabels.of(_).choose))(_.signal)
    val choices = none.combineLatest(named(values, text)).map { (first, all) =>
      (None, first) +: all.map((a, name) => (Some(a), name))
    }
    build[Option[A]](port, label, choices, mods)

  private def named[A](values: Live[Seq[A]], text: A => Live[String]): Signal[Seq[(A, String)]] =
    values.signal.flatMapSwitch(all => Signal.combineSeq(all.map(a => text(a).signal.map(a -> _)))).distinct

  private def build[A](
      port: FieldPort[A],
      label: Live[String],
      choices: Signal[Seq[(A, String)]],
      mods: Seq[KitMod[Options]]
  )(using AppI18n[?]): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    val name       = label.signal
    val state      = choices.combineLatest(port.raw)
    val index      = state.map((all, value) => all.indexWhere(_._1 == value)).distinct
    val wire       = UI.fragment(FieldChrome.control(port, name, o.field), extra)

    // An option's value is its position. Without the empty one, the browser would show the first choice for a value that
    // is not offered.
    def key(i: Int): String = if i < 0 then "" else i.toString

    def dropdown: HtmlElement =
      val offered = choices.combineLatest(index.map(_ < 0).distinct).map { (all, isMissing) =>
        val named = all.zipWithIndex.map { case ((_, text), i) => option(value := key(i), text) }
        if isMissing then option(value := key(-1), "") +: named else named
      }
      select(
        children <-- offered,
        // Derived from the options, so it runs after they are replaced: it selects one of them.
        inContext(el => offered.combineLatest(index) --> { (_, i) => el.ref.value = key(i) }),
        inContext { el =>
          onChange.mapToValue --> { chosen =>
            chosen.toIntOption.flatMap(choices.peek().lift).foreach((a, _) => port.edit(a))
            el.ref.value = key(index.peek()) // the owner of the value may have refused it
          }
        },
        wire
      )
    end dropdown

    // A select cannot be read-only; an input can, and its text can be focused and copied.
    def fixed: HtmlElement = input(
      typ      := "text",
      readOnly := true,
      value <-- state.map((all, value) => all.collectFirst { case (`value`, text) => text }.getOrElse("")),
      wire
    )

    FieldChrome.shell(
      port,
      name,
      o.field,
      control = child <-- o.field.readOnly.distinct.map(if _ then fixed else dropdown),
      trailing = span(cls := "mp-input-chevron", Icons(Icon.ChevronDown, 14)),
      boxClass = "mp-input-box-select"
    )
  end build
end SelectField
