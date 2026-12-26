package mpbuilder.admin.views

import java.time.Instant
import kyo.*
import kyo.test.*
import mpbuilder.admin.TestFiles
import mpbuilder.admin.i18n.AdminTranslations
import mpbuilder.admin.state.{AdminRoute, BackofficeState}
import mpbuilder.identity.EmployeeRole
import mpbuilder.pricing.PromoBenefit
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.ui.kit.form.{FieldIssue, Form}

class SettingsAndPricingFormsSpec extends Test[Any]:

  private def withState[A](route: AdminRoute)(
      f: BackofficeState => A < (Abort[Any] & Async & Scope)
  ): A < (Abort[Any] & Async & Scope) =
    for
      rt    <- SampleShowcaseRuntime.make()
      i18n  <- AdminTranslations.init(Language.En)
      state <- BackofficeState.init(rt.backoffice, i18n)(TestFiles.staff(rt.backoffice), TestFiles.links)
      _     <- I18n.let(i18n.handle)(
        state.login(EmailAddress.unsafe("admin@printshop.cz"), NonEmptyString.unsafe("staff1234"))
      )
      _   <- I18n.let(i18n.handle)(state.navigate(route))
      res <- f(state)
    yield res

  private def submit(state: BackofficeState)(run: Unit < Async): Unit < Async =
    I18n.let(state.i18n.handle)(run).andThen(state.loaders.settled)

  private def marked(form: Form): Set[String] < Sync = form.issues.current.map(_.map(_._1).toSet)

  private def html(state: BackofficeState, ui: UI): String < Async =
    I18n.let(state.i18n.handle)(UI.runRender(ui).take(1).run.map(_.headMaybe.getOrElse("")))

  "Store settings" - {
    "a staff member needs a name and an e-mail nobody else has" in {
      withState(AdminRoute.StaffAndSettings) { state =>
        for
          staff  <- StaffForm.init(state)
          _      <- submit(state)(staff.submit)
          empty  <- marked(staff.form)
          _      <- staff.name.edit("Lukáš Novotný")
          _      <- staff.email.edit("admin@printshop.cz")
          _      <- submit(state)(staff.submit)
          used   <- staff.email.issue.current
          banner <- state.errorBanner.get
          _      <- staff.email.edit("lukas@printshop.cz")
          _      <- staff.role.edit(EmployeeRole.Prepress)
          _      <- submit(state)(staff.submit)
          all    <- state.staffMembers.get
          left   <- staff.name.raw.get
        yield
          assert(empty == Set(staff.name.id, staff.email.id))
          assert(used.contains(FieldIssue.App("adm-set-f-email-used")) && banner.isEmpty)
          assert(all.exists(s => s.employeeId.value == "emp-lukas" && s.roles == Set(EmployeeRole.Prepress)))
          assert(left.isEmpty)
      }
    }

    "a courier needs a real fee, and the English name stands for a missing Czech one" in {
      withState(AdminRoute.StaffAndSettings) { state =>
        for
          courier <- CourierForm.init(state)
          _       <- courier.fee.edit("abc")
          _       <- courier.freeOver.edit("-1")
          _       <- submit(state)(courier.submit)
          bad     <- marked(courier.form)
          _       <- courier.id.edit("courier-test")
          _       <- courier.name.en.edit("Test Courier")
          _       <- courier.fee.edit("99,50")
          _       <- courier.freeOver.edit("")
          _       <- submit(state)(courier.submit)
          saved   <- state.deliverySettings.get
        yield
          val option = saved.toList.flatMap(_.couriersByCurrency.values.flatten).find(_.id.value == "courier-test")
          assert(bad == Set(courier.id.id, courier.name.en.id, courier.fee.id, courier.freeOver.id))
          assert(option.exists(o => o.feeNet == Money("99.50") && o.freeShippingThresholdNet.isEmpty))
          assert(option.exists(_.name(Language.Cs) == "Test Courier"))
      }
    }

    "a pickup location and a bank account mark what is missing" in {
      withState(AdminRoute.StaffAndSettings) { state =>
        for
          pickup  <- PickupForm.init(state)
          _       <- submit(state)(pickup.submit)
          place   <- marked(pickup.form)
          bank    <- BankForm.init(state)
          _       <- submit(state)(bank.submit)
          account <- marked(bank.form)
          _       <- bank.currency.edit(Currency.EUR)
          _       <- bank.iban.edit("CZ6508000000192000145399")
          _       <- bank.holder.edit("PrintCraft")
          _       <- submit(state)(bank.submit)
          saved   <- state.deliverySettings.get
        yield
          assert(place == Set(pickup.id.id, pickup.name.en.id, pickup.address.id))
          assert(account == Set(bank.iban.id, bank.holder.id))
          assert(saved.flatMap(_.bankAccounts.get(Currency.EUR)).exists(_.accountHolder.value == "PrintCraft"))
      }
    }

    "forms and tabs have EN & CS texts" in {
      withState(AdminRoute.StaffAndSettings) { state =>
        for
          forms <- Kyo.collectAll(
            Seq(
              StaffForm.init(state).map(_.ui),
              PickupForm.init(state).map(_.ui),
              CourierForm.init(state).map(_.ui),
              BankForm.init(state).map(_.ui),
              PromoForm.init(state).map(_.ui(Kyo.unit)),
              MarginSimulator.init(state).map(_.ui)
            )
          )
          en <- Kyo.foreach(forms)(html(state, _))
          _  <- state.i18n.setLanguage(Language.Cs)
          cs <- Kyo.foreach(forms)(html(state, _))
        yield assert((en ++ cs).forall(h => !h.contains("‹") && !h.contains("›")))
      }
    }
  }

  "Pricing" - {
    "a promo code marks each invalid field and is valid until the end of its last day" in {
      withState(AdminRoute.Pricing) { state =>
        for
          promo <- PromoForm.init(state)
          _     <- promo.percent.edit("95")
          _     <- promo.maxUses.edit("0")
          _     <- promo.expires.edit("31.12.2026")
          _     <- submit(state)(promo.submit(Kyo.unit))
          bad   <- marked(promo.form)
          date  <- promo.expires.issue.current
          // The hidden percentage no longer counts
          _      <- promo.kind.edit(PromoForm.Kind.Fixed)
          _      <- promo.code.edit("spring20")
          _      <- promo.amount.edit("120,50")
          _      <- promo.maxUses.edit("")
          _      <- promo.expires.edit("2026-12-31")
          closed <- AtomicBoolean.init(false)
          _      <- submit(state)(promo.submit(closed.set(true)))
          saved  <- state.promoCodes.get.map(_.find(_.code.value == "SPRING20"))
          done   <- closed.get
        yield
          assert(bad == Set(promo.code.id, promo.percent.id, promo.maxUses.id, promo.expires.id))
          assert(date.contains(FieldIssue.App("adm-pri-promo-date-format")))
          assert(saved.exists(_.benefit == PromoBenefit.FixedAmountOff(Price(Money("120.50"), Currency.CZK))))
          assert(saved.flatMap(_.constraints.validUntil).contains(Instant.parse("2026-12-31T23:59:59Z")))
          assert(done)
      }
    }

    "each cost sheet shows and saves its own overhead factor" in {
      withState(AdminRoute.Pricing) { state =>
        for
          sheets <- state.costSheets.get
          sheet = sheets.head
          form  <- OverheadForm.init(state, sheet.currency)
          shown <- html(state, form.ui(sheet))
          _     <- form.factor.edit(Some("0.9"))
          _     <- submit(state)(form.submit(sheet))
          low   <- form.factor.issue.current
          _     <- form.factor.edit(Some("1,35"))
          _     <- submit(state)(form.submit(sheet))
          after <- state.costSheets.get
          raw   <- form.factor.raw.get
        yield
          assert(shown.contains(s"""value="${sheet.overheadFactor}""""))
          assert(low.isDefined)
          assert(after.find(_.currency == sheet.currency).exists(_.overheadFactor == BigDecimal("1.35")))
          assert(after.filterNot(_.currency == sheet.currency) == sheets.filterNot(_.currency == sheet.currency))
          assert(raw.isEmpty)
      }
    }
  }
