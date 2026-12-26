package mpbuilder.admin.views

import java.time.Instant
import cats.effect.IO
import cats.syntax.all.*
import mpbuilder.admin.{AdminDomTest, TestFiles}
import mpbuilder.admin.i18n.AdminTranslations
import mpbuilder.admin.state.{AdminRoute, BackofficeState}
import mpbuilder.identity.EmployeeRole
import mpbuilder.pricing.PromoBenefit
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.shared.Effects.*
import mpbuilder.testkit.CESpec
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.{FieldIssue, Form}

class SettingsAndPricingFormsSpec extends CESpec:
  import AdminDomTest.*

  private def withState[A](route: AdminRoute)(f: BackofficeState => IO[A]): IO[A] =
    for
      rt    <- SampleShowcaseRuntime.make()
      i18n  <- AdminTranslations.init(Language.En)
      state <- BackofficeState.init(rt.backoffice, i18n)(TestFiles.staff(rt.backoffice), TestFiles.links).scoped
      _     <- state.login(EmailAddress.unsafe("admin@printshop.cz"), NonEmptyString.unsafe("staff1234")).orPanic
      _     <- state.navigate(route)
      res   <- f(state)
    yield res

  /** The ids of the fields that show an issue. */
  private def marked(form: Form): IO[Set[String]] = form.issues.current.map(_.map(_._1).toSet)

  "Store settings" - {
    "a staff member needs a name and an e-mail nobody else has" in {
      withState(AdminRoute.StaffAndSettings) { state =>
        val staff = StaffForm(state)
        for
          _      <- staff.submit
          empty  <- marked(staff.form)
          _      <- IO(staff.name.edit("Lukáš Novotný"))
          _      <- IO(staff.email.edit("admin@printshop.cz"))
          _      <- staff.submit
          used   <- staff.email.issue.current
          banner <- state.errorBanner.get
          _      <- IO(staff.email.edit("lukas@printshop.cz"))
          _      <- IO(staff.role.edit(EmployeeRole.Prepress))
          _      <- staff.submit
          all    <- state.staffMembers.get
          left   <- staff.name.get
        yield
          assert(empty == Set(staff.name.id, staff.email.id))
          assert(used.contains(FieldIssue.App("adm-set-f-email-used")) && banner.isEmpty)
          assert(all.exists(s => s.employeeId.value == "emp-lukas" && s.roles == Set(EmployeeRole.Prepress)))
          assert(left.isEmpty)
      }
    }

    "a courier needs a real fee, and the English name stands for a missing Czech one" in {
      withState(AdminRoute.StaffAndSettings) { state =>
        val courier = CourierForm(state)
        for
          _   <- IO(courier.fee.edit("abc"))
          _   <- IO(courier.freeOver.edit("-1"))
          _   <- courier.submit
          bad <- marked(courier.form)
          _   <- IO {
            courier.id.edit("courier-test")
            courier.name.en.edit("Test Courier")
            courier.fee.edit("99,50")
            courier.freeOver.edit("")
          }
          _     <- courier.submit
          saved <- state.deliverySettings.get
        yield
          val option = saved.toList.flatMap(_.couriersByCurrency.values.flatten).find(_.id.value == "courier-test")
          assert(bad == Set(courier.id.id, courier.name.en.id, courier.fee.id, courier.freeOver.id))
          assert(option.exists(o => o.feeNet == Money("99.50") && o.freeShippingThresholdNet.isEmpty))
          assert(option.exists(_.name(Language.Cs) == "Test Courier"))
      }
    }

    "a pickup location and a bank account mark what is missing" in {
      withState(AdminRoute.StaffAndSettings) { state =>
        val pickup = PickupForm(state)
        val bank   = BankForm(state)
        for
          _       <- pickup.submit
          place   <- marked(pickup.form)
          _       <- bank.submit
          account <- marked(bank.form)
          _       <- IO {
            bank.currency.edit(Currency.EUR)
            bank.iban.edit("CZ6508000000192000145399")
            bank.holder.edit("PrintCraft")
          }
          _     <- bank.submit
          saved <- state.deliverySettings.get
        yield
          assert(place == Set(pickup.id.id, pickup.name.en.id, pickup.address.id))
          assert(account == Set(bank.iban.id, bank.holder.id))
          assert(saved.flatMap(_.bankAccounts.get(Currency.EUR)).exists(_.accountHolder.value == "PrintCraft"))
      }
    }

    "forms have EN & CS texts" in {
      withState(AdminRoute.StaffAndSettings) { state =>
        val forms = List(
          StaffForm(state).ui,
          PickupForm(state).ui,
          CourierForm(state).ui,
          BankForm(state).ui,
          PromoForm(state, IO.unit).ui,
          MarginSimulator(state).ui,
          OrderLineForm(state, "line").ui
        )
        for
          en <- forms.traverse(HtmlSnapshot.html(_))
          _  <- state.setLanguage(Language.Cs)
          cs <- forms.traverse(HtmlSnapshot.html(_))
        yield
          assert((en ++ cs).forall(h => !h.contains("‹") && !h.contains("›")))
          assert(en.zip(cs).forall(_ != _))
      }
    }
  }

  "Pricing" - {
    "a promo percentage out of range is refused at its field, never corrected" in {
      withState(AdminRoute.Pricing) { state =>
        for
          before <- state.promoCodes.get
          closed <- IO.ref(false)
          promo = PromoForm(state, closed.set(true))
          _     <- IO(promo.code.edit("BIG"))
          _     <- IO(promo.percent.edit("95"))
          _     <- promo.submit
          bad   <- marked(promo.form)
          issue <- promo.percent.issue.current
          text  <- promo.percent.get
          after <- state.promoCodes.get
          open  <- closed.get
          html  <- HtmlSnapshot.html(promo.ui)
        yield
          assert(bad == Set(promo.percent.id))
          assert(issue.contains(FieldIssue.OutOfRange(Some(BigDecimal(1)), Some(BigDecimal(90)))))
          assert(text == "95" && after == before && !open)
          assert(html.contains("aria-invalid=\"true\""))
      }
    }

    "a promo code marks each invalid field and is valid until the end of its last day" in {
      withState(AdminRoute.Pricing) { state =>
        for
          closed <- IO.ref(false)
          promo = PromoForm(state, closed.set(true))
          _ <- IO {
            promo.percent.edit("95")
            promo.maxUses.edit("0")
            promo.expires.edit("31.12.2026")
          }
          _    <- promo.submit
          bad  <- marked(promo.form)
          date <- promo.expires.issue.current
          // The hidden percentage no longer counts
          _ <- IO {
            promo.kind.edit(PromoForm.Kind.Fixed)
            promo.code.edit("spring20")
            promo.amount.edit("120,50")
            promo.maxUses.edit("")
            promo.expires.edit("2026-12-31")
          }
          _     <- promo.submit
          saved <- state.promoCodes.get.map(_.find(_.code.value == "SPRING20"))
          done  <- closed.get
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
          form  = OverheadForm(state, sheet.currency)
          shown <- HtmlSnapshot.html(form.ui)
          _     <- IO(form.factor.edit(Some("0.9")))
          _     <- form.submit
          low   <- form.factor.issue.current
          _     <- IO(form.factor.edit(Some("1,35")))
          _     <- form.submit
          after <- state.costSheets.get
          raw   <- form.factor.get
        yield
          assert(shown.contains(s"""value="${sheet.overheadFactor}""""))
          assert(low.isDefined)
          assert(after.find(_.currency == sheet.currency).exists(_.overheadFactor == BigDecimal("1.35")))
          assert(after.filterNot(_.currency == sheet.currency) == sheets.filterNot(_.currency == sheet.currency))
          assert(raw.isEmpty)
      }
    }
  }

  "What is typed survives other changes of the page, in the same input" - {
    "in a new promo code" in {
      withState(AdminRoute.Pricing) { state =>
        for
          _  <- state.pricingFocusTab.set("promos")
          ui <- PricingManagerView.render(state)
        yield HtmlSnapshot.mounted(ui) { root =>
          root.clickButton("Create Promo Code")
          val code = root.field("adm-promo-code")
          root.enter("adm-promo-code", "SUMMER")
          state.promoCodes.updateNow(_.drop(1))
          state.customers.updateNow(_.drop(1))
          state.i18n.language.setNow(Language.Cs)
          assert((root.field("adm-promo-code") eq code) && code.value == "SUMMER")
          assert(root.textContent.contains("Typ slevy"))
        }
      }
    }

    "in an order line and an order note, until another order opens" in {
      val (first, second) = (OrderId.unsafe("ord-seed-0901"), OrderId.unsafe("ord-seed-0902"))
      withState(AdminRoute.Orders) { state =>
        for
          _      <- state.navigate(AdminRoute.OrderDetail(first))
          ui     <- OrderDetailView.render(state)
          orders <- state.orders.get
          other = orders.find(_.id == second)
        yield HtmlSnapshot.mounted(ui) { root =>
          root.clickButton("Edit Line")
          val copies = root.field("adm-od-line-copies")
          val note   = root.field("adm-od-note")
          root.enter("adm-od-line-copies", "7")
          root.enter("adm-od-note", "Call the customer")
          state.selectedOrderArtwork.updateNow(_ => Nil)
          state.selectedOrder.updateNow(_.map(o => o.copy(internalNotes = Nil)))
          assert((root.field("adm-od-line-copies") eq copies) && copies.value == "7")
          assert((root.field("adm-od-note") eq note) && note.value == "Call the customer")

          assert(other.isDefined)
          state.selectedOrder.setNow(other)
          assert(!root.has("#adm-od-line-copies"))
          assert(root.field("adm-od-note").value.isEmpty)
        }
      }
    }
  }
