package mpbuilder.ui.kit.form

import java.time.LocalDate

/** Parses the raw value of a field, or says why it is not accepted. Validation and parsing are one step, so what a form
  * submits is exactly what was validated.
  *
  * Rules are pure. Asynchronous checks (registry lookup, "e-mail already used") run as workflows and report with
  * [[FormField.fail]].
  */
type Rule[-Raw, +A] = Raw => Either[FieldIssue, A]

extension [Raw, A](self: Rule[Raw, A])

  /** Feeds this rule's result to `next`; the first issue wins. */
  def to[B](next: Rule[A, B]): Rule[Raw, B] = raw => self(raw).flatMap(next)

  /** Reports `issue` instead of this rule's own, for a more helpful text. */
  def or(issue: FieldIssue): Rule[Raw, A] = raw => self(raw).left.map(_ => issue)

object Rule:

  /** Any text, trimmed. */
  val text: Rule[String, String] = s => Right(s.trim)

  /** Any value, unchanged. */
  def any[A]: Rule[A, A] = Right(_)

  /** Non-blank text, trimmed. */
  val required: Rule[String, String] =
    s => Either.cond(!s.isBlank, s.trim, FieldIssue.Required)

  /** Blank text is `None`; anything else must satisfy `rule`. */
  def optional[A](rule: Rule[String, A]): Rule[String, Option[A]] =
    s => if s.isBlank then Right(None) else rule(s).map(Some(_))

  /** A choice that must be made. */
  def chosen[A]: Rule[Option[A], A] = _.toRight(FieldIssue.Required)

  /** At least one choice of several. */
  def someChosen[A]: Rule[Set[A], Set[A]] = s => Either.cond(s.nonEmpty, s, FieldIssue.Required)

  /** A box that must be ticked, e.g. the terms. */
  val ticked: Rule[Boolean, Boolean] = on => Either.cond(on, on, FieldIssue.Required)

  def minLength(min: Int): Rule[String, String] =
    s => Either.cond(s.length >= min, s, FieldIssue.TooShort(min))

  def maxLength(max: Int): Rule[String, String] =
    s => Either.cond(s.length <= max, s, FieldIssue.TooLong(max))

  def matching(regex: String, issue: FieldIssue): Rule[String, String] =
    s => Either.cond(s.matches(regex), s, issue)

  /** Required e-mail address. Deliberately loose: only sending a message proves that an address exists. */
  val email: Rule[String, String] =
    required.to(matching("""[^@\s]+@[^@\s]+\.[^@\s.]+""", FieldIssue.InvalidEmail))

  /** Required phone number: 9 to 15 digits, optionally with `+`, spaces, dashes and brackets. Keeps the typed format. */
  val phone: Rule[String, String] =
    required.to { s =>
      val digits = s.count(_.isDigit)
      Either.cond(
        s.matches("""\+?[0-9 ()\-/.]+""") && digits >= 9 && digits <= 15,
        s,
        FieldIssue.InvalidPhone
      )
    }

  /** Required decimal number. Accepts a comma or a dot, and spaces between digit groups ("1 250,50"). */
  def decimal(min: Option[BigDecimal] = None, max: Option[BigDecimal] = None): Rule[String, BigDecimal] =
    required.to(s => parseDecimal(s).toRight(FieldIssue.NotANumber).flatMap(inRange(min, max)))

  /** Required whole number. */
  def int(min: Option[Int] = None, max: Option[Int] = None): Rule[String, Int] =
    decimal(min.map(BigDecimal(_)), max.map(BigDecimal(_)))
      .to(n => Either.cond(n.isValidInt, n.toInt, FieldIssue.NotAWholeNumber))

  private def inRange(min: Option[BigDecimal], max: Option[BigDecimal]): Rule[BigDecimal, BigDecimal] =
    n => Either.cond(!min.exists(n < _) && !max.exists(n > _), n, FieldIssue.OutOfRange(min, max))

  /** Required date: what a `DateField` gives, or any text [[Dates.parse]] understands. */
  def date(min: Option[LocalDate] = None, max: Option[LocalDate] = None): Rule[String, LocalDate] =
    required.to { s =>
      Dates.parse(s).toRight(FieldIssue.InvalidDate).flatMap { day =>
        Either.cond(!min.exists(day.isBefore) && !max.exists(day.isAfter), day, FieldIssue.DateOutOfRange(min, max))
      }
    }

  /** Refuses single days, e.g. weekends: `Rule.date().to(Rule.day(isWorkingDay))`. */
  def day(isAvailable: LocalDate => Boolean): Rule[LocalDate, LocalDate] =
    day => Either.cond(isAvailable(day), day, FieldIssue.DateNotAvailable)

  /** Required colour code: six hex digits, with or without `#`. Gives it as `#1a2b3c`, like the browser does. */
  val hexColor: Rule[String, String] =
    required.to { s =>
      val digits = s.stripPrefix("#")
      Either.cond(digits.matches("[0-9a-fA-F]{6}"), s"#${digits.toLowerCase}", FieldIssue.InvalidColor)
    }

  /** Parses what [[decimal]] accepts. */
  def parseDecimal(raw: String): Option[BigDecimal] =
    val compact = raw.filterNot(c => c.isWhitespace || c == '\u00a0' || c == '\u202f').replace(',', '.')
    Option.when(compact.matches("""[+-]?([0-9]+(\.[0-9]*)?|\.[0-9]+)"""))(BigDecimal(compact))
