package mpbuilder.ui.kit.form

import java.time.LocalDate
import kyo.*

/** Parses the raw value of a field, or says why it is not accepted. Validation and parsing are one step, so what a form
  * submits is exactly what was validated.
  *
  * Rules are pure. Asynchronous checks (registry lookup, "e-mail already used") run in the background and report with
  * [[FormField.fail]].
  */
type Rule[-Raw, +A] = Raw => Result[FieldIssue, A]

extension [Raw, A](self: Rule[Raw, A])

  /** Feeds this rule's result to `next`; the first issue wins. */
  def to[B](next: Rule[A, B]): Rule[Raw, B] = raw => self(raw).flatMap(next)

  /** Reports `issue` instead of this rule's own, for a more helpful text. */
  def or(issue: FieldIssue): Rule[Raw, A] = raw => self(raw).mapFailure(_ => issue)

object Rule:

  /** Any text, trimmed. */
  val text: Rule[String, String] = s => Result.succeed(s.trim)

  /** Any value, unchanged. */
  def any[A]: Rule[A, A] = Result.succeed(_)

  /** Non-blank text, trimmed. */
  val required: Rule[String, String] =
    s => if s.isBlank then Result.fail(FieldIssue.Required) else Result.succeed(s.trim)

  /** Blank text is `None`; anything else must satisfy `rule`. */
  def optional[A](rule: Rule[String, A]): Rule[String, Option[A]] =
    s => if s.isBlank then Result.succeed(None) else rule(s).map(Some(_))

  /** A choice that must be made. */
  def chosen[A]: Rule[Option[A], A] =
    case Some(a) => Result.succeed(a)
    case None    => Result.fail(FieldIssue.Required)

  /** A tick that must be set, e.g. on the terms of business. */
  val accepted: Rule[Boolean, Unit] =
    on => if on then Result.succeed(()) else Result.fail(FieldIssue.Required)

  /** At least one choice. */
  def nonEmpty[A]: Rule[Set[A], Set[A]] =
    chosen => if chosen.isEmpty then Result.fail(FieldIssue.Required) else Result.succeed(chosen)

  def minLength(min: Int): Rule[String, String] =
    s => if s.length < min then Result.fail(FieldIssue.TooShort(min)) else Result.succeed(s)

  def maxLength(max: Int): Rule[String, String] =
    s => if s.length > max then Result.fail(FieldIssue.TooLong(max)) else Result.succeed(s)

  def matching(regex: String, issue: FieldIssue): Rule[String, String] =
    s => if s.matches(regex) then Result.succeed(s) else Result.fail(issue)

  /** Required e-mail address. Deliberately loose: only sending a message proves that an address exists. */
  val email: Rule[String, String] =
    required.to(matching("""[^@\s]+@[^@\s]+\.[^@\s.]+""", FieldIssue.InvalidEmail))

  /** Required phone number: 9 to 15 digits, optionally with `+`, spaces, dashes and brackets. Keeps the typed format. */
  val phone: Rule[String, String] =
    required.to { s =>
      val digits = s.count(_.isDigit)
      if s.matches("""\+?[0-9 ()\-/.]+""") && digits >= 9 && digits <= 15 then Result.succeed(s)
      else Result.fail(FieldIssue.InvalidPhone)
    }

  /** Required decimal number. Accepts a comma or a dot, and spaces between digit groups ("1 250,50"). */
  def decimal(min: Option[BigDecimal] = None, max: Option[BigDecimal] = None): Rule[String, BigDecimal] =
    required.to(s => parseDecimal(s).fold(Result.fail(FieldIssue.NotANumber))(inRange(min, max)))

  /** Required whole number. */
  def int(min: Option[Int] = None, max: Option[Int] = None): Rule[String, Int] =
    decimal(min.map(BigDecimal(_)), max.map(BigDecimal(_))).to { n =>
      if n.isValidInt then Result.succeed(n.toInt) else Result.fail(FieldIssue.NotAWholeNumber)
    }

  /** Required date, as a `DateField` holds it: `2026-12-31`. */
  def date(min: Option[LocalDate] = None, max: Option[LocalDate] = None): Rule[String, LocalDate] =
    required.to { s =>
      parseDate(s) match
        case None                                 => Result.fail(FieldIssue.InvalidDate)
        case Some(d) if min.exists(d.isBefore(_)) => Result.fail(FieldIssue.TooEarly(min.get))
        case Some(d) if max.exists(d.isAfter(_))  => Result.fail(FieldIssue.TooLate(max.get))
        case Some(d)                              => Result.succeed(d)
    }

  /** Parses what [[date]] accepts. */
  def parseDate(raw: String): Option[LocalDate] = scala.util.Try(LocalDate.parse(raw.trim)).toOption

  private def inRange(min: Option[BigDecimal], max: Option[BigDecimal]): Rule[BigDecimal, BigDecimal] =
    n =>
      if min.exists(n < _) || max.exists(n > _) then Result.fail(FieldIssue.OutOfRange(min, max))
      else Result.succeed(n)

  /** Parses what [[decimal]] accepts. */
  def parseDecimal(raw: String): Option[BigDecimal] =
    val compact = raw.filterNot(c => c.isWhitespace || c == '\u00a0' || c == '\u202f').replace(',', '.')
    if compact.matches("""[+-]?([0-9]+(\.[0-9]*)?|\.[0-9]+)""") then Some(BigDecimal(compact)) else None
