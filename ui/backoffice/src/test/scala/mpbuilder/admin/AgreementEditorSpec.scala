package mpbuilder.admin

import zio.*
import com.raquo.laminar.api.L.Signal
import mpbuilder.admin.i18n.AdminTranslations
import mpbuilder.admin.pricing.{AgreementForm, AgreementJson}
import mpbuilder.admin.pricing.AgreementForm.{Mode, RateKind, Section, TargetKind}
import mpbuilder.admin.state.{AdminRoute, BackofficeState}
import mpbuilder.admin.views.AgreementEditor
import mpbuilder.pricing.*
import mpbuilder.pricing.sample.SampleAgreements
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.shared.Effects.*
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.FieldIssue
import mpbuilder.ui.kit.reactive.*

object AgreementEditorSpec extends ZSpec:

  private def withForm[A](f: (BackofficeState, AgreementForm) => ZIO[Scope, Any, A]): ZIO[Scope, Any, A] =
    for
      rt    <- SampleShowcaseRuntime.make()
      i18n  <- AdminTranslations.init(Language.En)
      state <- BackofficeState
        .init(rt.backoffice, i18n, AdminRoute.Pricing)(TestFiles.staff(rt.backoffice), TestFiles.links)
      _   <- state.login(EmailAddress.unsafe("admin@printshop.cz"), NonEmptyString.unsafe("staff1234"))
      res <- f(state, AgreementForm(state, "agr"))
    yield res

  private def editor(state: BackofficeState, form: AgreementForm, original: Option[CustomerPriceAgreement]): UI =
    AgreementEditor(state, form, ZIO.succeed(original), state.i18n.t("adm-pri-agr-save"), ZIO.unit).ui

  /** Submits and says whether it was saved. */
  private def submit(form: AgreementForm, original: Option[CustomerPriceAgreement]): UIO[Boolean] =
    for
      saved <- Ref.make(false)
      _     <- form.submit(original)(saved.set(true))
      done  <- saved.get
    yield done

  private def addDiscount(form: AgreementForm, s: Section, item: Option[String], percent: String): UIO[Unit] =
    form.addDiscount(s) *> form.discounts(s).get.map(_.last).flatMap { row =>
      ZIO.succeed {
        row.item.edit(item)
        row.percent.edit(percent)
      }
    }

  private def addRate(form: AgreementForm, item: Option[String], kind: RateKind, amount: String): UIO[Unit] =
    form.addRate *> form.rates.get.map(_.last).flatMap { row =>
      ZIO.succeed {
        row.item.edit(item)
        row.kind.edit(kind)
        row.amount.edit(amount)
      }
    }

  "B2B agreement editor" - {
    "every sample agreement round-trips through the form fields" in {
      withForm { (_, form) =>
        ZIO
          .foreach(SampleAgreements.all.toList)(a => (form.load(a) *> form.agreement.either).map(_ == Right(a)))
          .map(same => assert(same.nonEmpty && same.forall(identity)))
      }
    }

    "the fields build category, material, finish discounts and fixed rates" in {
      withForm { (_, form) =>
        for
          _ <- ZIO.succeed {
            form.targetKind.edit(TargetKind.Customer)
            form.customer.edit(Some(CustomerId.unsafe("cust-mega-corp")))
            form.currency.edit(Currency.USD)
            form.globalDiscount.edit("7,5")
            form.minimumOrder.edit("250")
          }
          _ <- addDiscount(form, Section.Category, Some("business-cards"), "20")
          _ <- addDiscount(form, Section.Material, Some("mat-coated-300"), "12.5")
          _ <- addDiscount(form, Section.Finish, Some("fin-matte-lam"), "30")
          _ <- addRate(form, Some("mat-vinyl"), RateKind.PerSqMeter, "4.20")
          a <- form.agreement.either
        yield assert(
          a == Right(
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
          _      <- ZIO.succeed {
            form.targetKind.edit(TargetKind.Customer)
            form.globalDiscount.edit("120")
            form.minimumOrder.edit("abc")
          }
          _      <- addDiscount(form, Section.Category, Some("flyers"), "10")
          _      <- addDiscount(form, Section.Category, Some("flyers"), "5")
          _      <- addDiscount(form, Section.Category, None, "3")
          _      <- addDiscount(form, Section.Material, Some("mat-a"), "")
          _      <- addRate(form, Some("mat-a"), RateKind.PerSheet, "-1")
          saved  <- submit(form, None)
          after  <- state.agreements.get
          who    <- form.customer.issue.current
          global <- form.globalDiscount.issue.current
          min    <- form.minimumOrder.issue.current
          cats   <- form.discounts(Section.Category).get
          items  <- ZIO.foreach(cats)(_.item.issue.current)
          pcts   <- ZIO.foreach(cats)(_.percent.issue.current)
          mats   <- form.discounts(Section.Material).get
          blank  <- mats.head.percent.issue.current
          rates  <- form.rates.get
          amount <- rates.head.amount.issue.current
          html   <- HtmlSnapshot.html(editor(state, form, None))
          // The repeated item is accepted again once it is another one
          _     <- ZIO.succeed(cats(1).item.edit(Some("booklets")))
          fixed <- cats(1).item.issue.current
        yield
          assert(!saved && after == before)
          assert(who.contains(FieldIssue.Required))
          assert(global.contains(FieldIssue.OutOfRange(Some(BigDecimal(0)), Some(BigDecimal(100)))))
          assert(min.contains(FieldIssue.NotANumber))
          assert(items.toList == List(None, Some(FieldIssue.App("adm-agr-repeated")), Some(FieldIssue.Required)))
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
          _      <- ZIO.succeed(form.currency.edit(Currency.GBP))
          _      <- addRate(form, Some("mat-a"), RateKind.PerSheet, "1")
          _      <- addRate(form, Some("mat-a"), RateKind.PerUnit, "2")
          saved  <- submit(form, None)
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
          back <- form.agreement.either
        yield
          assert(rate.special.contains(tiered))
          assert(back == Right(a))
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
          again    <- submit(form, None)
          field = existing.target match
            case AgreementTarget.TierDefault(_)      => form.tier
            case AgreementTarget.SpecificCustomer(_) => form.customer
          taken <- field.issue.current
          _     <- form.loadJson(existing.copy(target = AgreementTarget.SpecificCustomer(CustomerId.unsafe("nobody"))))
          sent  <- submit(form, None)
          json  <- form.json.issue.current
        yield
          assert(!again && taken.contains(FieldIssue.App("adm-agr-exists")))
          assert(!sent && json.contains(FieldIssue.App("adm-agr-unknown-customer")))
      }
    }

    "a new agreement is for the customer the page is about until another one is chosen" in {
      withForm { (state, _) =>
        val form =
          AgreementForm(state, "agr-new", suggested = Signal.fromValue(Some(CustomerId.unsafe("cust-mega-corp"))))
        for
          _ <- ZIO.succeed(form.targetKind.edit(TargetKind.Customer))
          a <- form.agreement
          _ <- ZIO.succeed(form.customer.edit(Some(CustomerId.unsafe("cust-local-print"))))
          b <- form.agreement
        yield
          assert(a.target == AgreementTarget.SpecificCustomer(CustomerId.unsafe("cust-mega-corp")))
          assert(b.target == AgreementTarget.SpecificCustomer(CustomerId.unsafe("cust-local-print")))
      }
    }

    "a row keeps its inputs while other rows come and go" in {
      withForm { (state, form) =>
        import AdminDomTest.*
        for
          _     <- addDiscount(form, Section.Category, Some("flyers"), "10")
          _     <- addDiscount(form, Section.Category, Some("booklets"), "20")
          first <- form.discounts(Section.Category).get.map(_.head)
          last  <- form.discounts(Section.Category).get.map(_.last)
        yield HtmlSnapshot.mounted(editor(state, form, None)) { root =>
          val input = root.field(last.percent.id)
          root.enter(last.percent.id, "25")
          form.discounts(Section.Category).updateNow(_.filterNot(_.key == first.key))
          root.clickButton("Add material")
          assert(!root.has(s"#${first.percent.id}"))
          assert((root.field(last.percent.id) eq input) && input.value == "25" && last.percent.now() == "25")
        }
      }
    }

    "editor renders form and JSON modes in EN & CS and saves a re-targeted agreement" in {
      withForm { (state, form) =>
        for
          agrs    <- state.agreements.get
          custs   <- state.customers.get
          catalog <- state.catalog.get.map(_.get)
          original = agrs.find(_.customVolumeCurves.isDefined).get
          ui       = editor(state, form, Some(original))
          _      <- form.load(original)
          formEn <- HtmlSnapshot.html(ui)
          _      <- state.setLanguage(Language.Cs)
          formCs <- HtmlSnapshot.html(ui)
          _      <- state.setLanguage(Language.En)
          _      <- form.switchTo(Mode.Json)
          mode   <- form.mode.get
          json   <- form.json.get
          jsonEn <- HtmlSnapshot.html(ui)
          // Invalid JSON keeps the mode and says why
          _      <- ZIO.succeed(form.json.edit("{ not json"))
          _      <- form.switchTo(Mode.Fields)
          stays  <- form.mode.get
          broken <- HtmlSnapshot.html(ui)
          _      <- ZIO.succeed(form.json.edit(json))
          _      <- form.switchTo(Mode.Fields)
          fields <- form.mode.get
          // Re-target to the GBP currency through the form and save: the old agreement is replaced
          _ <- ZIO.succeed {
            form.currency.edit(Currency.GBP)
            form.globalDiscount.edit("22")
          }
          ok    <- submit(form, Some(original))
          after <- state.agreements.get
        yield
          assert(formEn.contains("Product category discounts"))
          assert(formEn.contains("Fixed material rates"))
          assert(formEn.contains("Custom volume curves"))
          def selected(text: String) = formEn.contains(s"""selected="">$text</option>""")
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
