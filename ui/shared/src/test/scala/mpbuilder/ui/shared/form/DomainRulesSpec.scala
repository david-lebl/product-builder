package mpbuilder.ui.shared.form

import mpbuilder.shared.*
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.form.{FieldIssue, Rule}
import mpbuilder.ui.shared.i18n.Languages
import zio.*

object DomainRulesSpec extends ZSpec:

  "DomainRules" - {
    "produce the domain value the smart constructor makes of the input" in {
      assert(DomainRules.email(" Jana@Example.com ").map(_.value) == Right("jana@example.com"))
      assert(DomainRules.ico("270 74 358").map(_.value) == Right("27074358"))
      assert(DomainRules.dic("cz 27074358") == Right("CZ27074358"))
      assert(DomainRules.positiveMm("210,5").map(_.value) == Right(BigDecimal("210.5")))
      assert(DomainRules.quantity()("1 000").map(_.value) == Right(1000))
      assert(DomainRules.money("1 250,50").map(_.value) == Right(BigDecimal("1250.50")))
      assert(DomainRules.percentage("12.5").map(_.value) == Right(BigDecimal("12.5")))
    }

    "ask for a value when the input is blank" in {
      val rules: List[Rule[String, Any]] = List(
        DomainRules.nonEmpty,
        DomainRules.email,
        DomainRules.ico,
        DomainRules.dic,
        DomainRules.positiveMm,
        DomainRules.nonNegativeMm,
        DomainRules.quantity(),
        DomainRules.money,
        DomainRules.percentage
      )
      rules.foreach(rule => assert(rule(" ") == Left(FieldIssue.Required)))
    }

    "reject what the domain rejects with issues translated into both languages" in {
      val issues = List(
        DomainRules.ico("27074359"),
        DomainRules.dic("DE123"),
        DomainRules.positiveMm("0"),
        DomainRules.money("1.005"),
        DomainRules.nonNegativeMm("-1"),
        DomainRules.quantity(50)("49"),
        DomainRules.percentage("101")
      ).map(_.left.toOption)
      assert(
        issues == List(
          Some(FieldIssue.App("err-ico")),
          Some(FieldIssue.App("err-dic")),
          Some(FieldIssue.App("err-positive")),
          Some(FieldIssue.App("err-money-decimals")),
          Some(FieldIssue.OutOfRange(Some(BigDecimal(0)), None)),
          Some(FieldIssue.OutOfRange(Some(BigDecimal(50)), None)),
          Some(FieldIssue.OutOfRange(Some(BigDecimal(0)), Some(BigDecimal(100))))
        )
      )
      for i18n <- Languages.init(Language.En)
      yield issues.flatten.collect { case FieldIssue.App(key, args) =>
        val texts = List(Languages.enLocale, Languages.csLocale).map(i18n.lookup(_, key, args))
        assert(!texts.exists(_.contains("‹")))
        assert(texts.distinct.size == 2)
      }
    }
  }
