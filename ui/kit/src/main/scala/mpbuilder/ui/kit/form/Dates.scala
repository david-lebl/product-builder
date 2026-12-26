package mpbuilder.ui.kit.form

import java.time.{DateTimeException, LocalDate}

import scala.scalajs.js

import mpbuilder.ui.kit.i18n.Locale

/** Dates as people type and read them. Without time zones: a date is a day in the calendar of the user. */
object Dates:

  private val DayFirst = """(\d{1,2})\s*[./]\s*(\d{1,2})\s*[./]\s*(\d{4})""".r
  private val Iso      = """(\d{4})-(\d{1,2})-(\d{1,2})""".r

  /** Reads `24. 12. 2026`, `24.12.2026`, `24/12/2026` and `2026-12-24`: the day comes first, the year has four digits.
    * Days that do not exist (29. 2. 2027) are refused.
    */
  def parse(text: String): Option[LocalDate] = text.trim match
    case DayFirst(day, month, year) => of(year, month, day)
    case Iso(year, month, day)      => of(year, month, day)
    case _                          => None

  private def of(year: String, month: String, day: String): Option[LocalDate] =
    try Some(LocalDate.of(year.toInt, month.toInt, day.toInt))
    catch case _: DateTimeException => None

  /** `24. 12. 2026` in Czech, `24/12/2026` in English, ISO otherwise. */
  def format(date: LocalDate, locale: Locale): String = locale.code match
    case "cs" => s"${date.getDayOfMonth}. ${date.getMonthValue}. ${date.getYear}"
    case "en" => f"${date.getDayOfMonth}%02d/${date.getMonthValue}%02d/${date.getYear}%04d"
    case _    => date.toString

  /** Today where the user is. `LocalDate.now()` would need the time zone database. */
  def today(): LocalDate =
    val now = new js.Date()
    LocalDate.of(now.getFullYear().toInt, now.getMonth().toInt + 1, now.getDate().toInt)

  /** `prosinec 2026` */
  private[kit] def monthName(date: LocalDate, locale: Locale): String =
    named(date, locale, js.Dynamic.literal(month = "long", year = "numeric"))

  /** `čtvrtek 24. prosince 2026` */
  private[kit] def fullName(date: LocalDate, locale: Locale): String =
    named(date, locale, js.Dynamic.literal(weekday = "long", day = "numeric", month = "long", year = "numeric"))

  private[kit] def weekday(date: LocalDate, locale: Locale, isShort: Boolean): String =
    named(date, locale, js.Dynamic.literal(weekday = if isShort then "short" else "long"))

  private def named(date: LocalDate, locale: Locale, parts: js.Object): String =
    // American English puts the month first.
    val tag  = if locale.code == "en" then "en-GB" else locale.code
    val noon = new js.Date(date.getYear, date.getMonthValue - 1, date.getDayOfMonth, 12)
    noon.asInstanceOf[js.Dynamic].toLocaleDateString(tag, parts).asInstanceOf[String]
end Dates
