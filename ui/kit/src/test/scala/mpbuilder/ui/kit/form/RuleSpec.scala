package mpbuilder.ui.kit.form

import kyo.*
import kyo.test.*

class RuleSpec extends Test[Any]:

  private def issueOf(r: Result[FieldIssue, Any]): Option[FieldIssue] = r.failure.toOption

  "Rule" - {
    "text rules trim the value" in {
      assert(Rule.required("  Jana ") == Result.succeed("Jana"))
      assert(issueOf(Rule.required("  ")) == Some(FieldIssue.Required))
      assert(Rule.optional(Rule.email)("  ") == Result.succeed(None))
      assert(issueOf(Rule.optional(Rule.email)("jan")) == Some(FieldIssue.InvalidEmail))
    }

    "e-mail and phone" in {
      List("jan@example.com", "a.b+c@sub.example.cz").foreach(e => assert(Rule.email(e) == Result.succeed(e)))
      List("jan", "jan@example", "jan@@example.com", "jan @example.com", "jan@example.")
        .foreach(e => assert(issueOf(Rule.email(e)) == Some(FieldIssue.InvalidEmail)))
      assert(Rule.phone("+420 601 234 567") == Result.succeed("+420 601 234 567"))
      List("601", "601 234 abc", "+420+601234567").foreach(p =>
        assert(issueOf(Rule.phone(p)) == Some(FieldIssue.InvalidPhone))
      )
    }

    "numbers accept a comma, a dot and digit groups" in {
      val price = Rule.decimal(min = Some(BigDecimal(0)), max = Some(BigDecimal(2000)))
      List("1250.50", "1250,50", "1 250,50", "1\u00a0250,50").foreach(n =>
        assert(price(n) == Result.succeed(BigDecimal("1250.50")))
      )
      assert(issueOf(price("12a")) == Some(FieldIssue.NotANumber))
      assert(issueOf(price("1.2.3")) == Some(FieldIssue.NotANumber))
      assert(issueOf(price("-1")) == Some(FieldIssue.OutOfRange(Some(BigDecimal(0)), Some(BigDecimal(2000)))))
      assert(Rule.int()("12,0") == Result.succeed(12))
      assert(issueOf(Rule.int()("12,5")) == Some(FieldIssue.NotAWholeNumber))
      assert(issueOf(Rule.int()("99999999999")) == Some(FieldIssue.NotAWholeNumber))
    }

    "dates are real days within the limits" in {
      val day  = java.time.LocalDate.of(2026, 12, 10)
      val rule = Rule.date(min = Some(day), max = Some(day.plusDays(5)))
      assert(rule("2026-12-10") == Result.succeed(day))
      assert(issueOf(rule("2026-12-09")) == Some(FieldIssue.TooEarly(day)))
      assert(issueOf(rule("2026-12-16")) == Some(FieldIssue.TooLate(day.plusDays(5))))
      List("10.12.2026", "2026-02-30").foreach(d => assert(issueOf(rule(d)) == Some(FieldIssue.InvalidDate)))
      assert(issueOf(rule("")) == Some(FieldIssue.Required))
    }

    "to stops at the first issue" in {
      val rule = Rule.required.to(Rule.minLength(3)).to(Rule.maxLength(5))
      assert(issueOf(rule("")) == Some(FieldIssue.Required))
      assert(issueOf(rule("ab")) == Some(FieldIssue.TooShort(3)))
      assert(issueOf(rule("abcdef")) == Some(FieldIssue.TooLong(5)))
      assert(rule(" abcd ") == Result.succeed("abcd"))
    }
  }
