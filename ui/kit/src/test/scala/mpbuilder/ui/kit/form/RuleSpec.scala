package mpbuilder.ui.kit.form

import mpbuilder.testkit.ZSpec

object RuleSpec extends ZSpec:
  import FieldIssue.*

  "Rule" - {
    "text rules trim and chain, the first issue wins" in {
      val code = Rule.required.to(Rule.minLength(3)).to(Rule.maxLength(5))
      assert(code("  abc ") == Right("abc"))
      assert(code("   ") == Left(Required))
      assert(code("ab") == Left(TooShort(3)))
      assert(code("abcdef") == Left(TooLong(5)))
      assert(code.or(App("bad-code"))("ab") == Left(App("bad-code")))
    }

    "optional accepts blank text, and checks any other" in {
      val rule = Rule.optional(Rule.email)
      assert(rule(" ") == Right(None))
      assert(rule("a@b.cz") == Right(Some("a@b.cz")))
      assert(rule("a@b") == Left(InvalidEmail))
      assert(Rule.chosen[Int](None) == Left(Required))
    }

    "phone keeps the typed format" in {
      assert(Rule.phone("+420 601 234 567") == Right("+420 601 234 567"))
      assert(Rule.phone("601 23") == Left(InvalidPhone))
      assert(Rule.phone("call me 601234567") == Left(InvalidPhone))
    }

    "decimal accepts a comma, a dot and digit groups" in {
      val rule = Rule.decimal(min = Some(1), max = Some(2000))
      assert(rule("1 250,50") == Right(BigDecimal("1250.50")))
      assert(rule("12,") == Right(BigDecimal(12)))
      assert(rule("0.5") == Left(OutOfRange(Some(1), Some(2000))))
      assert(rule("1,2,3") == Left(NotANumber))
      assert(rule("") == Left(Required))
    }

    "int refuses fractions" in {
      assert(Rule.int()("12") == Right(12))
      assert(Rule.int()("12,5") == Left(NotAWholeNumber))
      assert(Rule.int(min = Some(5))("4") == Left(OutOfRange(Some(5), None)))
    }
  }

  "a colour code has six hex digits, and comes out like the browser writes it" in {
    assert(Rule.hexColor(" #1A2b3C ") == Right("#1a2b3c") && Rule.hexColor("ffffff") == Right("#ffffff"))
    assert(Rule.hexColor("") == Left(FieldIssue.Required))
    assert(List("#fff", "#12345g", "##12345", "red").forall(Rule.hexColor(_) == Left(FieldIssue.InvalidColor)))
  }
