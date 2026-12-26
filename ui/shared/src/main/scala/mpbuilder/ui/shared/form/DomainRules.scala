package mpbuilder.ui.shared.form

import mpbuilder.shared.{EmailAddress, Money, NonEmptyString}
import mpbuilder.ui.kit.form.{FieldIssue, Rule, to}
import zio.prelude.Validation

/** Rules that end in the domain's own types, so a form submits what a facade command needs. `ui/kit` cannot know them. */
object DomainRules:

  /** A domain smart constructor as a rule. Its messages are developer text in English, so `issue` takes their place. */
  def of[Raw, E, A](parse: Raw => Validation[E, A], issue: FieldIssue): Rule[Raw, A] =
    raw => parse(raw).toEither.left.map(_ => issue)

  /** Required e-mail address. */
  val email: Rule[String, EmailAddress] = Rule.email.to(of(EmailAddress(_), FieldIssue.InvalidEmail))

  /** Required text, trimmed. */
  val nonEmpty: Rule[String, NonEmptyString] = Rule.required.to(of(NonEmptyString(_), FieldIssue.Required))

  /** Required amount of money, zero or more. */
  val money: Rule[String, Money] = Rule.decimal(min = Some(0)).to(n => Right(Money(n)))
