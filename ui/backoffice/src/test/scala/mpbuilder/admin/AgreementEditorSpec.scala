package mpbuilder.admin

import mpbuilder.admin.TestPages.*
import mpbuilder.admin.i18n.AdminTranslations
import mpbuilder.admin.state.{AdminRoute, BackofficeState}
import mpbuilder.admin.views.pricing.{AgreementEditor, AgreementForm, AgreementJson}
import mpbuilder.admin.views.pricing.AgreementForm.{RateKind, Section, TargetKind}
import mpbuilder.pricing.*
import mpbuilder.pricing.sample.SampleAgreements
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.form.FieldIssue
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.testkit.Dom
import zio.*

object AgreementEditorSpec extends ZSpec:

  private def loaded(agreement: CustomerPriceAgreement): UIO[AgreementForm] =
    val form = AgreementForm("agreement")
    form.load(agreement).as(form)

  private def discount(form: AgreementForm, section: Section, item: Option[String], percent: String): UIO[Unit] =
    form.addDiscount(section) *>
      form.discounts(section).get.map(_.last).flatMap(row => row.item.set(item) *> row.percent.set(percent))

  private def rate(form: AgreementForm, material: String, kind: RateKind, amount: String): UIO[Unit] =
    form.addRate *> form.rates.get
      .map(_.last)
      .flatMap(row => row.material.set(Some(material)) *> row.kind.set(kind) *> row.amount.set(amount))

  /** An editor of the sample agreement with custom volume curves. */
  private def withEditor[A](
      f: (BackofficeState, CustomerPriceAgreement, AgreementEditor, Ref[Boolean]) => ZIO[Scope, Any, A]
  ): ZIO[Scope, Any, A] =
    for
      rt <- SampleShowcaseRuntime.make()
      client = rt.backoffice
      i18n <- AdminTranslations.init(Language.En)
      bo   <- BackofficeState.init(client, i18n, AdminRoute.Pricing)(TestFiles.staff(client), TestFiles.links)
      _    <- bo.login(EmailAddress.unsafe("admin@printshop.cz"), NonEmptyString.unsafe("staff1234"))
      agrs <- bo.agreements.get
      original = agrs.find(_.customVolumeCurves.isDefined).get
      done   <- Ref.make(false)
      editor <- ZIO.succeed(AgreementEditor(bo, "agreement-edit", original, Some(original), done.set(true)))
      result <- f(bo, original, editor, done)
    yield result

  "B2B agreement editor" - {
    "every sample agreement round-trips through the form" in {
      for results <- ZIO.foreach(SampleAgreements.all)(loaded(_).map(_.result))
      yield assert(results == SampleAgreements.all.map(Right(_)))
    }

    "the form builds category, material, finish discounts and fixed rates" in {
      val form = AgreementForm("agreement")
      for
        _ <- form.targetKind.set(TargetKind.Customer)
        _ <- form.customer.set(Some(CustomerId.unsafe("cust-mega-corp")))
        _ <- form.currency.set(Currency.USD)
        _ <- form.globalDiscount.set("7,5")
        _ <- form.minimumOrder.set("250")
        _ <- discount(form, Section.Category, Some("business-cards"), "20")
        _ <- discount(form, Section.Material, Some("mat-coated-300"), "12.5")
        _ <- discount(form, Section.Finish, Some("fin-matte-lam"), "30")
        _ <- rate(form, "mat-vinyl", RateKind.PerSqMeter, "4.20")
      yield
        assert(form.result.isRight)
        val a = form.result.toOption.get
        assert(a.target == AgreementTarget.SpecificCustomer(CustomerId.unsafe("cust-mega-corp")))
        assert(a.currency == Currency.USD)
        assert(a.globalDiscount.map(_.value).contains(BigDecimal("7.5")))
        assert(a.minimumOrderOverride.map(_.value).contains(BigDecimal(250)))
        assert(a.categoryDiscounts == Map(CategoryId.unsafe("business-cards") -> Percentage.unsafe(BigDecimal(20))))
        assert(a.materialDiscounts == Map(MaterialId.unsafe("mat-coated-300") -> Percentage.unsafe(BigDecimal("12.5"))))
        assert(a.finishDiscounts == Map(FinishId.unsafe("fin-matte-lam") -> Percentage.unsafe(BigDecimal(30))))
        assert(a.fixedMaterialRates == Map(MaterialId.unsafe("mat-vinyl") -> RateModel.PerSqMeter(Money("4.20"))))
    }

    "every problem is reported at once, at its field" in {
      val form = AgreementForm("agreement")
      for
        _ <- form.targetKind.set(TargetKind.Customer)
        _ <- form.globalDiscount.set("120")
        _ <- form.minimumOrder.set("abc")
        _ <- discount(form, Section.Category, Some("flyers"), "10")
        _ <- discount(form, Section.Category, Some("flyers"), "5")
        _ <- discount(form, Section.Category, None, "3")
        _ <- rate(form, "mat-a", RateKind.PerSheet, "-1")
      yield
        val found = issues(form.fields)
        assert(found("agreement-customer") == FieldIssue.Required)
        assert(found("agreement-global-discount") == FieldIssue.OutOfRange(Some(BigDecimal(0)), Some(BigDecimal(100))))
        assert(found("agreement-minimum-order") == FieldIssue.NotANumber)
        assert(found("agreement-category-2-item") == FieldIssue.App("err-agr-duplicate"))
        assert(found("agreement-category-3-item") == FieldIssue.Required)
        assert(found.contains("agreement-rate-1-amount"))
        assert(found.size == 6, found)
        assert(form.result.isLeft)
    }

    "advanced rate models are preserved by the form" in {
      val tiered = RateModel.TieredArea(NonEmptyChunk(AreaTier(SquareMeters.unsafe(BigDecimal(0)), Money(10))))
      val a      = CustomerPriceAgreement(
        target = AgreementTarget.TierDefault(CustomerTier.Silver),
        currency = Currency.CZK,
        fixedMaterialRates = Map(MaterialId.unsafe("mat-vinyl") -> tiered)
      )
      for form <- loaded(a)
      yield
        assert(form.rates.now().head.advanced.contains(tiered))
        assert(form.result == Right(a))
    }

    "JSON round-trips every sample agreement and validates values" in {
      assert(SampleAgreements.all.forall(a => AgreementJson.decode(AgreementJson.encode(a)) == Right(a)))
      val pretty = AgreementJson.encode(SampleAgreements.all.find(_.customVolumeCurves.isDefined).get)
      assert(pretty.contains("\n  \"globalDiscount\": \"15\""))
      val badPct = pretty.replaceFirst("\"globalDiscount\": \"15\"", "\"globalDiscount\": \"140\"")
      assert(badPct != pretty)
      assert(AgreementJson.decode(badPct).isLeft)
      assert(AgreementJson.decode("{ not json").isLeft)
      assert(AgreementJson.decode("").isLeft)
    }

    "renders form and JSON modes in EN & CS and saves a re-targeted agreement" in {
      withEditor { (bo, original, editor, done) =>
        for
          page <- Dom.mount(editor.ui)
          catalog  = bo.catalog.now().get
          customer = original.target.asInstanceOf[AgreementTarget.SpecificCustomer].customerId
          formEn   = page.html
          target   = page.selectedText("#agreement-edit-target")
          who      = page.selectedText("#agreement-edit-customer")
          money    = page.selectedText("#agreement-edit-currency")
          items    = page.all("select").map(s => page.selectedText(s"#${s.id}"))
          _ <- bo.setLanguage(Language.Cs)
          formCs = page.html
          _ <- bo.setLanguage(Language.En)
          _ <- editor.switchTo(AgreementEditor.Mode.Json)
          jsonEn = page.html
          json   = editor.json.raw.now()
          // Re-target to the GBP currency through the form and save: the old agreement is replaced
          _     <- editor.switchTo(AgreementEditor.Mode.Form)
          _     <- editor.fields.currency.set(Currency.GBP)
          _     <- page.fill("#agreement-edit-global-discount", "22")
          _     <- page.click("button[type=submit]")
          after <- bo.agreements.get
          ok    <- done.get
        yield
          assert(formEn.contains("Product category discounts"))
          assert(formEn.contains("Fixed material rates"))
          assert(formEn.contains("Custom volume curves"))
          // Every select shows the agreement's value
          assert(target == "Customer" || target.contains("customer"), target)
          assert(who.contains(customer.value))
          assert(money == original.currency.toString)
          original.categoryDiscounts.keys.foreach(k => assert(items.exists(_.endsWith(s"· ${k.value}")), items))
          original.fixedMaterialRates.keys.foreach(k => assert(items.exists(_.endsWith(s"· ${k.value}")), items))
          assert(catalog.categories.nonEmpty)
          assert(formCs.contains("Slevy na kategorie produktů"))
          assert(jsonEn.contains("<textarea"))
          assert(json == AgreementJson.encode(original))
          assert(!formEn.contains("‹") && !formCs.contains("‹") && !jsonEn.contains("‹"))
          assert(ok)
          assert(!after.exists(a => a.target == original.target && a.currency == original.currency))
          assert(
            after.exists(a =>
              a.target == original.target && a.currency == Currency.GBP && a.globalDiscount.exists(_.value == 22)
            )
          )
      }
    }

    "stays in the JSON mode while the text is not an agreement, and refuses to overwrite another agreement" in {
      withEditor { (bo, original, editor, done) =>
        val other = bo.agreements.now().find(AgreementForm.keyOf(_) != AgreementForm.keyOf(original)).get
        for
          page   <- Dom.mount(editor.ui)
          _      <- editor.switchTo(AgreementEditor.Mode.Json)
          _      <- page.fill("#agreement-edit-json", "{ not json")
          _      <- editor.switchTo(AgreementEditor.Mode.Form)
          mode   <- editor.mode.get
          issue  <- Dom.current(editor.json.visibleIssue)
          _      <- editor.json.set(AgreementJson.encode(other))
          _      <- editor.save
          clash  <- Dom.current(editor.form.issue)
          after  <- bo.agreements.get
          closed <- done.get
        yield
          assert(mode == AgreementEditor.Mode.Json)
          assert(issue.exists { case FieldIssue.App("err-agr-json", _) => true; case _ => false })
          assert(clash.contains(FieldIssue.App("err-agr-exists")))
          assert(after.contains(original) && after.contains(other))
          assert(!closed)
      }
    }

    "typing keeps the row's input while rows come and go" in {
      withEditor { (_, _, editor, _) =>
        for
          page <- Dom.mount(editor.ui)
          _    <- editor.fields.addDiscount(Section.Finish)
          _    <- editor.fields.addDiscount(Section.Finish)
          rows <- editor.fields.discounts(Section.Finish).get
          last  = rows.last
          input = page.get(s"#${last.percent.id}")
          _ <- page.fill(s"#${last.percent.id}", "12")
          _ <- editor.fields.removeDiscount(rows.head)
          _ <- editor.fields.currency.set(Currency.USD)
          _ <- page.fill(s"#${last.percent.id}", "12,5")
        yield
          assert(page.get(s"#${last.percent.id}") eq input)
          assert(last.percent.result.map(_.value) == Right(BigDecimal("12.5")))
      }
    }
  }
