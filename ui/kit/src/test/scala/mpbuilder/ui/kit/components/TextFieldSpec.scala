package mpbuilder.ui.kit.components

import kyo.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n

class TextFieldSpec extends KitTest:

  "TextField" - {
    "links label, tooltip and message to the input" in {
      for
        given AppI18n[Locale] <- initI18n
        email                 <- FormField.text("email", Rule.email)
        out                   <- html(
          TextField(email, "E-mail").required
            .help("For the invoice")
            .tooltip("We never share it")
            .placeholder("a@b.cz")
            .ui
        )
      yield
        val in = tag(out, "email")
        assert(out.contains("""for="email""""))
        assert(in.contains("""aria-describedby="email-msg email-tip""""))
        assert(in.contains("""aria-required="true"""") && in.contains("""aria-invalid="false""""))
        assert(in.contains("""placeholder="a@b.cz""""))
        assert(tag(out, "email-msg").contains("""aria-live="polite""""))
        assert(tag(out, "email-tip").contains("""role="tooltip""""))
        assert(out.contains("For the invoice"))
    }

    "shows the issue instead of the help text, in the current language" in {
      for
        given AppI18n[Locale] <- initI18n
        i18n = summon[AppI18n[Locale]]
        email <- FormField.text("email", Rule.email)
        ui = TextField(email, "E-mail").help("For the invoice").ui
        _     <- email.blur
        en    <- html(ui)
        _     <- i18n.setLanguage(Locale("cs"))
        cs    <- html(ui)
        _     <- email.fail(FieldIssue.App("taken", Map("who" -> "Eva")))
        taken <- html(ui)
      yield
        assert(tag(en, "email").contains("""aria-invalid="true""""))
        assert(en.contains("This field is required") && !en.contains("For the invoice"))
        assert(cs.contains("Toto pole je povinné"))
        assert(taken.replaceAll("[\u2068\u2069]", "").contains("Už používá Eva"))
    }

    "keepHelp shows both; a message shows until there is an issue" in {
      val found = FieldMessage(MessageTone.Success, "Company found")
      for
        given AppI18n[Locale] <- initI18n
        id                    <- FormField.text("ico", Rule.required, "123")
        ui = TextField(id, "IČO").help("8 digits").keepHelp.message(Signal.initConst(Some(found))).ui
        ok  <- html(ui)
        _   <- id.edit("").andThen(id.blur)
        bad <- html(ui)
      yield
        assert(ok.contains("Company found") && ok.contains("8 digits"))
        assert(tag(ok, "ico").contains("""data-tone="success""""))
        assert(!bad.contains("Company found") && bad.contains("This field is required") && bad.contains("8 digits"))
    }

    "the clear button shows only for an editable value and never submits a form" in {
      def clears(out: String) = out.contains("Clear: Name")
      for
        given AppI18n[Locale] <- initI18n
        name                  <- FormField.text("name", Rule.text)
        field = TextField(name, "Name").clearable
        empty    <- html(field.ui)
        _        <- name.edit("Jana")
        filled   <- html(field.ui)
        readOnly <- html(field.readOnly(true).ui)
        disabled <- html(field.disabled(true).ui)
      yield
        assert(!clears(empty) && clears(filled) && !clears(readOnly) && !clears(disabled))
        assert(filled.contains("""data-kyo-prop-type="button""""))
        assert(tag(readOnly, "name").contains(" readonly") && tag(disabled, "name").contains(" disabled"))
    }

    "kinds, autofill, addons, counter and hidden label" in {
      for
        given AppI18n[Locale] <- initI18n
        phone                 <- FormField.text("phone", Rule.phone, "601 234 567")
        out                   <- html(
          TextField(phone, "Phone").phone.hideLabel.icon(Icon.Phone).prefix("+420").autocomplete("tel").counter(10).ui
        )
      yield
        val in = tag(out, "phone")
        assert(in.contains("""type="tel"""") && in.contains("""data-kyo-prop-autocomplete="tel""""))
        assert(in.contains("""aria-label="Phone"""") && !out.contains("<label"))
        assert(out.contains("+420"))
        assert(out.contains("11 / 10") && out.contains("mp-field-count-over"))
    }

    "autoFocus asks for the focus when the field appears" in {
      for
        given AppI18n[Locale] <- initI18n
        name                  <- FormField.text("name", Rule.text)
        plain                 <- html(TextField(name, "Name").ui)
        focused               <- html(TextField(name, "Name").autoFocus.ui)
      yield assert(!tag(plain, "name").contains("focus-auto") && tag(focused, "name").contains("data-kyo-focus-auto"))
    }

    "the control is the only element of its region" in {
      for
        given AppI18n[Locale] <- initI18n
        name                  <- FormField.text("name", Rule.text)
        out                   <- html(TextField(name, "Name").icon(Icon.User).clearable.loading(true).ui)
      yield assert("""<!--kyo-rs:[^>]*--><input[^>]*><!--kyo-re:""".r.findFirstIn(out).isDefined)
    }
  }
