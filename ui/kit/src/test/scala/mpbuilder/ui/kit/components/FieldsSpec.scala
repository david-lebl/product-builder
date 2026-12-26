package mpbuilder.ui.kit.components

import cats.effect.IO
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.testkit.CESpec
import mpbuilder.ui.kit.components.KitDomTest.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.state.Ref
import org.scalajs.dom

class FieldsSpec extends CESpec:

  "PasswordField shows and hides the text in the same input" in {
    val port = FormField.text("pw", Rule.required)
    HtmlSnapshot.mounted(PasswordField(port, "Password")(_.newPassword)) { root =>
      val in = root.input("#pw")
      assert(in.`type` == "password" && in.getAttribute("autocomplete") == "new-password")
      root.enter("#pw", "abc")
      assert(root.el[dom.Element]("#pw ~ button").getAttribute("aria-label") == "Show password")
      root.click("#pw ~ button")
      assert(in.`type` == "text" && in.value == "abc")
      assert(root.el[dom.Element]("#pw ~ button").getAttribute("aria-label") == "Hide password")
      root.click("#pw ~ button")
      assert(in.`type` == "password" && (root.input("#pw") eq in) && port.now() == "abc")
    }
  }

  "SearchField" - {
    "is cleared by Escape and by its button" in {
      val query = Ref.make("flyers")
      HtmlSnapshot.mounted(SearchField(FieldPort.over("q", query), "Search")()) { root =>
        assert(root.input("#q").getAttribute("aria-label") == "Search" && !root.has("label"))
        val _ = root.press("#q", "Escape")
        assert(query.now() == "" && root.input("#q").value == "" && !root.has("#q ~ button"))
        root.enter("#q", "x")
        root.click("#q ~ button")
        assert(query.now() == "" && root.input("#q").value == "")
      }
    }

    "leaves Escape to the dialog around it once it is empty" in {
      val query   = Ref.make("flyers")
      var escapes = 0
      HtmlSnapshot.mounted(
        div(onKeyDown --> (_ => escapes += 1), SearchField(FieldPort.over("q", query), "Search")())
      ) { root =>
        val _ = root.press("#q", "Escape")
        assert(escapes == 0)
        val _ = root.press("#q", "Escape")
        assert(escapes == 1)
      }
    }

    "runs a search on Enter" in {
      val query = Ref.make("flyers")
      val runs  = Ref.make(0)
      HtmlSnapshot.mounted(SearchField(FieldPort.over("q", query), "Search")(onEnter.run(runs.update(_ + 1)))) { root =>
        val _ = root.press("#q", "Enter")
        val _ = root.press("#q", "a")
        assert(runs.now() == 1)
      }
    }
  }

  "TextArea counts characters and takes code" in {
    val port = FormField.text("note", Rule.text, "abc")
    HtmlSnapshot.mounted(TextArea(port, "Note")(_.rows := 5, _.counter := 4, _.code)) { root =>
      val area = root.el[dom.HTMLTextAreaElement]("#note")
      assert(area.value == "abc" && area.rows == 5 && root.textOf(".mp-field-count") == "3 / 4")
      root.enter("#note", "abcde")
      assert(root.has(".mp-field-count-over") && port.now() == "abcde")
      assert(root.has("#note.mp-input-code"))
    }
  }

  "NumberField" - {
    "drops letters and steps within its limits" in {
      val port = FormField.text("n", Rule.int(), "100")
      HtmlSnapshot.mounted(NumberField(port, "Quantity")(_.whole, _.step(50, min = 50))) { root =>
        root.enter("#n", "1a0x0,")
        assert(port.now() == "100" && root.input("#n").value == "100")
        root.click(".mp-input-steps button:last-child")
        assert(port.now() == "150")
        assert(!root.press("#n", "ArrowDown") && port.now() == "100")
        (1 to 3).foreach(_ => root.click(".mp-input-steps button:first-child"))
        assert(port.now() == "50" && root.input("#n").value == "50")
      }
    }

    "keeps a decimal comma, and arrowStep has no buttons" in {
      val port = FormField.text("n", Rule.decimal(), "1,5")
      HtmlSnapshot.mounted(NumberField(port, "Width")(_.arrowStep(0.5))) { root =>
        val _ = root.press("#n", "ArrowUp")
        assert(port.now() == "2")
        val _ = root.press("#n", "ArrowDown")
        assert(!root.has(".mp-input-steps"))
      }
    }

    "does not step while read-only, nor from a text that is not a number" in {
      val fixed  = FormField.text("n", Rule.int(), "5")
      val broken = FormField.text("m", Rule.int(), "-")
      HtmlSnapshot.mounted(
        UI.fragment(
          NumberField(fixed, "A")(_.step(1), _.readOnly := true),
          NumberField(broken, "B")(_.negative, _.step(1))
        )
      ) { root =>
        val _ = root.press("#n", "ArrowUp")
        val _ = root.press("#m", "ArrowUp")
        assert(fixed.now() == "5" && broken.now() == "-" && !root.has("#n ~ .mp-input-steps"))
      }
    }
  }

  "SelectField" - {
    def choose(root: dom.Element, selector: String, key: String): Unit =
      val e = root.el[dom.HTMLSelectElement](selector)
      e.value = key
      val _ = e.dispatchEvent(new dom.Event("change"))

    "passes typed values and follows its port" in {
      val port = FormField("s", 2, Rule.any[Int])
      HtmlSnapshot.mounted(SelectField(port, "Number")(Seq(1, 2, 3), n => s"No. $n")()) { root =>
        val e = root.el[dom.HTMLSelectElement]("#s")
        assert(e.options.length == 3 && e.selectedIndex == 1)
        choose(root, "#s", "2")
        assert(port.now() == 3)
        port.edit(1)
        assert(e.selectedIndex == 0)
      }
    }

    "starts empty when optional, and keeps the choice when the options change" in {
      val port    = FormField("s", Option.empty[Int], Rule.chosen[Int])
      val offered = Var(Seq(1, 2, 3))
      HtmlSnapshot.mounted(SelectField.optional(port, "Number")(offered.signal, n => s"No. $n")(_.required)) { root =>
        val e = root.el[dom.HTMLSelectElement]("#s")
        assert(e.options.length == 4 && e.selectedIndex == 0 && e.options(0).textContent == "Choose…")
        root.leave("#s")
        assert(e.getAttribute("aria-invalid") == "true")
        choose(root, "#s", "3")
        assert(port.now() == Some(3) && e.getAttribute("aria-invalid") == "false")
        offered.set(Seq(3, 4))
        assert(e.options(e.selectedIndex).textContent == "No. 3")
        offered.set(Seq(4))
        assert(e.value == "" && port.now() == Some(3))
      }
    }

    "shows the old choice again when the owner refuses a new one" in {
      val port = FieldPort.of("s", Val(1))(_ => IO.unit)
      HtmlSnapshot.mounted(SelectField(port, "Number")(Seq(1, 2), _.toString)()) { root =>
        choose(root, "#s", "1")
        assert(root.el[dom.HTMLSelectElement]("#s").value == "0")
      }
    }

    "a read-only one is an input, and becomes a select again" in {
      val port  = FormField("s", 2, Rule.any[Int])
      val fixed = Var(true)
      HtmlSnapshot.mounted(SelectField(port, "Number")(Seq(1, 2), n => s"No. $n")(_.readOnly <-- fixed.signal)) {
        root =>
          assert(root.el[dom.Element]("#s").tagName == "INPUT" && root.input("#s").value == "No. 2")
          fixed.set(false)
          assert(root.el[dom.HTMLSelectElement]("#s").selectedIndex == 1)
      }
    }
  }

  "FormLayout and ErrorSummary" - {
    "a refused submit lists the fields until they are correct" in {
      val name   = FormField.text("name", Rule.required)
      val email  = FormField.text("mail", Rule.email)
      val form   = Form(name, email)
      val sent   = Ref.make(List.empty[(String, String)])
      def submit = form.submit(for n <- name.valid; e <- email.valid yield (n, e))(v => sent.update(v :: _))
      HtmlSnapshot.mounted(
        FormLayout.form(submit)(
          ErrorSummary(form)(name -> "Name", email -> "E-mail"),
          TextField(name, "Name")(),
          TextField(email, "E-mail")(_.email),
          Button("Save")(_.submit, idAttr := "save")
        )
      ) { root =>
        assert(!root.has(".mp-error-summary"))
        root.click("#save")
        assert(root.el[dom.Element](".mp-error-summary-list").children.length == 2)
        assert(root.textOf(".mp-error-summary-name") == "Name")
        root.click(".mp-error-summary li:nth-child(2) button")
        assert(dom.document.activeElement.id == "mail")
        root.enter("#name", "Jana")
        assert(root.el[dom.Element](".mp-error-summary-list").children.length == 1)
        root.enter("#mail", "a@b.cz")
        assert(!root.has(".mp-error-summary") && sent.now().isEmpty)
        root.click("#save")
        assert(sent.now() == List("Jana" -> "a@b.cz"))
      }
    }
  }
end FieldsSpec
