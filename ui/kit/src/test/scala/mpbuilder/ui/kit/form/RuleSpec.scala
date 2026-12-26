package mpbuilder.ui.kit.form

import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.i18n.KitLabels
import zio.*
import zio.prelude.Validation

object RuleSpec extends ZSpec:

  "Rule" - {
    "required trims and rejects blank text" in {
      assert(Rule.required("  Jana ") == Right("Jana"))
      assert(Rule.required("   ") == Left(FieldIssue.Required))
    }

    "int accepts grouped digits and rejects the rest" in {
      assert(Rule.int("10 000") == Right(10000))
      assert(Rule.int("10\u00a0000") == Right(10000))
      assert(Rule.int("-3") == Right(-3))
      assert(Rule.int("1.5") == Left(FieldIssue.NotAnInteger))
      assert(Rule.int("99999999999") == Left(FieldIssue.NotAnInteger))
      assert(Rule.int("") == Left(FieldIssue.Required))
    }

    "decimal accepts a dot or a comma" in {
      assert(Rule.decimal("1,5") == Right(BigDecimal("1.5")))
      assert(Rule.decimal("1.5") == Right(BigDecimal("1.5")))
      assert(Rule.decimal(".5") == Right(BigDecimal("0.5")))
      assert(Rule.decimal("5,") == Right(BigDecimal(5)))
      assert(Rule.decimal("1,5,2") == Left(FieldIssue.NotANumber))
      assert(Rule.decimal(".") == Left(FieldIssue.NotANumber))
      assert(Rule.decimal("1e999999999") == Left(FieldIssue.NotANumber))
    }

    "ranges are inclusive and say their bounds" in {
      val quantity = Rule.int.andThen(Rule.between(1, 100))
      assert(quantity("1") == Right(1))
      assert(quantity("100") == Right(100))
      assert(quantity("101") == Left(FieldIssue.OutOfRange(Some(BigDecimal(1)), Some(BigDecimal(100)))))
      assert(
        Rule.min(BigDecimal("0.5"))(BigDecimal("0.4")) == Left(FieldIssue.OutOfRange(Some(BigDecimal("0.5")), None))
      )
      assert(Rule.max(3)(4) == Left(FieldIssue.OutOfRange(None, Some(BigDecimal(3)))))
    }

    "email, phone, length and pattern" in {
      assert(Rule.email(" jana@example.com ") == Right("jana@example.com"))
      assert(Rule.email("jana@example") == Left(FieldIssue.InvalidEmail))
      assert(Rule.phone("+420 777-123 456") == Right("+420777123456"))
      assert(Rule.phone("call me") == Left(FieldIssue.InvalidPhone))
      assert(Rule.minLength(8)("short") == Left(FieldIssue.TooShort(8)))
      assert(Rule.maxLength(3)("long") == Left(FieldIssue.TooLong(3)))
      assert(Rule.pattern("[A-Z]{3}".r)("abc") == Left(FieldIssue.InvalidFormat))
    }

    "optional and orDefault let blank input through, but still check the rest" in {
      assert(Rule.email.optional(" ") == Right(None))
      assert(Rule.email.optional("a@b.cz") == Right(Some("a@b.cz")))
      assert(Rule.email.optional("nope") == Left(FieldIssue.InvalidEmail))
      assert(Rule.int.orDefault(7)("") == Right(7))
      assert(Rule.int.orDefault(7)("x") == Left(FieldIssue.NotAnInteger))
    }

    "chosen and checked" in {
      assert(Rule.chosen[Int](None) == Left(FieldIssue.Required))
      assert(Rule.chosen[Int](Some(1)) == Right(1))
      assert(Rule.checked(false) == Left(FieldIssue.Required))
    }

    "smart constructors never leak their own message" in {
      val issue = FieldIssue.App("err-even")
      val even  = Rule.int.andThen(Rule.fromEither((n: Int) => Either.cond(n % 2 == 0, n, s"$n is odd"), issue))
      assert(even("4") == Right(4))
      assert(even("3") == Left(issue))
      assert(Rule.fromValidation((_: String) => Validation.fail("raw English"), issue)("x") == Left(issue))
    }
  }

  "KitLabels" - {
    "spell every built-in issue in both languages" in {
      val issues = List(
        FieldIssue.Required,
        FieldIssue.InvalidEmail,
        FieldIssue.InvalidPhone,
        FieldIssue.NotANumber,
        FieldIssue.NotAnInteger,
        FieldIssue.TooShort(3),
        FieldIssue.TooLong(5),
        FieldIssue.OutOfRange(Some(BigDecimal(1)), Some(BigDecimal(2))),
        FieldIssue.InvalidFormat
      )
      issues.foreach { issue =>
        assert(KitLabels.en.issue(issue).nonEmpty)
        assert(KitLabels.en.issue(issue) != KitLabels.cs.issue(issue))
      }
      assert(KitLabels.en.issue(FieldIssue.OutOfRange(Some(BigDecimal("0.50")), None)) == "Enter 0.5 or more")
      assert(KitLabels.cs.issue(FieldIssue.OutOfRange(None, Some(BigDecimal("100.5")))) == "Zadejte 100,5 nebo méně")
      assert(KitLabels.cs.issue(FieldIssue.TooShort(8)) == "Zadejte alespoň 8 znaků")
    }
  }
