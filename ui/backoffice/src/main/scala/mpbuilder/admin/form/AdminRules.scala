package mpbuilder.admin.form

import mpbuilder.shared.{Money, NonEmptyString, Quantity}
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.shared.form.DomainRules

/** Field rules shared by the backoffice forms. */
object AdminRules:

  /** Text that may be left out, trimmed. */
  val optionalText: Rule[String, Option[NonEmptyString]] = Rule.optional(DomainRules.nonEmpty)

  /** Whole number of pieces, at least one. */
  val quantity: Rule[String, Quantity] = Rule.int(min = Some(1)).to(n => Right(Quantity.unsafe(n)))

  /** Amount of money above zero. */
  val positiveMoney: Rule[String, Money] =
    Rule.decimal().to(n => Either.cond(n > 0, Money(n), FieldIssue.App("adm-form-amount-positive")))
