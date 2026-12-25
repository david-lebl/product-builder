package mpbuilder.ui.kit.form

import zio.prelude.Validation

import scala.util.matching.Regex

/** Parses raw input into a typed value, or says why it cannot: validation and parsing are one step, so what a form
  * accepted is exactly what its command receives.
  *
  * {{{
  * Rule.required.andThen(Rule.email)                 // Rule[String, String]
  * Rule.int.andThen(Rule.between(1, 10000))          // Rule[String, Int]
  * Rule.phone.optional                               // Rule[String, Option[String]]: blank is fine
  * }}}
  */
final class Rule[-Raw, +A](val parse: Raw => Either[FieldIssue, A]):

  def apply(raw: Raw): Either[FieldIssue, A] = parse(raw)

  def map[B](f: A => B): Rule[Raw, B] = Rule(raw => parse(raw).map(f))

  /** Feeds the parsed value into `next`. */
  def andThen[B](next: Rule[A, B]): Rule[Raw, B] = Rule(raw => parse(raw).flatMap(next.parse))

  /** Rejects parsed values that do not satisfy `accept`. */
  def ensure(accept: A => Boolean, issue: => FieldIssue): Rule[Raw, A] =
    Rule(raw => parse(raw).filterOrElse(accept, issue))

  /** Reports every failure as `issue` (e.g. one app message for a composite rule). */
  def as(issue: => FieldIssue): Rule[Raw, A] = Rule(raw => parse(raw).left.map(_ => issue))

object Rule:

  extension [A](rule: Rule[String, A])

    /** Blank input is `None`; anything else must satisfy the rule. */
    def optional: Rule[String, Option[A]] =
      Rule(raw => if raw.isBlank then Right(None) else rule.parse(raw).map(Some(_)))

    /** Blank input is `default`; anything else must satisfy the rule. */
    def orDefault(default: => A): Rule[String, A] = optional.map(_.getOrElse(default))

  /** Accepts anything unchanged. */
  def any[A]: Rule[A, A] = Rule(Right(_))

  /** Accepts any text, trimmed. */
  val trimmed: Rule[String, String] = Rule(raw => Right(raw.trim))

  /** Non-blank text, trimmed. */
  val required: Rule[String, String] = trimmed.ensure(_.nonEmpty, FieldIssue.Required)

  /** A choice that has been made. */
  def chosen[A]: Rule[Option[A], A] = Rule(_.toRight(FieldIssue.Required))

  /** At least one choice out of many. */
  def someChosen[A]: Rule[Set[A], Set[A]] = any[Set[A]].ensure(_.nonEmpty, FieldIssue.Required)

  /** A box that must be ticked (terms of service). */
  val checked: Rule[Boolean, Boolean] = any[Boolean].ensure(identity, FieldIssue.Required)

  def minLength(min: Int): Rule[String, String] = any[String].ensure(_.length >= min, FieldIssue.TooShort(min))
  def maxLength(max: Int): Rule[String, String] = any[String].ensure(_.length <= max, FieldIssue.TooLong(max))

  def pattern(regex: Regex, issue: => FieldIssue = FieldIssue.InvalidFormat): Rule[String, String] =
    trimmed.ensure(regex.matches, issue)

  val email: Rule[String, String] = pattern("[^@\\s]+@[^@\\s]+\\.[^@\\s]+".r, FieldIssue.InvalidEmail)

  /** A phone number with an optional `+` prefix, 6–15 digits; spaces, dashes, dots and parentheses are dropped. */
  val phone: Rule[String, String] =
    Rule[String, String](raw => Right(raw.filterNot(c => c.isWhitespace || "-.()".contains(c))))
      .ensure("\\+?[0-9]{6,15}".r.matches, FieldIssue.InvalidPhone)

  /** A whole number; blank input is `Required`. */
  val int: Rule[String, Int] =
    required.andThen(Rule(text => ungrouped(text).toIntOption.toRight(FieldIssue.NotAnInteger)))

  /** A decimal number with a `.` or `,` separator; blank input is `Required`. */
  val decimal: Rule[String, BigDecimal] =
    required.andThen(Rule { text =>
      val normalized = ungrouped(text).replace(',', '.')
      if "[+-]?([0-9]+\\.?[0-9]*|\\.[0-9]+)".r.matches(normalized) then Right(BigDecimal(normalized))
      else Left(FieldIssue.NotANumber)
    })

  def between[N](min: N, max: N)(using num: Numeric[N]): Rule[N, N] = range(Some(min), Some(max))
  def min[N](min: N)(using num: Numeric[N]): Rule[N, N]             = range(Some(min), None)
  def max[N](max: N)(using num: Numeric[N]): Rule[N, N]             = range(None, Some(max))

  /** Within the inclusive bounds that are given. */
  def range[N](min: Option[N], max: Option[N])(using num: Numeric[N]): Rule[N, N] =
    any[N].ensure(
      n => min.forall(num.gteq(n, _)) && max.forall(num.lteq(n, _)),
      FieldIssue.OutOfRange(min.map(asDecimal), max.map(asDecimal))
    )

  /** Lifts a smart constructor. Its own error (developer English) is replaced by `issue`. */
  def fromEither[Raw, A](construct: Raw => Either[Any, A], issue: => FieldIssue): Rule[Raw, A] =
    Rule(raw => construct(raw).left.map(_ => issue))

  /** [[fromEither]] for constructors returning a `Validation`. */
  def fromValidation[Raw, A](construct: Raw => Validation[Any, A], issue: => FieldIssue): Rule[Raw, A] =
    fromEither(construct(_).toEither, issue)

  private def asDecimal[N](n: N): BigDecimal = BigDecimal(n.toString)

  /** Digits as people type them: `10 000` (plain, no-break or narrow no-break spaces). */
  private def ungrouped(text: String): String = text.filterNot(c => c.isWhitespace || c == '\u00a0' || c == '\u202f')
