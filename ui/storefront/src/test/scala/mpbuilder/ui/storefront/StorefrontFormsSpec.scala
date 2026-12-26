package mpbuilder.ui.storefront

import kyo.*
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.kit.form.{FieldIssue, FormField}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.storefront.i18n.StorefrontTranslations
import kyo.test.*

/** The storefront's forms: which field is marked, with what message, for invalid input and for server errors. */
class StorefrontFormsSpec extends Test[Any]:

  private type Env = Abort[Any] & Async & Scope

  private def withState[A](f: (StorefrontState, AppI18n[Language]) => A < Env): A < Env =
    for
      rt    <- SampleShowcaseRuntime.make()
      i18n  <- StorefrontTranslations.init(Language.En)
      state <- StorefrontState.init(rt.storefront, i18n)(TestFiles.storefront(rt.storefront), TestFiles.links)
      out   <- I18n.let(i18n.handle)(f(state, i18n))
    yield out

  /** A checkout of a cart with one item. */
  private def withCheckout[A](f: (StorefrontState, CheckoutSession, AppI18n[Language]) => A < Env): A < Env =
    withState { (state, i18n) =>
      for
        catalog <- state.catalogRef.get
        cat    = catalog.categories.values.find(c => c.enabled && c.presets.nonEmpty).get
        preset = cat.presets.head
        _    <- state.addPresetToCart(cat.id, preset.id)
        _    <- state.startCartCheckout
        sess <- state.checkoutSession.get.map(opt => Abort.get(opt.toRight("Expected a checkout session")))
        out  <- f(state, sess, i18n)
      yield out
    }

  private def html(ui: UI): String < Async = UI.runRender(ui).take(1).run.map(_.headMaybe.getOrElse(""))

  private def noMissingKeys(html: String): Boolean = !html.contains("‹") && !html.contains("›")

  private def issue(field: FormField[?, ?]): Option[FieldIssue] < Sync = field.issue.current

  private def fillContact(sess: CheckoutSession): Unit < Async =
    for
      _ <- sess.fullName.edit("Tereza Králová")
      _ <- sess.email.edit("tereza@ateliernova.cz")
      _ <- sess.billing.street.edit("Korunní 1")
      _ <- sess.billing.city.edit("Praha")
      _ <- sess.billing.postalCode.edit("12000")
    yield ()

  "Checkout" - {
    "submit marks every invalid field with its own message and places no order (EN & CS)" in {
      withCheckout { (state, sess, i18n) =>
        for
          clean   <- issue(sess.fullName)
          _       <- sess.email.edit("tereza@")
          _       <- sess.phone.edit("abc")
          _       <- sess.companyModeRef.set(true)
          _       <- sess.ico.edit("12345678")
          _       <- sess.billing.country.edit("Czechia")
          _       <- sess.submitOrder(state)
          _       <- state.settled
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

    "the dock counts several items (EN & CS)" in {
      withCheckout { (state, sess, i18n) =>
        for
          line <- state.cart.get.map(_.get.lines.head)
          _    <- state.updateCartLineCopies(line.lineId, 5)
          _    <- sess.refreshPreview(state)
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
          _       <- sess.submitOrder(state)
          _       <- state.settled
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
          _       <- fillContact(sess)
          opts    <- sess.optionsRef.get
          courier <- Abort.get(
            opts.flatMap(_.deliveryOptions.find(o => o.available && !o.isPickup)).toRight("Expected a courier")
          )
          _    <- sess.selectedDeliv.set(Some(courier))
          _    <- sess.selectNewShipping
          _    <- sess.submitOrder(state)
          _    <- state.settled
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
          _      <- sess.promo.edit("NOPE")
          _      <- sess.applyPromo(state)
          _      <- state.settled
          failed <- issue(sess.promo)
          alert  <- sess.errorRef.get
          _      <- sess.promo.edit("SAVE10")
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
          auth     <- SignInSession.init(state)
          _        <- state.authModalOpen.set(true)
          _        <- auth.showTab(SignInSession.Tab.Password)
          _        <- auth.email.edit("jan@")
          _        <- auth.password.edit("")
          _        <- auth.signInWithPassword
          _        <- state.settled
          email    <- issue(auth.email)
          password <- issue(auth.password)
          _        <- auth.email.edit("jan@printshoppro.cz")
          _        <- auth.password.edit("wrong")
          _        <- auth.signInWithPassword
          _        <- state.settled
          alert    <- auth.alert.get
          session  <- state.authSession.current
          en       <- html(AuthModal.render(state, auth))
          _        <- i18n.setLanguage(Language.Cs)
          cs       <- html(AuthModal.render(state, auth))
          _        <- auth.password.edit("demo1234")
          _        <- auth.signInWithPassword
          _        <- state.settled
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
          auth    <- SignInSession.init(state)
          _       <- auth.identifier.edit("nobody@example.com")
          _       <- auth.requestCode
          _       <- state.settled
          unknown <- issue(auth.identifier)
          _       <- auth.identifier.edit("jan@printshoppro.cz")
          _       <- auth.requestCode
          _       <- state.settled
          sent    <- auth.challenge.get
          _       <- auth.code.edit("12")
          _       <- auth.verifyCode
          _       <- state.settled
          short   <- issue(auth.code)
          _       <- auth.code.edit("000000")
          _       <- auth.verifyCode
          _       <- state.settled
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
          signedIn <- state.client.loginWithPassword(
            token,
            EmailAddress.unsafe("jan@printshoppro.cz"),
            NonEmptyString.unsafe("demo1234")
          )
          _        <- state.completeAuth(signedIn)
          customer <- state.currentCustomer.current.map(opt => Abort.get(opt.toRight("Expected a customer")))
          editor   <- AddressEditor.init(state)
          _        <- editor.start(customer)
          edit0    <- editor.editing.get.map(opt => Abort.get(opt.toRight("Expected an edit")))
          _        <- edit0.billing.street.edit("")
          _        <- editor.addDelivery(edit0)
          edit     <- editor.editing.get.map(opt => Abort.get(opt.toRight("Expected an edit")))
          _        <- editor.save(edit)
          _        <- state.settled
          street   <- issue(edit.billing.street)
          added    <- issue(edit.deliveries.last.city)
          open     <- editor.editing.get
          _        <- edit.billing.street.edit("Nová 5")
          _        <- edit.deliveries.last.load(customer.billingAddress)
          _        <- editor.save(edit)
          _        <- state.settled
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
