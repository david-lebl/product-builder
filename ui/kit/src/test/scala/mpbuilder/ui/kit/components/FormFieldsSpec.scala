package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.Locale
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.validation.*
import mpbuilder.ui.testkit.Dom
import org.scalajs.dom
import zio.*

object FormFieldsSpec extends ZSpec:

  "TextField" - {
    "renders label, required marker, tooltip, helper text, replaces helper on error, and supports clear button" in {
      val model = FieldModel.static("", Validator.required("Name is required"), mode = ValidateMode.OnBlurThenLive)
      val node  = TextField.bound(
        model = model,
        label = Some(span("Full name")),
        placeholder = Val("Jane Doe"),
        required = true,
        tooltip = Some(Val("Legal name as shown on invoices")),
        helperText = Some(span("Used on receipts")),
        leadingIcon = Some(Icon.User),
        clearable = true
      )
      for
        page <- Dom.mount(node)
        html0 = page.html
        _     <- page.fill("input", "Alice")
        html1 = page.html
        _     <- page.click("button.mp-field-clear")
        afterClear <- model.get
        valid      <- model.validate
        htmlErr    = page.html
        _     <- page.fill("input", "Bob")
        htmlFixed  = page.html
      yield
        assert(html0.contains("Full name"))
        assert(html0.contains("mp-field-required"))
        assert(html0.contains("Legal name as shown on invoices"))
        assert(html0.contains("Used on receipts"))
        assert(!html0.contains("mp-field-clear"), "clear button hidden when empty")
        assert(html1.contains("mp-field-clear"), "clear button appears when non-empty")
        assert(afterClear == "")
        assert(!valid)
        assert(htmlErr.contains("mp-input-box-invalid"))
        assert(htmlErr.contains("aria-invalid=\"true\""))
        assert(htmlErr.contains("Name is required"))
        assert(!htmlErr.contains("Used on receipts"), "error replaces helper text by default")
        assert(!htmlFixed.contains("mp-input-box-invalid"), "error clears live once fixed")
        assert(htmlFixed.contains("Used on receipts"), "helper text returns when error clears")
    }

    "hides clear button in read-only and disabled modes" in {
      val ref = VarRef("Locked value")
      for
        roHtml  <- Dom.renderHtml(TextField.of(ref, clearable = true, readOnly = Val(true)))
        disHtml <- Dom.renderHtml(TextField.of(ref, clearable = true, disabled = Val(true)))
      yield
        assert(roHtml.contains("mp-input-box-readonly"))
        assert(!roHtml.contains("mp-field-clear"))
        assert(disHtml.contains("mp-input-box-disabled"))
        assert(!disHtml.contains("mp-field-clear"))
    }
  }

  "PasswordField & SearchField" - {
    "PasswordField toggles between password and text input types" in {
      val ref = VarRef("secret123")
      for
        page <- Dom.mount(PasswordField.of(ref, label = Some(span("Password"))))
        h0 = page.html
        _ <- page.click("button.mp-password-toggle")
        h1 = page.html
        _ <- page.click("button.mp-password-toggle")
        h2 = page.html
      yield
        assert(h0.contains("type=\"password\""))
        assert(h1.contains("type=\"text\""))
        assert(h2.contains("type=\"password\""))
    }

    "SearchField clears on Escape and clear button" in {
      val ref = VarRef("business cards")
      for
        page <- Dom.mount(SearchField.of(ref, placeholder = Val("Search catalog...")))
        h0 = page.html
        _ <- ZIO.succeed {
          val el = page.get("input")
          el.dispatchEvent(new dom.KeyboardEvent("keydown", new dom.KeyboardEventInit { key = "Escape"; bubbles = true }))
        } *> Dom.idle
        afterEsc <- ref.get
      yield
        assert(h0.contains("role=\"searchbox\""))
        assert(h0.contains("mp-field-clear"))
        assert(afterEsc == "")
    }
  }

  "TextArea" - {
    "shows live character counter and validation error" in {
      val model = FieldModel.static("Hello", Validator.maxLength(10, "Too long"), mode = ValidateMode.Live)
      for
        page <- Dom.mount(
          TextArea.bound(model, label = Some(span("Notes")), maxLength = Some(10), showCounter = true, clearable = true)
        )
        h0 = page.html
        _ <- page.fill("textarea", "12345678901")
        h1 = page.html
      yield
        assert(h0.contains("5 / 10"))
        assert(h1.contains("11 / 10"))
        assert(h1.contains("mp-field-counter-over"))
        assert(h1.contains("Too long"))
        assert(h1.contains("mp-input-box-invalid"))
    }
  }

  "NumberField" - {
    "never renders type=number, validates range inline, and steps with +/- buttons" in {
      val qty = VarRef(10)
      for
        page <- Dom.mount(
          NumberField.intOf(
            ref = qty,
            label = Some(span("Quantity")),
            min = Some(1),
            max = Some(50),
            step = 5,
            stepButtons = true,
            unit = Some("pcs")
          )
        )
        h0 = page.html
        _ <- page.click("button.mp-field-step-inc")
        v1 <- qty.get
        _ <- page.click("button.mp-field-step-dec")
        v2 <- qty.get
        _ <- page.fill("input", "999")
        hOob = page.html
        vOob <- qty.get
        _ <- page.fill("input", "25")
        hOk = page.html
        vOk <- qty.get
      yield
        assert(!h0.contains("type=\"number\""))
        assert(h0.contains("pcs"))
        assert(v1 == 15)
        assert(v2 == 10)
        assert(hOob.contains("mp-input-box-invalid"))
        assert(hOob.contains("Must be between 1 and 50"))
        assert(vOob == 10, "invalid value does not corrupt the typed VarRef")
        assert(!hOk.contains("mp-input-box-invalid"))
        assert(vOk == 25)
    }

    "decimalOf accepts Czech comma decimals and unit suffix" in {
      val w = VarRef(BigDecimal("210"))
      for
        page <- Dom.mount(
          NumberField.decimalOf(w, min = Some(BigDecimal(10)), max = Some(BigDecimal(500)), unit = Some("mm"))
        )
        _ <- page.fill("input", "297,5")
        v <- w.get
      yield assert(v == BigDecimal("297.5"))
    }
  }

  "SelectField" - {
    "binds typed options and updates selection" in {
      val ref = VarRef("CZK")
      val opts = List(
        SelectField.OptionItem("CZK", "Czech Koruna"),
        SelectField.OptionItem("EUR", "Euro"),
        SelectField.OptionItem("USD", "US Dollar")
      )
      for
        page <- Dom.mount(SelectField.of(ref, opts, label = Some(span("Currency")), locale = Val(Locale("en"))))
        _ <- page.fill("select", "1")
        v <- ref.get
      yield assert(v == "EUR")
    }
  }
