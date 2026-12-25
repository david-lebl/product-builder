package mpbuilder.admin.form

import mpbuilder.shared.NonEmptyString
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.shared.form.DomainRules

/** Field rules shared by the backoffice forms. */
object AdminRules:

  /** Required text, trimmed. */
  val text: Rule[String, NonEmptyString] = Rule.required.to(DomainRules.of(NonEmptyString(_), FieldIssue.Required))

  /** Text that may be left out, trimmed. */
  val optionalText: Rule[String, Option[NonEmptyString]] = Rule.optional(text)
