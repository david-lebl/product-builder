package mpbuilder.ui.kit.components

import java.time.LocalDate
import kyo.*
import kyo.UI.*
import kyo.mpkit.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.SignalOps.mapDistinct
import mpbuilder.ui.kit.form.{DateRange, FieldPort, Rule}
import mpbuilder.ui.kit.i18n.AppI18n

/** A date, with the calendar of the browser. It works with the keyboard and on phones, and shows the date in the format of
  * the user's system. The raw value is `2026-12-31` or empty; the field's rule (`Rule.date`) turns it into a
  * `LocalDate`.
  *
  * {{{
  * DateField(expires, t("expires")).min(today).ui
  * }}}
  */
final case class DateField private (
    port: FieldPort[String],
    options: FieldOptions,
    earliest: Signal[Option[LocalDate]],
    latest: Signal[Option[LocalDate]]
) extends FieldBuilder[DateField]:

  protected def withOptions(change: FieldOptions => FieldOptions): DateField = copy(options = change(options))

  /** The calendar offers no earlier date. It does not check typed dates: that is the field's rule. */
  def min(date: LocalDate): DateField = copy(earliest = Signal.initConst(Some(date)))

  /** The calendar offers no later date. */
  def max(date: LocalDate): DateField = copy(latest = Signal.initConst(Some(date)))

  private[components] def within(from: Signal[Option[LocalDate]], to: Signal[Option[LocalDate]]): DateField =
    copy(earliest = from, latest = to)

  def ui(using AppI18n[?]): UI =
    FieldChrome.shell(
      port,
      options,
      control = FieldChrome.controlWith(port, options, earliest.combineLatest(latest)) { case (s, (from, to)) =>
        // A date input has no read-only state in kyo-ui, and an empty one shows a format that cannot be filled in.
        if s.readOnly then FieldChrome.wire(input.value(s.value).readOnly(true), port, options, s)
        else
          val base = dateInput
            .value(s.value)
            .disabled(s.disabled)
            .onChange(port.edit)
            .domProp("min", from.fold("")(_.toString))
            .domProp("max", to.fold(DateField.LastDay)(_.toString))
          FieldChrome.wire(base, port, options, s).cssClass("mp-input-date").onBlur(port.blur)
      }
    )
end DateField

object DateField:
  /** Without a limit Chrome lets the user type years with six digits. */
  private val LastDay = "9999-12-31"

  def apply(port: FieldPort[String], label: Prop[String]): DateField =
    val any = Signal.initConst(Option.empty[LocalDate])
    new DateField(port, FieldOptions(label), any, any)

/** The first and the last day of a period. Each calendar offers only days that fit the other one.
  *
  * {{{
  * period <- DateRange.init("report")
  * DateRangeField(period, t("from"), t("to"))
  * }}}
  */
object DateRangeField:
  def apply(range: DateRange, from: Prop[String], to: Prop[String])(using AppI18n[?]): UI =
    def day(raw: Signal[String]) = raw.mapDistinct(Rule.parseDate)
    val open                     = Signal.initConst(Option.empty[LocalDate])
    FormLayout.row(
      DateField(range.from, from).within(open, day(range.to.raw)).ui,
      DateField(range.to, to).within(day(range.from.raw), open).ui
    )
