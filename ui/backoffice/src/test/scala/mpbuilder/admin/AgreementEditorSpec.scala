package mpbuilder.admin

import kyo.*
import mpbuilder.admin.i18n.AdminTranslations
import mpbuilder.admin.pricing.{AgreementForm, AgreementJson}
import mpbuilder.admin.pricing.AgreementForm.{Mode, RateKind, Section, TargetKind}
import mpbuilder.admin.state.{AdminRoute, BackofficeState}
import mpbuilder.admin.views.AgreementEditorView
import mpbuilder.pricing.*
import mpbuilder.pricing.sample.SampleAgreements
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.ui.kit.form.{FieldIssue, FormInvalid}
import mpbuilder.ui.kit.i18n.AppI18n
import kyo.test.*

class AgreementEditorSpec extends Test[Any]:

  private def withForm[A](
      f: (BackofficeState, AgreementForm) => A < (Abort[Any] & Async & Scope)
  ): A < (Abort[Any] & Async & Scope) =
    for
      rt    <- SampleShowcaseRuntime.make()
      i18n  <- AdminTranslations.init(Language.En)
      state <- BackofficeState.init(rt.backoffice, i18n, AdminRoute.Pricing)(
        TestFiles.staff(rt.backoffice),
        TestFiles.links
      )
      _ <- I18n.let(i18n.handle)(
        state.login(EmailAddress.unsafe("admin@printshop.cz"), NonEmptyString.unsafe("staff1234"))
      )
      form <- AgreementForm.init(state, "agr")
      res  <- f(state, form)
    yield res

  private def renderHtml(ui: UI, i18n: AppI18n[Language]): String < Async =
    I18n.let(i18n.handle)(UI.runRender(ui).take(1).run.map(_.headMaybe.getOrElse("")))

  private def editor(
      state: BackofficeState,
      form: AgreementForm,
      original: Option[CustomerPriceAgreement],
      lang: Language
  ): UI = AgreementEditorView.render(state, form, original, lang, Kyo.unit, Kyo.unit)

  /** Submits and says whether it was saved. */
  private def submit(
      state: BackofficeState,
      form: AgreementForm,
      original: Option[CustomerPriceAgreement]
  ): Boolean < Async =
    for
      saved <- AtomicBoolean.init(false)
      _     <- I18n.let(state.i18n.handle)(form.submit(original)(saved.set(true)))
      _     <- state.loaders.settled
      done  <- saved.get
    yield done

  private def addDiscount(form: AgreementForm, s: Section, item: Option[String], percent: String): Unit < Async =
    for
      _   <- form.addDiscount(s)
      row <- form.discounts(s).get.map(_.last)
      _   <- row.item.edit(item)
      _   <- row.percent.edit(percent)
    yield ()

  private def addRate(form: AgreementForm, item: Option[String], kind: RateKind, amount: String): Unit < Async =
    for
      _   <- form.addRate
      row <- form.rates.get.map(_.last)
      _   <- row.item.edit(item)
      _   <- row.kind.edit(kind)
      _   <- row.amount.edit(amount)
    yield ()

  "B2B agreement editor" - {
    "every sample agreement round-trips through the form fields" in {
      withForm { (_, form) =>
        Kyo
          .foreach(SampleAgreements.all)(a =>
            form.load(a).andThen(Abort.run[FormInvalid](form.agreement)).map(r => r == Result.succeed(a))
          )
          .map(same => assert(same.nonEmpty && same.forall(identity)))
      }
    }

    "the fields build category, material, finish discounts and fixed rates" in {
      withForm { (_, form) =>
        for
          _ <- form.targetKind.edit(TargetKind.Customer)
          _ <- form.customer.edit(Some(CustomerId.unsafe("cust-mega-corp")))
          _ <- form.currency.edit(Currency.USD)
          _ <- form.globalDiscount.edit("7,5")
          _ <- form.minimumOrder.edit("250")
          _ <- addDiscount(form, Section.Category, Some("business-cards"), "20")
          _ <- addDiscount(form, Section.Material, Some("mat-coated-300"), "12.5")
          _ <- addDiscount(form, Section.Finish, Some("fin-matte-lam"), "30")
          _ <- addRate(form, Some("mat-vinyl"), RateKind.PerSqMeter, "4.20")
          a <- Abort.run[FormInvalid](form.agreement)
        yield assert(
          a == Result.succeed(
            CustomerPriceAgreement(
              target = AgreementTarget.SpecificCustomer(CustomerId.unsafe("cust-mega-corp")),
              currency = Currency.USD,
              globalDiscount = Some(Percentage.unsafe(BigDecimal("7.5"))),
              minimumOrderOverride = Some(Money(250)),
              categoryDiscounts = Map(CategoryId.unsafe("business-cards") -> Percentage.unsafe(BigDecimal(20))),
              materialDiscounts = Map(MaterialId.unsafe("mat-coated-300") -> Percentage.unsafe(BigDecimal("12.5"))),
              finishDiscounts = Map(FinishId.unsafe("fin-matte-lam") -> Percentage.unsafe(BigDecimal(30))),
              fixedMaterialRates = Map(MaterialId.unsafe("mat-vinyl") -> RateModel.PerSqMeter(Money("4.20")))
            )
          )
        )
      }
    }

    "a submit marks every problem at once, each at its field" in {
      withForm { (state, form) =>
        for
          before <- state.agreements.get
          _      <- form.targetKind.edit(TargetKind.Customer)
          _      <- form.globalDiscount.edit("120")
          _      <- form.minimumOrder.edit("abc")
          _      <- addDiscount(form, Section.Category, Some("flyers"), "10")
          _      <- addDiscount(form, Section.Category, Some("flyers"), "5")
          _      <- addDiscount(form, Section.Category, None, "3")
          _      <- addDiscount(form, Section.Material, Some("mat-a"), "")
          _      <- addRate(form, Some("mat-a"), RateKind.PerSheet, "-1")
          saved  <- submit(state, form, None)
          after  <- state.agreements.get
          who    <- form.customer.issue.current
          global <- form.globalDiscount.issue.current
          min    <- form.minimumOrder.issue.current
          cats   <- form.discounts(Section.Category).get
          items  <- Kyo.foreach(cats)(_.item.issue.current)
          pcts   <- Kyo.foreach(cats)(_.percent.issue.current)
          mats   <- form.discounts(Section.Material).get
          blank  <- mats.head.percent.issue.current
          rates  <- form.rates.get
          amount <- rates.head.amount.issue.current
          html   <- renderHtml(editor(state, form, None, Language.En), state.i18n)
          // The repeated item is accepted again once it is another one
          _     <- cats(1).item.edit(Some("booklets"))
          fixed <- cats(1).item.issue.current
        yield
          assert(!saved && after == before)
          assert(who.contains(FieldIssue.Required))
          assert(global.contains(FieldIssue.OutOfRange(Some(BigDecimal(0)), Some(BigDecimal(100)))))
          assert(min.contains(FieldIssue.NotANumber))
          assert(
            items.toList == List(None, Some(FieldIssue.App("adm-agr-repeated")), Some(FieldIssue.Required))
          )
          assert(pcts.forall(_.isEmpty))
          assert(blank.contains(FieldIssue.Required))
          assert(amount.exists { case FieldIssue.OutOfRange(_, _) => true; case _ => false })
          assert(html.split("aria-invalid=\"true\"", -1).length == 8)
          assert(html.contains("This item is listed more than once.") && !html.contains("‹"))
          assert(fixed.isEmpty)
      }
    }

    "a repeated item alone stops the submit" in {
      withForm { (state, form) =>
        for
          before <- state.agreements.get
          _      <- form.currency.edit(Currency.GBP)
          _      <- addRate(form, Some("mat-a"), RateKind.PerSheet, "1")
          _      <- addRate(form, Some("mat-a"), RateKind.PerUnit, "2")
          saved  <- submit(state, form, None)
          after  <- state.agreements.get
        yield assert(!saved && after == before)
      }
    }

    "advanced rate models are preserved by the form" in {
      val tiered = RateModel.TieredArea(NonEmptyChunk(AreaTier(SquareMeters.unsafe(BigDecimal(0)), Money(10))))
      val a      = CustomerPriceAgreement(
        target = AgreementTarget.TierDefault(CustomerTier.Silver),
        currency = Currency.CZK,
        fixedMaterialRates = Map(MaterialId.unsafe("mat-vinyl") -> tiered)
      )
      withForm { (_, form) =>
        for
          _    <- form.load(a)
          rate <- form.rates.get.map(_.head)
          back <- Abort.run[FormInvalid](form.agreement)
        yield
          assert(rate.special.contains(tiered))
          assert(back == Result.succeed(a))
      }
    }

    "JSON mode round-trips every sample agreement and validates values" in {
      assert(SampleAgreements.all.forall(a => AgreementJson.decode(AgreementJson.encode(a)) == Right(a)))
      val pretty = AgreementJson.encode(SampleAgreements.all.find(_.customVolumeCurves.isDefined).get)
      assert(pretty.contains("\n  \"globalDiscount\": \"15\""))
      val badPct = pretty.replaceFirst("\"globalDiscount\": \"15\"", "\"globalDiscount\": \"140\"")
      assert(badPct != pretty)
      assert(AgreementJson.decode(badPct).isLeft)
      assert(AgreementJson.decode("{ not json").isLeft)
      assert(AgreementJson.decode("").isLeft)
    }

    "a second agreement for the same target, or one for nobody, is refused at the target" in {
      withForm { (state, form) =>
        for
          existing <- state.agreements.get.map(_.head)
          _        <- form.load(existing)
          again    <- submit(state, form, None)
          field = existing.target match
            case AgreementTarget.TierDefault(_)      => form.tier
            case AgreementTarget.SpecificCustomer(_) => form.customer
          taken <- field.issue.current
          _     <- form.loadJson(existing.copy(target = AgreementTarget.SpecificCustomer(CustomerId.unsafe("nobody"))))
          sent  <- submit(state, form, None)
          json  <- form.json.issue.current
        yield
          assert(!again && taken.contains(FieldIssue.App("adm-agr-exists")))
          assert(!sent && json.contains(FieldIssue.App("adm-agr-unknown-customer")))
      }
    }

    "a new agreement is for the customer the page is about until another one is chosen" in {
      withForm { (state, _) =>
        for
          focus <- Signal.initRef(Option(CustomerId.unsafe("cust-mega-corp")))
          form  <- AgreementForm.init(state, "agr-new", suggested = focus)
          _     <- form.targetKind.edit(TargetKind.Customer)
          a     <- form.agreement
          _     <- form.customer.edit(Some(CustomerId.unsafe("cust-local-print")))
          b     <- form.agreement
        yield
          assert(a.target == AgreementTarget.SpecificCustomer(CustomerId.unsafe("cust-mega-corp")))
          assert(b.target == AgreementTarget.SpecificCustomer(CustomerId.unsafe("cust-local-print")))
      }
    }

    "editor renders form and JSON modes in EN & CS and saves a re-targeted agreement" in {
      withForm { (state, form) =>
        val i18n = state.i18n
        for
          agrs    <- state.agreements.get
          custs   <- state.customers.get
          catalog <- state.catalog.get.map(_.get)
          original = agrs.find(_.customVolumeCurves.isDefined).get
          _      <- form.load(original)
          formEn <- renderHtml(editor(state, form, Some(original), Language.En), i18n)
          _      <- i18n.setLanguage(Language.Cs)
          formCs <- renderHtml(editor(state, form, Some(original), Language.Cs), i18n)
          _      <- i18n.setLanguage(Language.En)
          _      <- I18n.let(i18n.handle)(form.switchTo(Mode.Json))
          _      <- state.loaders.settled
          mode   <- form.mode.get
          json   <- form.json.raw.get
          jsonEn <- renderHtml(editor(state, form, Some(original), Language.En), i18n)
          // Invalid JSON keeps the mode and says why
          _      <- form.json.edit("{ not json")
          _      <- I18n.let(i18n.handle)(form.switchTo(Mode.Fields))
          _      <- state.loaders.settled
          stays  <- form.mode.get
          broken <- renderHtml(editor(state, form, Some(original), Language.En), i18n)
          _      <- form.json.edit(json)
          _      <- I18n.let(i18n.handle)(form.switchTo(Mode.Fields))
          _      <- state.loaders.settled
          fields <- form.mode.get
          // Re-target to the GBP currency through the form and save: the old agreement is replaced
          _     <- form.currency.edit(Currency.GBP)
          _     <- form.globalDiscount.edit("22")
          ok    <- submit(state, form, Some(original))
          after <- state.agreements.get
        yield
          assert(formEn.contains("Product category discounts"))
          assert(formEn.contains("Fixed material rates"))
          assert(formEn.contains("Custom volume curves"))
          // Every select shows the agreement's value as `selected` (no snap-back to option 1)
          def selected(text: String) = formEn.contains(s"selected>$text</option>")
          val customerId             = original.target.asInstanceOf[AgreementTarget.SpecificCustomer].customerId
          val customer               = custs.find(_.id == customerId).flatMap(_.company).get.legalName.value
          assert(selected("Specific customer") && !selected("Customer tier"))
          assert(selected(s"$customer (${customerId.value})"))
          assert(selected(original.currency.toString))
          original.categoryDiscounts.keys.foreach(k =>
            assert(selected(s"${catalog.categories(k).name(Language.En)} · ${k.value}"))
          )
          original.fixedMaterialRates.keys.foreach(k =>
            assert(selected(s"${catalog.materials(k).name(Language.En)} · ${k.value}"))
          )
          assert(formCs.contains("Slevy na kategorie produktů") && formCs.contains("Konkrétní zákazník"))
          assert(mode == Mode.Json && json == AgreementJson.encode(original))
          assert(jsonEn.contains("<textarea"))
          assert(stays == Mode.Json && broken.contains("The JSON is not valid"))
          assert(fields == Mode.Fields)
          assert(Seq(formEn, formCs, jsonEn, broken).forall(!_.contains("‹")))
          assert(ok)
          assert(!after.exists(a => a.target == original.target && a.currency == original.currency))
          assert(
            after.exists(a =>
              a.target == original.target && a.currency == Currency.GBP && a.globalDiscount.exists(_.value == 22)
            )
          )
        end for
      }
    }
  }
