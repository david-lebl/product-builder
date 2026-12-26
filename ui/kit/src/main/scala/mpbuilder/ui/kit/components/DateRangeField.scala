package mpbuilder.ui.kit.components

import java.time.LocalDate

import cats.effect.IO
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.{DateRange, Dates, FieldPort}
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import org.scalajs.dom

/** Two dates with one calendar: after the start it goes on with the end. Both can also be typed.
  *
  * {{{
  * val validity = DateRange("validity", Rule.date())
  * DateRangeField(validity, t("validity"))(_.required, _.min := Dates.today())
  * }}}
  *
  * The issue of each end shows under its own field.
  */
object DateRangeField:

  final case class Options private[DateRangeField] (
      private[DateRangeField] val field: FieldConfig,
      private[DateRangeField] val limits: Signal[DayLimits] = Val(DayLimits()),
      private[DateRangeField] val isClearable: Boolean = false,
      private[DateRangeField] val isNameHidden: Boolean = false
  ):
    private def limit[A](v: Signal[A])(set: (DayLimits, A) => DayLimits): Options =
      copy(limits = limits.combineLatest(v).map(set(_, _)))

    /** Marks both ends with `*`; the check itself is the rule of the range. */
    def required: Options                       = copy(field = field.copy(required = true))
    def disabled: LiveSetting[Boolean, Options] = LiveSetting(v => copy(field = field.copy(disabled = v)))
    def small: Options                          = copy(field = field.copy(size = FieldSize.Sm))

    /** Does not reserve a line for messages. */
    def compact: Options = copy(field = field.copy(compact = true))

    /** Keeps the name of the range for screen readers only. */
    def hideLabel: Options = copy(isNameHidden = true)

    /** The first and the last day the calendar offers. Typed text is checked by the rule. */
    def min: LiveSetting[LocalDate, Options] = LiveSetting(limit(_)((l, day) => l.copy(min = Some(day))))
    def max: LiveSetting[LocalDate, Options] = LiveSetting(limit(_)((l, day) => l.copy(max = Some(day))))

    /** Days the calendar does not offer as a start or an end. */
    def dayDisabled(test: LocalDate => Boolean): Options = limit(Val(test))((l, t) => l.copy(isDisabled = t))

    /** Shows a clear button in each end while it has a value. */
    def clearable: Options = copy(isClearable = true)
  end Options

  private enum End derives CanEqual:
    case Start, Finish

  def apply(range: DateRange[?], label: Live[String])(mods: KitMod[Options]*)(using AppI18n[?]): HtmlElement =
    of(range.start, range.end, label)(mods*)

  /** Over two values that are not a [[DateRange]]. */
  def of(from: FieldPort[String], to: FieldPort[String], label: Live[String])(mods: KitMod[Options]*)(using
      i18n: AppI18n[?]
  ): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(DateInput.defaults), mods)
    val name       = label.signal
    val nameId     = s"${from.id}-range"
    val open       = Var(Option.empty[End])
    val start      = from.raw.map(Dates.parse).distinct
    val finish     = to.raw.map(Dates.parse).distinct

    def text(of: KitLabels => String): Signal[String] = i18n.locale.map(l => of(KitLabels.of(l)))
    def endName(end: End): Signal[String]             = text(l => if end == End.Start then l.from else l.to)

    def choose(day: LocalDate): Unit =
      if open.now().contains(End.Start) then
        from.edit(day.toString)
        if finish.peek().exists(_.isBefore(day)) then to.edit("")
        open.set(Some(End.Finish))
      else
        to.edit(day.toString)
        open.set(None)

    lazy val box: HtmlElement = div(
      cls             := "mp-range",
      role            := "group",
      aria.labelledBy := nameId,
      span(
        idAttr := nameId,
        cls    := (if o.isNameHidden then "mp-visually-hidden" else "mp-field-label"),
        child.text <-- name
      ),
      div(
        cls := "mp-range-ends",
        end(from, End.Start),
        end(to, End.Finish),
        child.maybe <-- open.signal.map(_.isDefined).distinct.map(Option.when(_)(calendar))
      ),
      extra
    )

    def end(port: FieldPort[String], which: End): HtmlElement =
      // `isOpen` of the shared text field, as a view of the one calendar both ends have.
      val isOpen = open.zoomLazy(_.contains(which))((now, on) => if on then Some(which) else now.filter(_ != which))
      DateInput(port, endName(which), o.field, isOpen, o.isClearable, UI.empty)(_ => UI.empty)

    def calendar: HtmlElement =
      val active = open.signal.map(_.getOrElse(End.Finish)).distinct
      val focus  = if active.peek() == End.Start then start.peek() else finish.peek().orElse(start.peek())
      Calendar(
        focus.getOrElse(Dates.today()),
        FieldChrome.named(name)(_.calendar(_)),
        o.limits.combineLatest(active).combineLatest(start).map { case ((limits, which), first) =>
          if which == End.Start then limits else limits.from(first)
        },
        start.combineLatest(finish),
        caption = span(cls := "mp-cal-caption", aria.live := "polite", child.text <-- active.flatMapSwitch(endName))
      )(choose).amend(
        cls := "mp-range-cal",
        Overlay.popup(IO(open.set(None)), box.ref.querySelector(".mp-range-ends"))
      )

    box
  end of
end DateRangeField
