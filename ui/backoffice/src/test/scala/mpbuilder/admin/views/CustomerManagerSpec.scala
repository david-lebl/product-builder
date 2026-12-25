package mpbuilder.admin.views

import com.raquo.laminar.api.L.{Signal, Val}
import mpbuilder.admin.TestFiles
import mpbuilder.admin.TestPages.*
import mpbuilder.admin.i18n.AdminTranslations
import mpbuilder.admin.state.{AdminRoute, BackofficeState, StaffIssue}
import mpbuilder.admin.views.customers.*
import mpbuilder.admin.views.customers.CustomerCommands.*
import mpbuilder.admin.views.customers.CustomerCommercialTab.TermsKind
import mpbuilder.admin.views.customers.CustomerProfileTab.Section
import mpbuilder.backoffice.BackofficeError
import mpbuilder.customers.*
import mpbuilder.customers.demo.SampleCustomers
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.components.ConfirmDialog
import mpbuilder.ui.kit.form.FieldIssue
import mpbuilder.ui.kit.form.FieldIssue.App
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.shared.components.CompanyLookup
import mpbuilder.ui.testkit.Dom
import zio.*

object CustomerManagerSpec extends ZSpec:

  private def withState[A](
      f: (BackofficeState, AppI18n[Language]) => ZIO[Scope, Any, A]
  ): ZIO[Scope, Any, A] =
    for
      rt   <- SampleShowcaseRuntime.make()
      i18n <- AdminTranslations.init(Language.En)
      client = rt.backoffice
      state <- BackofficeState.init(client, i18n)(TestFiles.staff(client), TestFiles.links)
      _     <- state.login(EmailAddress.unsafe("admin@printshop.cz"), NonEmptyString.unsafe("staff1234"))
      _     <- state.navigate(AdminRoute.Customers)
      res   <- f(state, i18n)
    yield res

  private def printShopPro(state: BackofficeState): IO[String, CustomerView] =
    state.customers.get.flatMap(all =>
      ZIO.fromEither(all.find(_.id == SampleCustomers.printShopProId).toRight("sample customer missing"))
    )

  private def current(state: BackofficeState, c: CustomerView): Signal[CustomerView] =
    state.customers.map(_.find(_.id == c.id).getOrElse(c))

  private def profileTab(state: BackofficeState, c: CustomerView): CustomerProfileTab =
    CustomerProfileTab(state, c.id, current(state, c), ConfirmDialog.Handle(), Val(true))

  private def commercialTab(state: BackofficeState, c: CustomerView): CustomerCommercialTab =
    val stats = state.orders.map(all => CustomerUi.orderStats(all.filter(_.customer.customerId.contains(c.id))))
    CustomerCommercialTab(state, c.id, current(state, c), stats, Val(true))

  /** Fills in a valid registration of `company`. */
  private def fillIn(form: CustomerCreateForm, company: String, email: String): UIO[Unit] =
    form.company.legalName.set(company) *>
      form.company.registrationNumber.set("28991125") *>
      form.contact.firstName.set("Tereza") *>
      form.contact.lastName.set("Králová") *>
      form.contact.email.set(email) *>
      form.billing.street.set("Vinohradská 12") *>
      form.billing.city.set("Praha") *>
      form.billing.postalCode.set("120 00")

  private def createIssues(form: CustomerCreateForm): Map[String, FieldIssue] =
    issues(form.company.fields ++ form.contact.fields ++ form.billing.fields :+ form.customId)

  private def noMissingKeys(html: String): Boolean = !html.contains("‹") && !html.contains("›")

  "Customer forms" - {
    "suggest readable, collision-free IDs (diacritics stripped)" in {
      assert(suggestedId(List("Ateliér Nová s.r.o."), Set.empty) == "cust-atelier-nova-s-r-o")
      assert(
        suggestedId(List("Ateliér Nová s.r.o."), Set("cust-atelier-nova-s-r-o")) == "cust-atelier-nova-s-r-o-2"
      )
      assert(suggestedId(List(" ", "Jana Černá", "jana"), Set.empty) == "cust-jana-cerna")
      assert(suggestedId(List("", " ", ""), Set.empty) == "cust-new")
    }

    "registration validation flags required fields, company for B2B, taken emails and IDs" in {
      withState { (state, _) =>
        val form = CustomerCreateForm(state)
        for
          c <- printShopPro(state)
          empty = createIssues(form)
          _ <- form.segment.set(CustomerSegment.Individual)
          _ <- form.contact.firstName.set("Jana")
          _ <- form.contact.lastName.set("Černá")
          _ <- form.contact.email.set("jana@example.cz")
          _ <- form.billing.street.set("Main 1")
          _ <- form.billing.city.set("Praha")
          _ <- form.billing.postalCode.set("110 00")
          individual = form.command
          _ <- form.reset
          _ <- fillIn(form, "Nova", "Tereza@Nova.cz")
          valid = createIssues(form)
          cmd   = form.command
          _ <- form.customId.set(c.id.value)
          _ <- form.contact.email.set(s" ${c.contact.email.value.toUpperCase} ")
          clash = createIssues(form)
          _ <- form.customId.set("Bad ID")
          badId = createIssues(form)
        yield
          assert(
            List(
              "customer-company-name",
              "customer-company-regno",
              "customer-contact-first",
              "customer-contact-last",
              "customer-contact-email",
              "customer-billing-street"
            ).forall(empty.get(_).contains(FieldIssue.Required)),
            empty
          )
          assert(individual.exists(_.company.isEmpty), individual)
          assert(valid.isEmpty, valid)
          assert(cmd.exists(_.id.value == "cust-nova"), cmd)
          assert(cmd.exists(_.contact.email.value == "tereza@nova.cz"))
          assert(cmd.exists(_.company.exists(_.contactPerson.value == "Tereza Králová")))
          assert(clash.get("customer-id").contains(App("err-cust-id-taken")))
          assert(
            clash
              .get("customer-contact-email")
              .contains(App("err-cust-email-taken", Map("owner" -> CustomerUi.displayName(c))))
          )
          assert(badId.get("customer-id").contains(App("err-cust-id-format")))
      }
    }

    "profile quick actions promote contacts and keep the default delivery address consistent" in {
      withState { (state, _) =>
        for
          c <- printShopPro(state)
          tab = profileTab(state, c)
          _    <- tab.edit(Section.Contacts)
          open <- tab.editing.get
          contacts = open.get.asInstanceOf[tab.ContactsEditor]
          same     = contacts.command(c)
          _     <- contacts.add
          extra <- contacts.extras.get.map(_.last.fields)
          _     <- extra.firstName.set("Tereza")
          _     <- extra.lastName.set("Králová")
          _     <- extra.email.set(c.contact.email.value)
        yield
          val promoted = promoteContactCmd(c, 0).get
          assert(promoted.contact == c.additionalContacts.head)
          assert(promoted.additionalContacts.exists(_.head == c.contact))
          assert(promoted.company.exists(_.contactPerson.value == CustomerUi.personName(c.additionalContacts.head)))

          val removed = removeShippingCmd(c.copy(defaultShippingIndex = Some(1)), 0)
          assert(removed.defaultShippingIndex.contains(0))

          assert(same.map(_.copy(company = None)) == Right(currentCmd(c).copy(company = None)))
          assert(extra.email.result == Left(App("err-cust-email-duplicate")))
          assert(contacts.command(c).isLeft)
      }
    }

    "payment terms round-trip the current terms and validate the 1–90 day window" in {
      withState { (state, _) =>
        for
          c <- printShopPro(state)
          tab = commercialTab(state, c)
          _     <- tab.loadTerms(c.paymentTerms)
          kind  <- tab.termsKind.get
          same  <- Dom.current(tab.termsChanged)
          limit <- tab.creditLimit.raw.get
          _     <- tab.creditLimit.set(s"$limit.00")
          equal <- Dom.current(tab.termsChanged)
          _     <- tab.dueDays.set("120")
          _     <- tab.creditLimit.set("0")
          other <- Dom.current(tab.termsChanged)
        yield
          assert(kind == TermsKind.Net)
          assert(!same && !equal && other)
          assert(tab.dueDays.result == Left(FieldIssue.OutOfRange(Some(BigDecimal(1)), Some(BigDecimal(90)))))
          assert(tab.creditLimit.result == Left(App("err-positive")))
      }
    }
  }

  "Customer Manager screen" - {
    "registers a customer, returns its id, and rejects a duplicate id" in {
      withState { (state, _) =>
        val form = CustomerCreateForm(state)
        for
          _       <- fillIn(form, "Atelier Nova s.r.o.", "tereza@ateliernova.cz")
          cmd     <- ZIO.fromEither(form.command)
          created <- state.registerCustomer(cmd)
          after   <- state.customers.get
          dup     <- state
            .registerCustomer(
              cmd.copy(contact = cmd.contact.copy(email = EmailAddress.unsafe("other@ateliernova.cz")))
            )
            .either
          _ <- form.customId.set(created.value)
        yield
          assert(created.value == "cust-atelier-nova-s-r-o")
          assert(after.exists(c => c.id == created && c.status == CustomerStatus.PendingApproval))
          assert(dup == Left(BackofficeError.CustomerFailure(CustomerError.CustomerIdAlreadyExists(created))))
          assert(dup.left.exists(StaffIssue.of(_) == App("err-bo-id-taken", Map("id" -> created.value))))
          assert(form.customId.result == Left(App("err-cust-id-taken")))
      }
    }

    "opens the selected customer with KPI tiles, status-aware actions and per-section edit buttons (EN & CS)" in {
      withState { (state, _) =>
        for
          _    <- state.selectCustomer(SampleCustomers.printShopProId)
          page <- Dom.mount(CustomerManagerView.render(state))
          en = page.html
          _ <- state.setLanguage(Language.Cs)
          cs = page.html
          _ <- state.setLanguage(Language.En)
          _ <- state.selectCustomer(SampleCustomers.pendingCoId)
          pend = page.html
        yield
          assert(en.contains("mp-cust-stats"))
          assert(en.contains("Lifetime value"))
          assert(en.contains("Pricing &amp; Terms"))
          assert(en.contains("Make primary"))
          assert(en.contains("Set as default") || en.contains("Default"))
          assert(en.contains(">Edit<"))
          assert(en.contains("Notes &amp; Activity"))
          assert(cs.contains("Celková hodnota"))
          assert(cs.contains("Nastavit jako hlavní"))
          assert(noMissingKeys(en) && noMissingKeys(cs))
          assert(pend.contains("Awaiting approval"))
          assert(pend.contains("Approve Account"))
          assert(noMissingKeys(pend))
      }
    }

    "create form renders with bound inputs, a generated-ID preview and segment-aware company block (EN & CS)" in {
      withState { (state, _) =>
        val form = CustomerCreateForm(state)
        for
          page <- Dom.mount(form.ui(_ => ZIO.unit, ZIO.unit))
          _    <- page.fill("#customer-company-name", "Ateliér Nová")
          en   = page.html
          text = page.text
          _ <- state.setLanguage(Language.Cs)
          cs = page.html
          _ <- state.setLanguage(Language.En)
          _ <- form.segment.set(CustomerSegment.Individual)
          ind = page.html
          name    <- form.company.legalName.raw.get
          _       <- form.reset
          cleared <- form.company.legalName.raw.get
          segment <- form.segment.get
          dirty   <- Dom.current(Signal.sequence((form.company.fields ++ form.contact.fields).map(_.isDirty)))
        yield
          assert(text.contains("cust-atelier-nova"))
          assert(en.contains("Atelier Nova s.r.o.")) // company placeholder → company block shown for Business
          assert(!ind.contains("Atelier Nova s.r.o."))
          assert(noMissingKeys(en) && noMissingKeys(cs) && noMissingKeys(ind))
          assert(name == "Ateliér Nová")
          assert(cleared.isEmpty && segment == CustomerSegment.Business && !dirty.contains(true))
      }
    }

    "create form: the IČO comes first and ARES autofill fills company, VAT id and billing; bad Czech ids fail validation" in {
      withState { (state, _) =>
        val form = CustomerCreateForm(state)
        for
          page <- Dom.mount(form.ui(_ => ZIO.unit, ZIO.unit))
          html = page.html
          _       <- page.fill("#customer-company-regno", "CZ 28991125")
          name    <- form.company.legalName.raw.get
          vat     <- form.company.vatId.raw.get
          _       <- page.fill("#customer-company-regno", "87654334")
          miss    <- form.company.registry.status.get
          _       <- form.company.registrationNumber.set("28991126")
          _       <- form.company.vatId.set("DE1")
          bad     <- ZIO.succeed(createIssues(form))
          _       <- form.billing.countryCode.set("DE")
          _       <- form.company.registrationNumber.set("HRB 1")
          foreign <- ZIO.succeed(createIssues(form))
        yield
          assert(html.indexOf("Load from ARES") < html.indexOf("Atelier Nova s.r.o.")) // IČO field precedes the name
          assert(name == "Atelier Nova s.r.o." && vat == "CZ28991125")
          assert(form.billing.street.raw.now() == "Korunní 2569/108")
          assert(form.billing.city.raw.now() == "Praha 10")
          assert(form.billing.postalCode.raw.now() == "10100")
          assert(miss == CompanyLookup.Status.Failed(CompanyLookupError.NotFound("87654334")))
          assert(bad.contains("customer-company-regno") && bad.contains("customer-company-vat"))
          assert(!foreign.contains("customer-company-regno") && !foreign.contains("customer-company-vat"))
      }
    }

    "submitting an empty registration shows every issue, focuses the first one and re-translates them" in {
      withState { (state, _) =>
        val form = CustomerCreateForm(state)
        for
          created <- Ref.make(List.empty[CustomerId])
          page    <- Dom.mount(form.ui(id => created.update(id :: _), ZIO.unit))
          input = page.get("#customer-contact-first")
          _ <- page.click("button[type=submit]")
          first    = page.focusedId
          required = page.all("[aria-invalid=true]").map(_.id)
          _ <- page.fill("#customer-contact-email", "nobody")
          en = page.text
          _ <- state.setLanguage(Language.Cs)
          cs = page.text
          _ <- state.setLanguage(Language.En)
          _ <- fillIn(form, "Atelier Nova s.r.o.", "tereza@ateliernova.cz")
          _ <- page.fill("#customer-contact-first", "Tereza")
          same = page.get("#customer-contact-first") eq input
          _   <- page.click("button[type=submit]")
          ids <- created.get
          name = form.company.legalName.raw.now()
        yield
          assert(first == "customer-company-regno")
          assert(
            required == List(
              "customer-company-regno",
              "customer-company-name",
              "customer-contact-first",
              "customer-contact-last",
              "customer-contact-email",
              "customer-billing-street",
              "customer-billing-city",
              "customer-billing-postal"
            )
          )
          assert(en.contains("valid email"), en)
          assert(cs.contains("platný e-mail"), cs)
          assert(same)
          assert(ids.map(_.value) == List("cust-atelier-nova-s-r-o"))
          assert(name.isEmpty)
      }
    }

    "Pricing & Terms tab shows credit usage, tier preview and agreements; editing profile saves through the state (EN & CS)" in {
      withState { (state, _) =>
        for
          c <- printShopPro(state)
          tab = commercialTab(state, c)
          page <- Dom.mount(tab.ui)
          _    <- tab.pendingTier.set(CustomerTier.values.find(_ != c.tier))
          _    <- page.fill("#customer-due-days", "30")
          en = page.html
          _ <- state.setLanguage(Language.Cs)
          cs = page.html
          _ <- state.setLanguage(Language.En)
          // Editing the contacts shows the form; saving a tag records it on the customer
          profile = profileTab(state, c)
          view <- Dom.mount(profile.ui)
          _    <- profile.edit(Section.Contacts)
          editEn = view.html
          _     <- profile.edit(Section.Tags)
          _     <- view.fill("#customer-tags", (c.tags + "vip").mkString(", "))
          _     <- view.click("form button[type=submit]")
          after <- state.customers.get
          open  <- profile.editing.get
        yield
          assert(en.contains("Credit usage"))
          assert(en.contains("Apply tier change"))
          assert(en.contains("Inherited from"))
          assert(en.contains("Save Payment Terms"))
          assert(cs.contains("Čerpání úvěru"))
          assert(noMissingKeys(en) && noMissingKeys(cs))
          assert(editEn.contains("mp-cust-card-editing"))
          assert(editEn.contains("Save changes"))
          assert(noMissingKeys(editEn))
          assert(open.isEmpty)
          assert(after.find(_.id == c.id).exists(_.tags == c.tags + "vip"))
      }
    }

    "what is being typed survives a refresh of the customers, orders and toasts" in {
      withState { (state, _) =>
        for
          _    <- state.selectCustomer(SampleCustomers.printShopProId)
          page <- Dom.mount(CustomerManagerView.render(state))
          _    <- page.clickText("button.mp-tab, [role=tab]", "Pricing & Terms")
          _    <- page.fill("#customer-due-days", "77")
          days   = page.get("#customer-due-days").asInstanceOf[org.scalajs.dom.HTMLInputElement]
          search = page.get("#customers-search")
          _ <- state.refreshCustomers
          _ <- state.refreshOrders
          _ <- state.addCustomerNote(SampleCustomers.printShopProId, NonEmptyString.unsafe("Called back"))
          _ <- state.showToast("Saved")
        yield
          assert(page.get("#customer-due-days") eq days)
          assert(days.value == "77")
          assert(page.get("#customers-search") eq search)
      }
    }
  }
