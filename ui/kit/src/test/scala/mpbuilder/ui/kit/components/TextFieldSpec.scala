package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.testkit.CESpec
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.KitDomTest.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.Locale
import mpbuilder.ui.kit.state.Ref
import mpbuilder.ui.kit.task.Run

class TextFieldSpec extends CESpec:

  private def email = FormField.text("email", Rule.email)

  "TextField" - {
    "label, help and tooltip are linked to the input" in {
      val field = TextField(email, "E-mail")(_.email, _.required, _.help := "For the invoice", _.tooltip := "Private")
      HtmlSnapshot.mounted(field) { root =>
        val in = root.input("#email")
        assert(root.textOf("label[for=email]") == "E-mail*")
        assert(in.getAttribute("aria-describedby") == "email-msg email-tip")
        assert(in.getAttribute("aria-required") == "true")
        assert(in.`type` == "email")
        assert(root.textOf("#email-msg") == "For the invoice")
        assert(root.textOf("#email-tip") == "Private")
      }
    }

    "an error takes the place of the help text after leaving the field" in {
      val port = email
      HtmlSnapshot.mounted(TextField(port, "E-mail")(_.help := "Help")) { root =>
        val before = root.input("#email")
        root.enter("#email", "ja")
        assert(before.getAttribute("aria-invalid") == "false")
        root.leave("#email")
        assert(before.getAttribute("aria-invalid") == "true")
        assert(root.textOf("#email-msg").startsWith("Enter an e-mail address"))
        root.enter("#email", "ja@example.com")
        assert(root.textOf("#email-msg") == "Help")
        assert(root.input("#email") eq before)
        assert(port.now() == "ja@example.com")
      }
    }

    "errors follow the language" in {
      val port = email
      Run.now(port.fail(FieldIssue.App("taken", Map("who" -> "eva"))))
      HtmlSnapshot.mounted(TextField(port, "E-mail")(_.keepHelp, _.help := "Help")) { root =>
        assert(root.textOf(".mp-field-msg") == "eva is taken")
        i18n.language.setNow(Locale("cs"))
        assert(root.textOf(".mp-field-msg") == "eva je obsazeno")
        i18n.language.setNow(Locale("en"))
        assert(root.has(".mp-field-help"))
      }
    }

    "the clear button shows only while there is something to clear" in {
      val port   = FormField.text("name", Rule.text, "Jana")
      val locked = Ref.make(false)
      HtmlSnapshot.mounted(TextField(port, "Name")(_.clearable, _.readOnly <-- locked)) { root =>
        assert(root.has(".mp-input-clear"))
        locked.setNow(true)
        assert(!root.has(".mp-input-clear"))
        locked.setNow(false)
        root.click(".mp-input-clear")
        assert(port.now() == "")
        assert(root.input("#name").value == "")
        assert(!root.has(".mp-input-clear"))
      }
    }

    "a message colours the box, an error is stronger" in {
      val port = FormField.text("ico", Rule.required, "1")
      val ui   = TextField(port, "IČO")(_.message := Some(FieldMessage(MessageTone.Success, "Found")))
      HtmlSnapshot.mounted(ui) { root =>
        assert(root.input("#ico").getAttribute("data-tone") == "success")
        assert(root.textOf("#ico-msg") == "Found")
        port.blur()
        root.enter("#ico", "")
        assert(root.textOf("#ico-msg") == "This field is required")
      }
    }

    "an edit the owner refuses is undone in the input" in {
      val kept = Ref.make("a")
      val port = FieldPort.of("x", kept.signal)(v => if v.length > 1 then cats.effect.IO.unit else kept.set(v))
      HtmlSnapshot.mounted(TextField(port, "X")()) { root =>
        root.enter("#x", "ab")
        assert(root.input("#x").value == "a")
        root.enter("#x", "b")
        assert(root.input("#x").value == "b")
      }
    }

    "Laminar modifiers go to the input, and the counter counts" in {
      val port = FormField.text("note", Rule.text, "12345")
      val ui   = TextField(port, "Note")(_.counter := 5, _.icon := Icon.Tag, autoComplete := "off", maxLength := 9)
      HtmlSnapshot.mounted(ui) { root =>
        assert(root.input("#note").getAttribute("autocomplete") == "off")
        assert(root.input("#note").maxLength == 9)
        assert(root.textOf(".mp-field-count-near") == "5 / 5")
        root.enter("#note", "123456")
        assert(root.textOf(".mp-field-count-over") == "6 / 5")
      }
    }
  }

  "InputFormat" - {
    "keeps the caret behind the same character" in {
      assert(InputFormat.digits("1a2", 2) == ("12", 1))
      val zip = InputFormat.mask("999 99")
      assert(zip("12000", 5) == ("120 00", 6))
      assert(zip("1320 00", 2) == ("132 00", 2))
      assert(zip("120 ", 4) == ("120", 3))
      assert(zip.format("CZ 120-00 x") == "120 00")
    }
  }

  "Tooltip" - {
    "Escape hides it and leaves other handlers alone" in {
      HtmlSnapshot.mounted(Tooltip.hint("tip", "Why")) { root =>
        root.press("#tip-btn", "Escape")
        assert(root.has(".mp-tooltip-dismissed"))
      }
    }
  }
