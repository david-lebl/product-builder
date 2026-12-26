package mpbuilder.admin.views

import zio.*
import mpbuilder.admin.{AdminDomTest, TestFiles}
import mpbuilder.admin.i18n.AdminTranslations
import mpbuilder.admin.state.{AdminRoute, BackofficeState}
import mpbuilder.admin.views.customers.*
import mpbuilder.admin.views.customers.CustomerDrafts.*
import mpbuilder.customers.*
import mpbuilder.customers.demo.SampleCustomers
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.shared.Effects.*
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.components.ConfirmDialog
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.{FieldIssue, FormField}
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.shared.components.CompanyLookup

object CustomerManagerSpec extends ZSpec:

  private def withState[A](f: BackofficeState => ZIO[Scope, Any, A]): ZIO[Scope, Any, A] =
    for
      rt    <- SampleShowcaseRuntime.make()
      i18n  <- AdminTranslations.init(Language.En)
      state <- BackofficeState.init(rt.backoffice, i18n)(TestFiles.staff(rt.backoffice), TestFiles.links)
      _     <- state.login(EmailAddress.unsafe("admin@printshop.cz"), NonEmptyString.unsafe("staff1234"))
      _     <- state.navigate(AdminRoute.Customers)
      res   <- f(state)
    yield res

  private def noMissingKeys(html: String): Boolean = !html.contains("‹") && !html.contains("›")

  private def sampleCustomer(state: BackofficeState): UIO[CustomerView] =
    state.customers.get.map(_.find(_.id == SampleCustomers.printShopProId).get)

  /** The ids of the fields that show an issue. */
  private def marked(fields: FormField[?, ?]*): UIO[Set[String]] =
    ZIO.foreach(fields.toList)(f => f.issue.current.map(_.map(_ => f.id))).map(_.flatten.toSet)

  private def fillContact(c: CustomerFields.Contact, first: String, last: String, email: String): UIO[Unit] =
    ZIO.succeed {
      c.firstName.edit(first)
      c.lastName.edit(last)
      c.email.edit(email)
    }

  /** A valid business registration. */
  private def fillNova(s: CustomerCreateForm): UIO[Unit] =
    fillContact(s.contact, "Tereza", "Králová", "Tereza@AtelierNova.cz") *> ZIO.succeed {
      s.company.regNo.edit("28991125")
      s.company.name.edit("Atelier Nova s.r.o.")
      s.billing.street.edit("Vinohradská 12")
      s.billing.city.edit("Praha")
      s.billing.postalCode.edit("120 00")
    }

  private def createForm(
      state: BackofficeState,
      onCreated: CustomerId => UIO[Unit] = _ => ZIO.unit
  ): CustomerCreateForm =
    CustomerCreateForm(state, onCreated, ZIO.unit)

  "Customer commands" - {
    "suggest readable, collision-free IDs (diacritics stripped)" in {
      def company(taken: Set[String]) = suggestedId(CustomerSegment.Business, "Ateliér Nová s.r.o.", "", "", taken)
      assert(company(Set.empty) == "cust-atelier-nova-s-r-o")
      assert(company(Set("cust-atelier-nova-s-r-o")) == "cust-atelier-nova-s-r-o-2")
      assert(suggestedId(CustomerSegment.Individual, "", "Jana Černá", "", Set.empty) == "cust-jana-cerna")
    }

    "quick actions promote contacts and keep the default delivery address consistent" in {
      withState { state =>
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
      withState { state =>
        val editor = ProfileEditor(state)
        for
          c      <- sampleCustomer(state)
          _      <- editor.open(c, Section.Contacts)
          _      <- editor.addContact
          added  <- editor.extras.get.map(_.last.fields)
          _      <- fillContact(added, "Dva", "Krát", c.contact.email.value)
          _      <- editor.submit
          dupe   <- added.email.issue.current
          open   <- editor.editing.get
          _      <- ZIO.succeed(added.email.edit("dva@example.com"))
          _      <- editor.submit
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
      withState { state =>
        val editor = ProfileEditor(state)
        for
          c      <- sampleCustomer(state)
          _      <- editor.open(c, Section.Addresses)
          _      <- editor.addAddress
          added  <- editor.shipping.get.map(_.last.fields)
          _      <- editor.submit
          issues <- marked(added.all*)
        yield assert(issues == Set(added.street.id, added.city.id, added.postalCode.id))
      }
    }
  }

  "Payment terms form" - {
    "loads the current terms, notices real changes only and accepts 1–90 days and a positive limit" in {
      withState { state =>
        val form = PaymentTermsForm(state)
        for
          c     <- sampleCustomer(state)
          _     <- form.load(c.id, c.paymentTerms)
          clean <- form.form.isDirty.current
          kind  <- form.kind.get
          _     <- ZIO.succeed(form.dueDays.edit("120"))
          _     <- ZIO.succeed(form.limit.edit("0"))
          _     <- form.submit
          bad   <- marked(form.dueDays, form.limit)
          _     <- ZIO.succeed(form.dueDays.edit("45"))
          _     <- ZIO.succeed(form.limit.edit("75000,50"))
          dirty <- form.form.isDirty.current
          _     <- form.submit
          after <- sampleCustomer(state)
          saved <- form.form.isDirty.current
        yield
          assert(!clean && kind == PaymentTermsForm.Kind.Net)
          assert(bad == Set(form.dueDays.id, form.limit.id))
          assert(dirty && !saved)
          assert(
            after.paymentTerms == PaymentTerms.NetInvoice(45, Price(Money(BigDecimal("75000.50")), Currency.CZK))
          )
      }
    }
  }

  "Create customer form" - {
    "marks each invalid field with its own message and creates nothing" in {
      withState { state =>
        val session = createForm(state)
        import session.{billing, company, contact, customId}
        for
          before    <- state.customers.get
          untouched <- HtmlSnapshot.html(session.ui)
          _         <- session.submit
          empty     <- marked(session.form.fields*)
          html      <- HtmlSnapshot.html(session.ui)
          _         <- state.setLanguage(Language.Cs)
          cs        <- HtmlSnapshot.html(session.ui)
          _         <- state.setLanguage(Language.En)
          // Every field gets its own message
          _ <- fillNova(session)
          _ <- ZIO.succeed {
            company.regNo.edit("28991126")
            company.vatId.edit("DE1")
            contact.email.edit("not-an-email")
            contact.phone.edit("12")
            customId.edit("Bad ID")
          }
          _      <- session.submit
          wrong  <- ZIO.foreach(session.form.fields.toList)(f => f.issue.current.map(_.map(f.id -> _))).map(_.flatten)
          _      <- ZIO.succeed(contact.email.edit(before.head.contact.email.value))
          _      <- ZIO.succeed(customId.edit(before.head.id.value))
          taken  <- contact.email.issue.current
          usedId <- customId.issue.current
          // A foreign company has other id formats
          _       <- ZIO.succeed(company.regNo.edit("HRB 1"))
          _       <- ZIO.succeed(billing.country.edit("de"))
          foreign <- marked(company.all*)
          // A person has no company fields
          _          <- session.reset
          _          <- session.segment.set(CustomerSegment.Individual)
          _          <- session.submit
          individual <- marked(session.form.fields*)
          after      <- state.customers.get
        yield
          assert(!untouched.contains("""aria-invalid="true""""))
          assert(after.size == before.size)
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
            wrong.toMap == Map(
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
      withState { state =>
        for
          result <- Ref.make(Option.empty[CustomerId])
          session = createForm(state, id => result.set(Some(id)))
          _       <- fillNova(session)
          _       <- session.submit
          created <- result.get
          after   <- state.customers.get
          left    <- session.company.name.get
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
      withState { state =>
        for
          result <- Ref.make(Option.empty[CustomerId])
          session = createForm(state, id => result.set(Some(id)))
          all <- state.customers.get
          _   <- fillNova(session)
          _   <- ZIO.succeed(session.contact.email.edit(all.head.contact.email.value))
          // Without the customers the form cannot know that the e-mail is taken
          _      <- state.customers.set(Nil)
          _      <- session.submit
          email  <- session.contact.email.issue.current
          banner <- state.errorBanner.get
          _      <- ZIO.succeed(session.contact.email.edit("tereza@ateliernova.cz"))
          fixed  <- session.contact.email.issue.current
          _      <- ZIO.succeed(session.customId.edit(all.head.id.value))
          _      <- session.submit
          id     <- session.customId.issue.current
          made   <- result.get
        yield
          assert(made.isEmpty && banner.isEmpty)
          assert(email.contains(FieldIssue.App("adm-cust-email-registered")))
          assert(fixed.isEmpty)
          assert(id.contains(FieldIssue.App("adm-cust-id-taken")))
      }
    }

    "previews the generated ID and shows the company block to businesses only (EN & CS)" in {
      withState { state =>
        val session = createForm(state)
        for
          _    <- ZIO.succeed(session.company.name.edit("Ateliér Nová"))
          en   <- HtmlSnapshot.html(session.ui)
          _    <- state.setLanguage(Language.Cs)
          cs   <- HtmlSnapshot.html(session.ui)
          _    <- state.setLanguage(Language.En)
          _    <- session.segment.set(CustomerSegment.Individual)
          ind  <- HtmlSnapshot.html(session.ui)
          name <- session.company.name.get
          _    <- session.reset
          left <- session.form.isDirty.current
          seg  <- session.segment.get
        yield
          assert(en.contains("cust-atelier-nova"))
          assert(en.contains("Atelier Nova s.r.o.")) // company placeholder → company block shown for Business
          assert(!ind.contains("Atelier Nova s.r.o."))
          assert(noMissingKeys(en) && noMissingKeys(cs) && noMissingKeys(ind))
          assert(name == "Ateliér Nová")
          assert(!left && seg == CustomerSegment.Business)
      }
    }

    "asks for the IČO first and fills company, VAT id and billing from ARES" in {
      withState { state =>
        val session = createForm(state)
        for
          html <- HtmlSnapshot.html(session.ui)
          _    <- session.company.lookup.input("CZ 28991125") *> state.settled
          name <- session.company.name.get
          vat  <- session.company.vatId.get
          bill <- session.billing.valid.either
          _    <- session.company.lookup.input("87654334") *> state.settled
          miss <- session.company.lookup.status.get
        yield
          assert(html.indexOf("Load from ARES") < html.indexOf("Atelier Nova s.r.o.")) // IČO field precedes the name
          assert(name == "Atelier Nova s.r.o." && vat == "CZ28991125")
          assert(
            bill == Right(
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
      withState { state =>
        for
          _      <- state.selectCustomer(SampleCustomers.printShopProId)
          ui     <- CustomerManagerView.render(state)
          en     <- HtmlSnapshot.html(ui)
          _      <- state.setLanguage(Language.Cs)
          cs     <- HtmlSnapshot.html(ui)
          _      <- state.setLanguage(Language.En)
          _      <- state.selectCustomer(SampleCustomers.pendingCoId)
          pendUi <- CustomerManagerView.render(state)
          pend   <- HtmlSnapshot.html(pendUi)
        yield
          assert(en.contains("mp-kpi-row"))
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

    "keeps the input and the text of a new customer when the list changes" in {
      import AdminDomTest.*
      withState { state =>
        CustomerManagerView.render(state).map { ui =>
          HtmlSnapshot.mounted(ui) { root =>
            root.clickButton("New Customer")
            val name = root.field("cust-new-company-name")
            root.enter("cust-new-company-name", "Nova")
            state.customers.updateNow(_.drop(1))
            assert((root.field("cust-new-company-name") eq name) && name.value == "Nova")
            state.orders.unsafeSet(Nil)
            assert((root.field("cust-new-company-name") eq name) && name.value == "Nova")
          }
        }
      }
    }

    "Pricing & Terms tab shows credit usage, tier preview and agreements; editing profile saves through the state (EN & CS)" in {
      withState { state =>
        val terms  = PaymentTermsForm(state)
        val editor = ProfileEditor(state)
        for
          c      <- sampleCustomer(state)
          agrs   <- state.agreements.get
          orders <- state.orders.get
          stats = CustomerUi.orderStats(orders.filter(_.customer.customerId.contains(c.id)))
          tierRef <- VarRef.make[Option[(CustomerId, CustomerTier)]](
            CustomerTier.values.find(_ != c.tier).map(c.id -> _)
          )
          _ <- terms.load(c.id, c.paymentTerms)
          _ <- ZIO.succeed(terms.dueDays.edit("31"))
          tab = (lang: Language) =>
            CustomerCommercialTab.render(state, c, agrs, stats, tierRef, terms, canManage = true, lang)
          en <- HtmlSnapshot.html(tab(Language.En))
          _  <- state.setLanguage(Language.Cs)
          cs <- HtmlSnapshot.html(tab(Language.Cs))
          _  <- state.setLanguage(Language.En)
          // Profile tab in edit mode renders the form; saving a tag through the state records an audit entry
          dialog = ConfirmDialog.Handle()
          _      <- editor.open(c, Section.Contacts)
          editEn <- HtmlSnapshot.html(
            CustomerProfileTab
              .render(state, c, Some(Section.Contacts), editor, dialog, canManage = true, Language.En)
          )
          ok    <- state.updateCustomerProfile(currentCmd(c).copy(tags = c.tags + "vip"))
          after <- state.customers.get
        yield
          assert(en.contains("Credit usage"))
          assert(en.contains("Apply tier change"))
          assert(en.contains("Inherited from"))
          assert(en.contains("Save Payment Terms"))
          assert(cs.contains("Čerpání úvěru"))
          assert(noMissingKeys(en) && noMissingKeys(cs))
          assert(editEn.contains("mp-card-active"))
          assert(editEn.contains("Save changes"))
          assert(noMissingKeys(editEn))
          assert(ok)
          assert(after.find(_.id == c.id).exists(_.tags.contains("vip")))
      }
    }
  }
