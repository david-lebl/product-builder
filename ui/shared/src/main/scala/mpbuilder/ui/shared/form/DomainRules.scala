package mpbuilder.ui.shared.form

import mpbuilder.customers.{CzechBusinessIds, Ico}
import mpbuilder.shared.*
import mpbuilder.ui.kit.form.{FieldIssue, Rule}

/** Form rules producing domain values: the domain's smart constructors decide, and what they reject is reported as a
  * translated [[FieldIssue]] (their own messages are developer English). Blank input is `Required`; use
  * `rule.optional` where a value may be missing.
  */
object DomainRules:

  val nonEmpty: Rule[String, NonEmptyString] = Rule.fromValidation(NonEmptyString(_), FieldIssue.Required)

  val email: Rule[String, EmailAddress] =
    Rule.required.andThen(Rule.fromValidation(EmailAddress(_), FieldIssue.InvalidEmail))

  /** Company registration number: 8 digits with a valid check digit. */
  val ico: Rule[String, Ico] = Rule.required.andThen(Rule.fromEither(Ico(_), FieldIssue.App("err-ico")))

  /** Czech VAT id, normalized (`CZ27074358`). */
  val dic: Rule[String, String] =
    Rule.required.andThen(Rule.fromEither(CzechBusinessIds.validateDic, FieldIssue.App("err-dic")))

  val positiveMm: Rule[String, PositiveMm] =
    Rule.decimal.andThen(Rule.fromValidation(PositiveMm(_), FieldIssue.App("err-positive")))

  val nonNegativeMm: Rule[String, NonNegativeMm] =
    Rule.decimal.andThen(Rule.fromValidation(NonNegativeMm(_), notNegative))

  /** A number of pieces, at least `min`. */
  def quantity(min: Int = 1): Rule[String, Quantity] =
    Rule.int.andThen(Rule.min(min.max(1))).andThen(Rule.fromValidation(Quantity(_), FieldIssue.App("err-positive")))

  /** An amount of money, zero or more, with at most two decimals. */
  val money: Rule[String, Money] =
    Rule.decimal
      .ensure(_.bigDecimal.stripTrailingZeros.scale <= 2, FieldIssue.App("err-money-decimals"))
      .andThen(Rule.fromValidation(Money.nonNegative, notNegative))

  val percentage: Rule[String, Percentage] =
    Rule.decimal.andThen(
      Rule.fromValidation(Percentage(_), FieldIssue.OutOfRange(Some(BigDecimal(0)), Some(BigDecimal(100))))
    )

  private def notNegative: FieldIssue = FieldIssue.OutOfRange(Some(BigDecimal(0)), None)
