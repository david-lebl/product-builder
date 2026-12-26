package mpbuilder.admin.views

import kyo.*
import kyo.test.*
import mpbuilder.admin.TestFiles
import mpbuilder.admin.i18n.AdminTranslations
import mpbuilder.admin.state.{AdminRoute, BackofficeState}
import mpbuilder.admin.views.customers.*
import mpbuilder.admin.views.customers.CustomerDrafts.*
import mpbuilder.customers.*
import mpbuilder.customers.demo.SampleCustomers
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.ConfirmDialog
import mpbuilder.ui.shared.components.CompanyLookup
import mpbuilder.ui.kit.form.{FieldIssue, FormField, FormInvalid}
import mpbuilder.ui.kit.i18n.AppI18n

class CustomerManagerSpec extends Test[Any]:

  private def withState[A](
      f: (BackofficeState, AppI18n[Language]) => A < (Abort[Any] & Async & Scope)
  ): A < (Abort[Any] & Async & Scope) =
    for
      rt   <- SampleShowcaseRuntime.make()
      i18n <- AdminTranslations.init(Language.En)
      client = rt.backoffice
      state <- BackofficeState.init(client, i18n)(TestFiles.staff(client), TestFiles.links)
      _     <- I18n.let(i18n.handle)(
        state.login(EmailAddress.unsafe("admin@printshop.cz"), NonEmptyString.unsafe("staff1234"))
      )
      _   <- I18n.let(i18n.handle)(state.navigate(AdminRoute.Customers))
      res <- f(state, i18n)
    yield res

  private def renderHtml(ui: UI, i18n: AppI18n[Language]): String < Async =
    I18n.let(i18n.handle)(UI.runRender(ui).take(1).run.map(_.headMaybe.getOrElse("")))

  private def noMissingKeys(html: String): Boolean = !html.contains("‹") && !html.contains("›")

  private def sampleCustomer(state: BackofficeState): CustomerView < (Async & Abort[Any]) =
    state.customers.get
      .map(custs => Abort.get(custs.find(_.id == SampleCustomers.printShopProId).toRight("sample customer missing")))

  /** The ids of the fields that show an issue. */
  private def marked(fields: FormField[?, ?]*): Set[String] < Sync =
    Kyo.foreach(fields)(f => f.issue.current.map(i => i.map(_ => f.id).toList)).map(_.flatten.toSet)

  private def fillContact(c: CustomerFields.Contact, first: String, last: String, email: String): Unit < Async =
    c.firstName.edit(first).andThen(c.lastName.edit(last)).andThen(c.email.edit(email))

  private def fillAddress(a: CustomerFields.Location, street: String, city: String, postal: String): Unit < Async =
    a.street.edit(street).andThen(a.city.edit(city)).andThen(a.postalCode.edit(postal))

  /** A valid business registration. */
  private def fillNova(s: CustomerCreateForm.Session): Unit < Async =
    for
      _ <- s.company.regNo.edit("28991125")
      _ <- s.company.name.edit("Atelier Nova s.r.o.")
      _ <- fillContact(s.contact, "Tereza", "Králová", "Tereza@AtelierNova.cz")
      _ <- fillAddress(s.billing, "Vinohradská 12", "Praha", "120 00")
    yield ()

  private def submit(state: BackofficeState, s: CustomerCreateForm.Session): Option[CustomerId] < Async =
    for
      created <- AtomicRef.init(Option.empty[CustomerId])
      _       <- I18n.let(state.i18n.handle)(s.submit(id => created.set(Some(id))))
      _       <- state.loaders.settled
      id      <- created.get
    yield id

  "Customer commands" - {
    "suggest readable, collision-free IDs (diacritics stripped)" in {
      def company(taken: Set[String]) =
        suggestedId(CustomerSegment.Business, "Ateliér Nová s.r.o.", "", "", taken)
      assert(company(Set.empty) == "cust-atelier-nova-s-r-o")
      assert(company(Set("cust-atelier-nova-s-r-o")) == "cust-atelier-nova-s-r-o-2")
      assert(suggestedId(CustomerSegment.Individual, "", "Jana Černá", "", Set.empty) == "cust-jana-cerna")
    }

    "quick actions promote contacts and keep the default delivery address consistent" in {
      withState { (state, _) =>
        sampleCustomer(state).map { c =>
          val promoted = promoteContactCmd(c, 0).get
          assert(promoted.contact == c.additionalContacts.head)
          assert(promoted.additionalContacts.exists(_.head == c.contact))
          assert(promoted.company.exists(_.contactPerson.value == CustomerUi.personName(c.additionalContacts.head)))

          val removed = removeShippingCmd(c.copy(defaultShippingIndex = Some(1)), 0)
          assert(removed.defaultShippingIndex.contains(0))
        }
      }
    }
  }

  "Profile editor" - {
    "marks a repeated contact e-mail and saves the section without touching the others" in {
      withState { (state, i18n) =>
        for
          c      <- sampleCustomer(state)
          editor <- ProfileEditor.init(state)
          _      <- editor.open(c, Section.Contacts)
          _      <- editor.addContact
          added  <- editor.extras.get.map(_.last.fields)
          _      <- fillContact(added, "Dva", "Krát", c.contact.email.value)
          _      <- I18n.let(i18n.handle)(editor.submit(c, Section.Contacts))
          _      <- state.loaders.settled
          dupe   <- added.email.issue.current
          open   <- editor.editing.get
          _      <- added.email.edit("dva@example.com")
          _      <- I18n.let(i18n.handle)(editor.submit(c, Section.Contacts))
          _      <- state.loaders.settled
          closed <- editor.editing.get
          after  <- sampleCustomer(state)
        yield
          assert(dupe.contains(CustomerFields.DuplicateEmail))
          assert(open.contains(c.id -> Section.Contacts))
          assert(closed.isEmpty)
          assert(
            after.additionalContacts.map(_.email.value) == c.additionalContacts.map(_.email.value) :+ "dva@example.com"
          )
          assert(after.contact == c.contact && after.billingAddress == c.billingAddress && after.tags == c.tags)
      }
    }

    "marks every invalid field of an added delivery address" in {
      withState { (state, i18n) =>
        for
          c      <- sampleCustomer(state)
          editor <- ProfileEditor.init(state)
          _      <- editor.open(c, Section.Addresses)
          _      <- editor.addAddress
          added  <- editor.shipping.get.map(_.last.fields)
          _      <- I18n.let(i18n.handle)(editor.submit(c, Section.Addresses))
          issues <- marked(added.all*)
        yield assert(issues == Set(added.street.id, added.city.id, added.postalCode.id))
      }
    }
  }

  "Payment terms form" - {
    "loads the current terms, notices real changes only and accepts 1–90 days and a positive limit" in {
      withState { (state, i18n) =>
        for
          c       <- sampleCustomer(state)
          form    <- PaymentTermsForm.init(state)
          _       <- form.load(c.paymentTerms)
          clean   <- form.form.isDirty.current
          kind    <- form.kind.raw.get
          _       <- form.dueDays.edit("120")
          _       <- form.limit.edit("0")
          _       <- I18n.let(i18n.handle)(form.submit(c.id))
          bad     <- marked(form.dueDays, form.limit)
          _       <- form.dueDays.edit("45")
          _       <- form.limit.edit("75000,50")
          changed <- form.form.isDirty.current
          _       <- I18n.let(i18n.handle)(form.submit(c.id))
          _       <- state.loaders.settled
          after   <- sampleCustomer(state)
          saved   <- form.form.isDirty.current
        yield
          assert(!clean && kind == PaymentTermsForm.Kind.Net)
          assert(bad == Set(form.dueDays.id, form.limit.id))
          assert(changed && !saved)
          assert(
            after.paymentTerms == PaymentTerms.NetInvoice(45, Price(Money(BigDecimal("75000.50")), Currency.CZK))
          )
      }
    }
  }

  "Create customer form" - {
    "marks each invalid field with its own message and creates nothing" in {
      withState { (state, i18n) =>
        for
          before  <- state.customers.get
          session <- CustomerCreateForm.Session.init(state)
          form = CustomerCreateForm.render(state, session, Language.En, _ => Kyo.unit, Kyo.unit)
          untouched <- renderHtml(form, i18n)
          none      <- submit(state, session)
          empty     <- marked(session.form.fields*)
          html      <- renderHtml(form, i18n)
          _         <- i18n.setLanguage(Language.Cs)
          cs        <- renderHtml(form, i18n)
          _         <- i18n.setLanguage(Language.En)
          // Every field gets its own message
          _      <- fillNova(session)
          _      <- session.company.regNo.edit("28991126")
          _      <- session.company.vatId.edit("DE1")
          _      <- session.contact.email.edit("not-an-email")
          _      <- session.contact.phone.edit("12")
          _      <- session.customId.edit("Bad ID")
          _      <- submit(state, session)
          wrong  <- Kyo.foreach(session.form.fields)(f => f.issue.current.map(_.map(f.id -> _)))
          _      <- session.contact.email.edit(before.head.contact.email.value)
          _      <- session.customId.edit(before.head.id.value)
          taken  <- session.contact.email.issue.current
          usedId <- session.customId.issue.current
          // A foreign company has other id formats
          _       <- session.company.regNo.edit("HRB 1")
          _       <- session.billing.country.edit("de")
          foreign <- marked(session.company.all*)
          // A person has no company fields
          _          <- session.reset
          _          <- session.segment.set(CustomerSegment.Individual)
          _          <- submit(state, session)
          individual <- marked(session.form.fields*)
          after      <- state.customers.get
        yield
          import session.{billing, company, contact, customId}
          assert(!untouched.contains("""aria-invalid="true""""))
          assert(none.isEmpty && after.size == before.size)
          assert(
            empty == Set(
              company.regNo.id,
              company.name.id,
              contact.firstName.id,
              contact.lastName.id,
              contact.email.id,
              billing.street.id,
              billing.city.id,
              billing.postalCode.id
            )
          )
          assert(html.contains("""role="alert"""") && noMissingKeys(html) && noMissingKeys(cs))
          assert(
            wrong.flatten.toMap == Map(
              company.regNo.id -> CustomerFields.InvalidRegNo,
              company.vatId.id -> FieldIssue.App("adm-cust-vat-invalid"),
              contact.email.id -> FieldIssue.InvalidEmail,
              contact.phone.id -> FieldIssue.InvalidPhone,
              customId.id      -> FieldIssue.App("adm-cust-id-format")
            )
          )
          assert(
            taken.contains(
              FieldIssue.App("adm-cust-email-taken", Map("owner" -> CustomerUi.displayName(before.head)))
            )
          )
          assert(usedId.contains(FieldIssue.App("adm-cust-id-taken")))
          assert(foreign.isEmpty)
          assert(!individual.exists(company.all.map(_.id).toSet) && individual.contains(contact.email.id))
      }
    }

    "registers a customer, returns its id and empties the form" in {
      withState { (state, i18n) =>
        for
          session <- CustomerCreateForm.Session.init(state)
          _       <- fillNova(session)
          created <- submit(state, session)
          after   <- state.customers.get
          left    <- session.company.name.raw.get
        yield
          val customer = after.find(c => created.contains(c.id))
          assert(created.exists(_.value == "cust-atelier-nova-s-r-o"))
          assert(customer.exists(_.status == CustomerStatus.PendingApproval))
          assert(customer.exists(_.contact.email.value == "tereza@ateliernova.cz"))
          assert(customer.flatMap(_.company).exists(_.contactPerson.value == "Tereza Králová"))
          assert(left.isEmpty)
      }
    }

    "puts what the server refuses on the field it is about, not in the page banner" in {
      withState { (state, i18n) =>
        for
          all     <- state.customers.get
          session <- CustomerCreateForm.Session.init(state)
          _       <- fillNova(session)
          _       <- session.contact.email.edit(all.head.contact.email.value)
          // Without the customers the form cannot know that the e-mail is taken
          _       <- state.customers.set(Nil)
          created <- submit(state, session)
          email   <- session.contact.email.issue.current
          banner  <- state.errorBanner.get
          html    <- renderHtml(CustomerCreateForm.render(state, session, Language.En, _ => Kyo.unit, Kyo.unit), i18n)
          _       <- session.contact.email.edit("tereza@ateliernova.cz")
          fixed   <- session.contact.email.issue.current
          _       <- session.customId.edit(all.head.id.value)
          _       <- submit(state, session)
          id      <- session.customId.issue.current
        yield
          assert(created.isEmpty && banner.isEmpty)
          assert(email.contains(FieldIssue.App("adm-cust-email-registered")))
          assert(html.contains("""aria-invalid="true"""") && noMissingKeys(html))
          assert(fixed.isEmpty)
          assert(id.contains(FieldIssue.App("adm-cust-id-taken")))
      }
    }

    "previews the generated ID and shows the company block to businesses only (EN & CS)" in {
      withState { (state, i18n) =>
        for
          session <- CustomerCreateForm.Session.init(state)
          _       <- session.company.name.edit("Ateliér Nová")
          en      <- renderHtml(CustomerCreateForm.render(state, session, Language.En, _ => Kyo.unit, Kyo.unit), i18n)
          _       <- I18n.let(i18n.handle)(state.setLanguage(Language.Cs))
          cs      <- renderHtml(CustomerCreateForm.render(state, session, Language.Cs, _ => Kyo.unit, Kyo.unit), i18n)
          _       <- I18n.let(i18n.handle)(state.setLanguage(Language.En))
          _       <- session.segment.set(CustomerSegment.Individual)
          ind     <- renderHtml(CustomerCreateForm.render(state, session, Language.En, _ => Kyo.unit, Kyo.unit), i18n)
          name    <- session.company.name.raw.get
          _       <- session.reset
          left    <- Kyo.foreach(session.company.all ++ session.contact.all)(_.dirty.current)
          seg     <- session.segment.get
        yield
          assert(en.contains("cust-atelier-nova"))
          assert(en.contains("Atelier Nova s.r.o.")) // company placeholder → company block shown for Business
          assert(!ind.contains("Atelier Nova s.r.o."))
          assert(noMissingKeys(en) && noMissingKeys(cs) && noMissingKeys(ind))
          assert(name == "Ateliér Nová")
          assert(left.forall(!_) && seg == CustomerSegment.Business)
      }
    }

    "asks for the IČO first and fills company, VAT id and billing from ARES" in {
      withState { (state, i18n) =>
        for
          session <- CustomerCreateForm.Session.init(state)
          html    <- renderHtml(CustomerCreateForm.render(state, session, Language.En, _ => Kyo.unit, Kyo.unit), i18n)
          _       <- session.company.lookup.input("CZ 28991125").andThen(state.settled)
          name    <- session.company.name.raw.get
          vat     <- session.company.vatId.raw.get
          bill    <- Abort.run[FormInvalid](session.billing.valid)
          _       <- session.company.lookup.input("87654334").andThen(state.settled)
          miss    <- session.company.lookup.status.get
        yield
          assert(html.indexOf("Load from ARES") < html.indexOf("Atelier Nova s.r.o.")) // IČO field precedes the name
          assert(name == "Atelier Nova s.r.o." && vat == "CZ28991125")
          assert(
            bill == Result.succeed(
              Address(
                NonEmptyString.unsafe("Korunní 2569/108"),
                NonEmptyString.unsafe("Praha 10"),
                NonEmptyString.unsafe("10100"),
                NonEmptyString.unsafe("CZ")
              )
            )
          )
          assert(miss == CompanyLookup.Status.Failed(CompanyLookupError.NotFound("87654334")))
      }
    }
  }

  "Customer Manager screen" - {
    "opens the selected customer with KPI tiles, status-aware actions and per-section edit buttons (EN & CS)" in {
      withState { (state, i18n) =>
        for
          _      <- I18n.let(i18n.handle)(state.selectCustomer(SampleCustomers.printShopProId))
          ui     <- I18n.let(i18n.handle)(CustomerManagerView.render(state))
          en     <- renderHtml(ui, i18n)
          _      <- I18n.let(i18n.handle)(state.setLanguage(Language.Cs))
          cs     <- renderHtml(ui, i18n)
          _      <- I18n.let(i18n.handle)(state.setLanguage(Language.En))
          _      <- I18n.let(i18n.handle)(state.selectCustomer(SampleCustomers.pendingCoId))
          pendUi <- I18n.let(i18n.handle)(CustomerManagerView.render(state))
          pend   <- renderHtml(pendUi, i18n)
        yield
          assert(en.contains("mp-cust-stats"))
          assert(en.contains("Lifetime value"))
          assert(en.contains("Pricing &amp; Terms"))
          assert(en.contains("Make primary"))
          assert(en.contains("Set as default") || en.contains("Default"))
          assert(en.contains(">Edit<"))
          assert(en.contains("Add note"))
          assert(cs.contains("Celková hodnota"))
          assert(cs.contains("Nastavit jako hlavní"))
          assert(noMissingKeys(en) && noMissingKeys(cs))
          assert(pend.contains("Awaiting approval"))
          assert(pend.contains("Approve Account"))
          assert(noMissingKeys(pend))
      }
    }

    "Pricing & Terms tab shows credit usage, tier preview and agreements; editing profile saves through the state (EN & CS)" in {
      withState { (state, i18n) =>
        for
          custs  <- state.customers.get
          agrs   <- state.agreements.get
          orders <- state.orders.get
          c      <- Abort.get(custs.find(_.id == SampleCustomers.printShopProId).toRight("sample customer missing"))
          stats = CustomerUi.orderStats(orders.filter(_.customer.customerId.contains(c.id)))
          tierRef <- Signal.initRef[Option[(CustomerId, CustomerTier)]](
            CustomerTier.values.find(_ != c.tier).map(c.id -> _)
          )
          terms <- PaymentTermsForm.init(state)
          _     <- terms.load(c.paymentTerms)
          _     <- terms.dueDays.edit("31")
          en    <- renderHtml(
            CustomerCommercialTab.render(state, c, agrs, stats, tierRef, terms, canManage = true, Language.En),
            i18n
          )
          _  <- I18n.let(i18n.handle)(state.setLanguage(Language.Cs))
          cs <- renderHtml(
            CustomerCommercialTab.render(state, c, agrs, stats, tierRef, terms, canManage = true, Language.Cs),
            i18n
          )
          _ <- I18n.let(i18n.handle)(state.setLanguage(Language.En))
          // Profile tab in edit mode renders the form; saving a tag through the state records an audit entry
          dialog <- ConfirmDialog.Handle.make
          editor <- ProfileEditor.init(state)
          _      <- editor.open(c, Section.Contacts)
          editEn <- renderHtml(
            CustomerProfileTab.render(
              state,
              c,
              Some(Section.Contacts),
              editor,
              dialog,
              canManage = true,
              Language.En
            ),
            i18n
          )
          ok    <- I18n.let(i18n.handle)(state.updateCustomerProfile(currentCmd(c).copy(tags = c.tags + "vip")))
          after <- state.customers.get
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
          assert(ok)
          assert(after.find(_.id == c.id).exists(_.tags.contains("vip")))
      }
    }
  }
