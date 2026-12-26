package mpbuilder.ui.kit.form

import zio.*

/** The two linked fields of a `DateRangeField`. Both follow `rule`; an end before the start is an issue of the end.
  *
  * {{{
  * val validity = DateRange("promo-validity", Rule.optional(Rule.date()))
  * val form     = Form(validity.start, validity.end)
  * }}}
  */
final class DateRange[A] private (val start: FormField[String, A], val end: FormField[String, A]):

  def valid: IO[FormInvalid, (A, A)] = start.valid.zip(end.valid)

  /** Fills in saved dates, ISO or empty. */
  def load(from: String, to: String): UIO[Unit] = start.load(from) *> end.load(to)

object DateRange:

  def apply[A](id: String, rule: Rule[String, A], from: String = "", to: String = ""): DateRange[A] =
    val start = FormField.text(s"$id-from", rule, from)
    val end   = FormField.dynamic(s"$id-to", to, start.raw.map(notBefore(_, rule)))
    new DateRange(start, end)

  private def notBefore[A](start: String, rule: Rule[String, A]): Rule[String, A] = raw =>
    rule(raw).flatMap { parsed =>
      val isReversed = (for from <- Dates.parse(start); to <- Dates.parse(raw) yield to.isBefore(from)).contains(true)
      Either.cond(!isReversed, parsed, FieldIssue.EndBeforeStart)
    }
