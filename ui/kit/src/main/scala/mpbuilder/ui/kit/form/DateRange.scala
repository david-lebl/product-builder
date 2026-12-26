package mpbuilder.ui.kit.form

import java.time.LocalDate
import kyo.*

/** The two fields of a period of time; both ends are optional and belong to it. */
final class DateRange private (
    val from: FormField[String, Option[LocalDate]],
    val to: FormField[String, Option[LocalDate]]
):
  /** Both ends; stops the submit when one is not accepted. */
  def valid: (Option[LocalDate], Option[LocalDate]) < (Sync & Abort[FormInvalid]) =
    for
      first <- from.valid
      last  <- to.valid
    yield (first, last)

object DateRange:
  /** The fields get the ids `<id>-from` and `<id>-to`. */
  def init(id: String): DateRange < Sync =
    for
      from <- FormField.text(s"$id-from", Rule.optional(Rule.date()))
      to   <- FormField.dynamic(
        s"$id-to",
        "",
        from.raw.map(first => Rule.optional(Rule.date(min = Rule.parseDate(first))))
      )
    yield new DateRange(from, to)
