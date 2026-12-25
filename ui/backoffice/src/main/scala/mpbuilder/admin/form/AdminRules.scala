package mpbuilder.admin.form

import kyo.*
import mpbuilder.shared.{Money, NonEmptyString, Quantity}
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.shared.form.DomainRules

/** Field rules shared by the backoffice forms. */
object AdminRules:

  /** Required text, trimmed. */
  val text: Rule[String, NonEmptyString] = Rule.required.to(DomainRules.of(NonEmptyString(_), FieldIssue.Required))

  /** Text that may be left out, trimmed. */
  val optionalText: Rule[String, Option[NonEmptyString]] = Rule.optional(text)

  /** Whole number of pieces, at least one. */
  val quantity: Rule[String, Quantity] = Rule.int(min = Some(1)).to(n => Result.succeed(Quantity.unsafe(n)))

  /** Amount of money above zero. */
  val positiveMoney: Rule[String, Money] =
    Rule
      .decimal()
      .to(n => if n > 0 then Result.succeed(Money(n)) else Result.fail(FieldIssue.App("adm-form-amount-positive")))
