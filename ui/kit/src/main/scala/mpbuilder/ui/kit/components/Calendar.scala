package mpbuilder.ui.kit.components

import java.time.LocalDate
import java.time.temporal.ChronoUnit

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.Dates
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import org.scalajs.dom

/** The days that can be chosen. */
final private[components] case class DayLimits(
    min: Option[LocalDate] = None,
    max: Option[LocalDate] = None,
    isDisabled: LocalDate => Boolean = _ => false
):
  def allows(day: LocalDate): Boolean = clamp(day) == day && !isDisabled(day)

  def clamp(day: LocalDate): LocalDate =
    val late = min.filter(day.isBefore).getOrElse(day)
    max.filter(late.isAfter).getOrElse(late)

  /** A later first day, for the end of a range. */
  def from(start: Option[LocalDate]): DayLimits =
    copy(min = (min.toList ++ start).reduceOption((a, b) => if a.isAfter(b) then a else b))

/** One month to choose a day from; the content of the popup of [[DateField]] and [[DateRangeField]].
  *
  * Arrow keys move by a day or a week, Home and End within the week, Page Up and Page Down by a month (with Shift by a
  * year), Enter or Space chooses. The 42 day cells stay the same elements in every month, so the focus never gets lost.
  */
private[components] object Calendar:

  private val Cells = 42

  /** @param marked
    *   the first and last day of what is chosen now
    * @param caption
    *   a line above the month, e.g. which end of a range is chosen
    */
  def apply(
      start: LocalDate,
      label: Signal[String],
      limits: Signal[DayLimits],
      marked: Signal[(Option[LocalDate], Option[LocalDate])],
      caption: UI = UI.empty
  )(choose: LocalDate => Unit)(using i18n: AppI18n[?]): HtmlElement =
    val today  = Dates.today()
    val cursor = Var(limits.peek().clamp(start))
    val first  = cursor.signal.map(gridStart).distinct

    def text(of: KitLabels => String): Signal[String] = i18n.locale.map(l => of(KitLabels.of(l)))
    def move(to: LocalDate): Unit                     = cursor.set(limits.peek().clamp(to))
    def pick(day: LocalDate): Unit                    =
      if limits.peek().allows(day) then
        move(day)
        choose(day)

    def cell(index: Int): HtmlElement =
      val day       = first.map(_.plusDays(index.toLong))
      val isCurrent = day.combineLatest(cursor.signal).map(_ == _).distinct
      val isEdge    = day.combineLatest(marked).map { case (d, (from, to)) => from.contains(d) || to.contains(d) }
      td(
        role := "gridcell",
        cls  := "mp-cal-cell",
        cls("mp-cal-between") <-- day.combineLatest(marked).map { case (d, (from, to)) =>
          from.exists(!d.isBefore(_)) && to.exists(!d.isAfter(_))
        },
        ariaAttr("selected") <-- isEdge.map(_.toString),
        button(
          typ := "button",
          cls := "mp-cal-day",
          cls("mp-cal-day-out") <-- day.combineLatest(cursor.signal).map(_.getMonthValue != _.getMonthValue),
          tabIndex <-- isCurrent.map(if _ then 0 else -1),
          // Where the popup puts the focus when it opens.
          htmlAttr("autofocus", com.raquo.laminar.codecs.BooleanAsAttrPresenceCodec) <-- isCurrent,
          htmlAttr("aria-current", com.raquo.laminar.codecs.StringAsIsCodec) <--
            day.map(d => if d == today then "date" else "false"),
          ariaAttr("disabled") <-- day.combineLatest(limits).map((d, l) => (!l.allows(d)).toString),
          aria.label <-- day.combineLatest(i18n.locale).map(Dates.fullName(_, _)),
          onClick --> (_ => pick(day.peek())),
          child.text <-- day.map(_.getDayOfMonth.toString)
        )
      )
    end cell

    val days = List.tabulate(Cells)(cell)

    def focusCursor(): Unit =
      val index = ChronoUnit.DAYS.between(first.peek(), cursor.now()).toInt
      days(index).ref.querySelector("button").asInstanceOf[dom.HTMLElement].focus()

    def onKey(e: dom.KeyboardEvent): Unit =
      val day  = cursor.now()
      val next = Keyboard.of(e) match
        case Keyboard.ArrowLeft  => Some(day.minusDays(1))
        case Keyboard.ArrowRight => Some(day.plusDays(1))
        case Keyboard.ArrowUp    => Some(day.minusWeeks(1))
        case Keyboard.ArrowDown  => Some(day.plusWeeks(1))
        case Keyboard.Home       => Some(monday(day))
        case Keyboard.End        => Some(monday(day).plusDays(6))
        case Keyboard.PageUp     => Some(if e.shiftKey then day.minusYears(1) else day.minusMonths(1))
        case Keyboard.PageDown   => Some(if e.shiftKey then day.plusYears(1) else day.plusMonths(1))
        case _                   => None
      next.foreach { to =>
        e.preventDefault()
        move(to)
        focusCursor()
      }

    def step(icon: Icon, name: KitLabels => String, months: Long)(isPast: (LocalDate, DayLimits) => Boolean) =
      IconButton(icon, text(name))(
        _.small,
        _.disabled <-- cursor.signal.combineLatest(limits).map(isPast(_, _)),
        onClick --> (_ => move(cursor.now().plusMonths(months)))
      )

    div(
      cls  := "mp-popup mp-cal",
      role := "dialog",
      aria.label <-- label,
      caption,
      div(
        cls := "mp-cal-head",
        step(Icon.ChevronLeft, _.previousMonth, -1)((day, l) => l.min.exists(!_.isBefore(day.withDayOfMonth(1)))),
        span(
          cls       := "mp-cal-month",
          aria.live := "polite",
          child.text <-- cursor.signal.combineLatest(i18n.locale).map(Dates.monthName(_, _)).distinct
        ),
        step(Icon.ChevronRight, _.nextMonth, 1)((day, l) =>
          l.max.exists(_.isBefore(day.withDayOfMonth(1).plusMonths(1)))
        )
      ),
      table(
        cls  := "mp-cal-grid",
        role := "grid",
        aria.label <-- cursor.signal.combineLatest(i18n.locale).map(Dates.monthName(_, _)).distinct,
        onKeyDown --> onKey,
        thead(
          tr(
            List.tabulate(7) { i =>
              val day = monday(today).plusDays(i.toLong)
              th(
                cls                                                         := "mp-cal-weekday",
                htmlAttr("scope", com.raquo.laminar.codecs.StringAsIsCodec) := "col",
                htmlAttr("abbr", com.raquo.laminar.codecs.StringAsIsCodec) <--
                  i18n.locale.map(Dates.weekday(day, _, isShort = false)),
                child.text <-- i18n.locale.map(Dates.weekday(day, _, isShort = true))
              )
            }
          )
        ),
        tbody(days.grouped(7).toList.map(tr(_)))
      ),
      Button(text(_.today))(
        _.ghost,
        _.small,
        _.disabled <-- limits.map(!_.allows(today)),
        onClick --> (_ => pick(today))
      )
    )
  end apply

  private def monday(day: LocalDate): LocalDate = day.minusDays((day.getDayOfWeek.getValue - 1).toLong)

  private def gridStart(day: LocalDate): LocalDate = monday(day.withDayOfMonth(1))
end Calendar
