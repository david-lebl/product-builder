package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.*
import mpbuilder.ui.kit.form.Field
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom
import zio.*

/** Native drop-down over typed options.
  *
  * {{{
  * SelectField(country, Country.values.toSeq)(c => i18n.t(s"country-$c")).label(i18n.t("country")).required.ui
  * SelectField.of(state.currency, "currency", currencies)(_.toString).small.ui
  * }}}
  *
  * While nothing is chosen (or the value is not among the options) it shows the placeholder.
  */
final case class SelectField[A] private (
    private val binding: Binding[Option[A]],
    private val options: Signal[Seq[A]],
    private val optionText: A => Text,
    protected val settings: FieldSettings = FieldSettings(),
    private val hint: Option[Signal[String]] = None,
    private val canClear: Boolean = false,
    private val group: Option[A => Text] = None,
    private val extraMods: Seq[Mod[Select]] = Nil
)(using CanEqual[A, A])
    extends FieldBuilder[SelectField[A]]:

  protected def withSettings(settings: FieldSettings): SelectField[A] = copy(settings = settings)

  /** What it says while nothing is chosen, instead of "Choose…". */
  def placeholder(text: Text): SelectField[A] = copy(hint = Some(Live.signal(text)))

  /** The placeholder can be picked again, clearing the choice. */
  def clearable: SelectField[A] = copy(canClear = true)

  /** Puts neighbouring options with the same title under a heading. */
  def groupBy(title: A => Text): SelectField[A] = copy(group = Some(title))

  /** Anything else for the native `<select>`. */
  def mods(mods: Mod[Select]*): SelectField[A] = copy(extraMods = extraMods ++ mods)

  def ui(using i18n: AppI18n[?]): HtmlElement =
    val locked        = settings.disabled.combineWithFn(settings.readOnly)(_ || _)
    val selectedIndex = binding.value.combineWithFn(options)((chosen, all) => chosen.fold(-1)(all.indexOf(_)))
    FieldChrome.render(binding.id, settings, binding.issue, boxClass = "mp-input-box-select")(
      select(
        cls := "mp-input-native",
        FieldChrome.control(binding.id, settings.copy(disabled = locked), binding.issue),
        option(
          value      := "",
          L.disabled := !canClear,
          hidden <-- selectedIndex.map(_ >= 0 && !canClear),
          child.text <-- hint.getOrElse(i18n.locale.map(KitLabels.of(_).choose))
        ),
        children <-- options.map(optionElements),
        // After `children`: the option has to exist before it can be selected.
        inContext(element =>
          selectedIndex.combineWithFn(options)((index, _) => index) --> { index =>
            element.ref.value = if index < 0 then "" else index.toString
          }
        ),
        onChange.mapToValue.runWith { key =>
          binding.set(key.toIntOption.flatMap(options.unsafeCurrent.lift))
        },
        onBlur.run(binding.blur),
        extraMods
      )
    )

  private def optionElements(all: Seq[A]): Seq[HtmlElement] =
    def element(entry: (A, Int)): HtmlElement =
      option(value := entry._2.toString, child.text <-- Live.signal(optionText(entry._1)))
    group match
      case None        => all.zipWithIndex.map(element)
      case Some(title) =>
        SelectField
          .runs(all.zipWithIndex)((option, _) => title(option))
          .map((heading, entries) => optGroup(attr("label") <-- Live.signal(heading), entries.map(element)))

object SelectField:

  /** Neighbouring entries whose titles currently read the same, together under the title. */
  private[components] def runs[E](entries: Seq[E])(title: E => Text): Seq[(Text, Seq[E])] =
    entries
      .foldLeft(Vector.empty[(String, Text, Vector[E])]) { (done, entry) =>
        val heading = title(entry)
        val name    = Live.now(heading)
        done.lastOption match
          case Some((`name`, first, run)) => done.init :+ (name, first, run :+ entry)
          case _                          => done :+ (name, heading, Vector(entry))
      }
      .map((_, heading, run) => heading -> run)

  /** A choice that starts empty (`Rule.chosen` makes it required). */
  def apply[A](field: Field[Option[A], ?], options: Live[Seq[A]])(text: A => Text)(using
      CanEqual[A, A]
  ): SelectField[A] = new SelectField(Binding.field(field), Live.signal(options), text)

  /** A choice that always has a value. */
  def always[A](field: Field[A, ?], options: Live[Seq[A]])(text: A => Text)(using CanEqual[A, A]): SelectField[A] =
    new SelectField(Binding.total(Binding.field(field)), Live.signal(options), text)

  def of[A](ref: VarRef[A], id: String, options: Live[Seq[A]])(text: A => Text)(using
      CanEqual[A, A]
  ): SelectField[A] = new SelectField(Binding.total(Binding.ref(ref, id)), Live.signal(options), text)

  def controlled[A](value: Signal[Option[A]], onChange: Option[A] => UIO[Unit], id: String, options: Live[Seq[A]])(
      text: A => Text
  )(using CanEqual[A, A]): SelectField[A] =
    new SelectField(Binding(id, value, onChange), Live.signal(options), text)
