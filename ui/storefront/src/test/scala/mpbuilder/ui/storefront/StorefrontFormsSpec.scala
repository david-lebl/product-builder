package mpbuilder.ui.storefront

import cats.effect.IO
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.kit.form.{FieldIssue, FormField}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.task.Run
import mpbuilder.ui.storefront.i18n.StorefrontTranslations
import mpbuilder.testkit.CESpec
import mpbuilder.ui.kit.dsl.*
import org.scalajs.dom

/** The storefront's forms: which field is marked, with what message, for invalid input and for server errors. */
class StorefrontFormsSpec extends CESpec:

  private def withState[A](f: (StorefrontState, AppI18n[Language]) => IO[A]): IO[A] =
    for
      rt    <- SampleShowcaseRuntime.make()
      i18n  <- StorefrontTranslations.init(Language.En)
      state <- StorefrontState.init(rt.storefront, i18n)(TestFiles.storefront(rt.storefront), TestFiles.links).scoped
      out   <- f(state, i18n)
    yield out

  /** A checkout of a cart with one item. */
  private def withCheckout[A](f: (StorefrontState, CheckoutSession, AppI18n[Language]) => IO[A]): IO[A] =
    withState { (state, i18n) =>
      for
        catalog <- state.catalogRef.get
        cat    = catalog.categories.values.find(c => c.enabled && c.presets.nonEmpty).get
        preset = cat.presets.head
        _    <- state.addPresetToCart(cat.id, preset.id)
        _    <- state.startCartCheckout
        sess <- state.checkoutSession.get.map(_.get)
        out  <- f(state, sess, i18n)
      yield out
    }

  private def html(ui: UI): IO[String] = HtmlSnapshot.html(ui)

  private def noMissingKeys(html: String): Boolean = !html.contains("‹") && !html.contains("›")

  private def issue(field: FormField[?, ?]): IO[Option[FieldIssue]] = field.issue.current

  private def fillContact(sess: CheckoutSession): IO[Unit] =
    for
      _ <- IO(sess.fullName.edit("Tereza Králová"))
      _ <- IO(sess.email.edit("tereza@ateliernova.cz"))
      _ <- IO(sess.billing.street.edit("Korunní 1"))
      _ <- IO(sess.billing.city.edit("Praha"))
      _ <- IO(sess.billing.postalCode.edit("12000"))
    yield ()

  "Checkout" - {
    "submit marks every invalid field with its own message and places no order (EN & CS)" in {
      withCheckout { (state, sess, i18n) =>
        for
          clean   <- issue(sess.fullName)
          _       <- IO(sess.email.edit("tereza@"))
          _       <- IO(sess.phone.edit("abc"))
          _       <- sess.companyModeRef.set(true)
          _       <- IO(sess.ico.edit("12345678"))
          _       <- IO(sess.billing.country.edit("Czechia"))
          _       <- sess.submitOrder
          name    <- issue(sess.fullName)
          email   <- issue(sess.email)
          phone   <- issue(sess.phone)
          company <- issue(sess.companyName)
          country <- issue(sess.billing.country)
          street  <- issue(sess.billing.street)
          conf    <- sess.confirmationRef.get
          en      <- html(CheckoutView.render(state, sess))
          _       <- i18n.setLanguage(Language.Cs)
          cs      <- html(CheckoutView.render(state, sess))
        yield
          assert(clean.isEmpty)
          assert(name.contains(FieldIssue.Required))
          assert(email.contains(FieldIssue.InvalidEmail))
          assert(phone.isDefined)
          assert(company.contains(FieldIssue.Required))
          assert(country.contains(FieldIssue.App("address-country-invalid")))
          assert(street.contains(FieldIssue.Required))
          assert(conf.isEmpty)
          assert(en.contains("aria-invalid=\"true\"") && en.contains("Enter a two-letter country code"))
          assert(cs.contains("Zadejte dvoupísmenný kód země"))
          assert(noMissingKeys(en) && noMissingKeys(cs))
      }
    }

    "typing keeps every input on the page, whatever else changes meanwhile (EN & CS)" in {
      withCheckout { (state, sess, i18n) =>
        IO(HtmlSnapshot.mounted(CheckoutView.render(state, sess)) { root =>
          def field(id: String) = root.querySelector(s"#$id").asInstanceOf[dom.html.Input]
          val ids    = Seq("checkout-name", "checkout-email", "checkout-bill-street", "checkout-promo", "checkout-note")
          val before = ids.map(field)
          val name   = field("checkout-name")
          name.value = "Tereza"
          name.dispatchEvent(new dom.Event("input", new dom.EventInit { bubbles = true }))
          sess.previewRef.setNow(None)
          sess.selectedPay.setNow(mpbuilder.ordering.PaymentMethod.Card)
          sess.errorRef.setNow(Some(FieldIssue.App("checkout-failed")))
          sess.dockExpanded.setNow(true)
          Run.now(i18n.setLanguage(Language.Cs))
          assert(ids.map(field).zip(before).forall(_ eq _))
          assert(field("checkout-name").value == "Tereza" && sess.fullName.now() == "Tereza")
        })
      }
    }

    "the dock counts several items (EN & CS)" in {
      withCheckout { (state, sess, i18n) =>
        for
          line <- state.cart.get.map(_.get.lines.head)
          _    <- state.updateCartLineCopies(line.lineId, 5)
          _    <- sess.refreshPreview
          en   <- html(CheckoutView.render(state, sess))
          _    <- i18n.setLanguage(Language.Cs)
          cs   <- html(CheckoutView.render(state, sess))
        yield assert(en.contains("5 items") && cs.contains("5 položek"))
      }
    }

    "fields that are not shown are not checked: company and shipping" in {
      withCheckout { (state, sess, _) =>
        for
          _       <- fillContact(sess)
          _       <- sess.submitOrder
          company <- issue(sess.companyName)
          ship    <- issue(sess.shipping.street)
          conf    <- sess.confirmationRef.get
        yield
          assert(company.isEmpty && ship.isEmpty)
          assert(conf.isDefined)
      }
    }

    "a different shipping address is checked on its own fields" in {
      withCheckout { (state, sess, _) =>
        for
          _    <- fillContact(sess)
          opts <- sess.optionsRef.get
          courier = opts.flatMap(_.deliveryOptions.find(o => o.available && !o.isPickup)).get
          _    <- sess.selectedDeliv.set(Some(courier))
          _    <- sess.selectNewShipping
          _    <- sess.submitOrder
          ship <- issue(sess.shipping.street)
          bill <- issue(sess.billing.street)
          conf <- sess.confirmationRef.get
        yield
          assert(ship.contains(FieldIssue.Required))
          assert(bill.isEmpty && conf.isEmpty)
      }
    }

    "an unknown promo code is reported at the promo field, not in the alert" in {
      withCheckout { (state, sess, _) =>
        for
          _      <- IO(sess.promo.edit("NOPE"))
          _      <- sess.applyPromo
          failed <- issue(sess.promo)
          alert  <- sess.errorRef.get
          _      <- IO(sess.promo.edit("SAVE10"))
          again  <- issue(sess.promo)
        yield
          assert(failed.contains(FieldIssue.App("promo-error-unknown", Map("code" -> "NOPE"))))
          assert(alert.isEmpty)
          assert(again.isEmpty)
      }
    }
  }

  "Cart" - {
    "an unknown promo code gives an issue for the field and leaves the cart alone; a valid one is applied" in {
      withCheckout { (state, _, _) =>
        for
          unknown <- state.applyCartPromo("NOPE")
          before  <- state.cart.get
          alert   <- state.cartError.get
          valid   <- state.applyCartPromo("SAVE10")
          after   <- state.cart.get
        yield
          assert(unknown.contains(FieldIssue.App("promo-error-unknown", Map("code" -> "NOPE"))))
          assert(before.exists(cart => cart.lines.nonEmpty && cart.appliedPromo.isEmpty))
          assert(alert.isEmpty && valid.isEmpty)
          assert(after.exists(_.appliedPromoCode.contains("SAVE10")))
      }
    }
  }

  "Sign in" - {
    "by password marks an invalid e-mail and a missing password; wrong credentials go to the alert (EN & CS)" in {
      withState { (state, i18n) =>
        for
          auth     <- IO(SignInSession(state))
          _        <- state.authModalOpen.set(true)
          _        <- auth.showTab(SignInSession.Tab.Password)
          _        <- IO(auth.email.edit("jan@"))
          _        <- IO(auth.password.edit(""))
          _        <- auth.signInWithPassword
          email    <- issue(auth.email)
          password <- issue(auth.password)
          _        <- IO(auth.email.edit("jan@printshoppro.cz"))
          _        <- IO(auth.password.edit("wrong"))
          _        <- auth.signInWithPassword
          alert    <- auth.alert.get
          session  <- state.authSession.current
          en       <- html(AuthModal.render(state, auth))
          _        <- i18n.setLanguage(Language.Cs)
          cs       <- html(AuthModal.render(state, auth))
          _        <- IO(auth.password.edit("demo1234"))
          _        <- auth.signInWithPassword
          signedIn <- state.authSession.current
          open     <- state.authModalOpen.get
        yield
          assert(email.contains(FieldIssue.InvalidEmail))
          assert(password.contains(FieldIssue.Required))
          assert(alert.contains(FieldIssue.App("auth-error-credentials")))
          assert(session.isEmpty)
          assert(en.contains("Wrong e-mail or password.") && cs.contains("Nesprávný e-mail nebo heslo."))
          assert(noMissingKeys(en) && noMissingKeys(cs))
          assert(signedIn.isDefined && !open)
      }
    }

    "by code reports an unknown account at the identifier and a wrong code at the code field" in {
      withState { (state, _) =>
        for
          auth    <- IO(SignInSession(state))
          _       <- IO(auth.identifier.edit("nobody@example.com"))
          _       <- auth.requestCode
          unknown <- issue(auth.identifier)
          _       <- IO(auth.identifier.edit("jan@printshoppro.cz"))
          _       <- auth.requestCode
          sent    <- auth.challenge.get
          _       <- IO(auth.code.edit("12"))
          _       <- auth.verifyCode
          short   <- issue(auth.code)
          _       <- IO(auth.code.edit("000000"))
          _       <- auth.verifyCode
          wrong   <- issue(auth.code)
          alert   <- auth.alert.get
        yield
          assert(unknown.contains(FieldIssue.App("auth-error-no-account")))
          assert(sent.isDefined)
          assert(short.contains(FieldIssue.App("auth-error-code-format")))
          assert(wrong.exists {
            case FieldIssue.App("auth-error-code-wrong", args) => args.contains("count")
            case _                                             => false
          })
          assert(alert.isEmpty)
      }
    }
  }

  "Account addresses" - {
    "each invalid field is marked, and valid ones are saved and close the editor" in {
      withState { (state, _) =>
        for
          token    <- state.sessionToken
          signedIn <- state.client
            .loginWithPassword(
              token,
              EmailAddress.unsafe("jan@printshoppro.cz"),
              NonEmptyString.unsafe("demo1234")
            )
            .ok
          _        <- state.completeAuth(signedIn)
          customer <- state.currentCustomer.current.map(_.get)
          editor   <- IO(AddressEditor(state))
          _        <- editor.start(customer)
          edit0    <- editor.editing.get.map(_.get)
          _        <- IO(edit0.billing.street.edit(""))
          _        <- editor.addDelivery
          edit     <- editor.editing.get.map(_.get)
          _        <- editor.save(edit)
          street   <- issue(edit.billing.street)
          added    <- issue(edit.deliveries.last.city)
          open     <- editor.editing.get
          _        <- IO(edit.billing.street.edit("Nová 5"))
          _        <- edit.deliveries.last.load(customer.billingAddress)
          _        <- editor.save(edit)
          closed   <- editor.editing.get
          saved    <- state.currentCustomer.current
        yield
          assert(street.contains(FieldIssue.Required))
          assert(added.contains(FieldIssue.Required))
          assert(open.isDefined && closed.isEmpty)
          assert(saved.exists(_.billingAddress.street.value == "Nová 5"))
          assert(saved.exists(_.shippingAddresses.size == customer.shippingAddresses.size + 1))
      }
    }
  }
end StorefrontFormsSpec
