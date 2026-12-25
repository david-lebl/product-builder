package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{Button as _, TextArea as _, *}
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.KitI18n
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.testkit.Dom
import org.scalajs.dom
import zio.*

object InputFieldsSpec extends ZSpec:

  private def inputOf(page: Dom.Page, id: String): dom.HTMLInputElement =
    page.get(s"#$id").asInstanceOf[dom.HTMLInputElement]

  private def press(element: dom.Element, pressed: String): UIO[Unit] =
    ZIO.succeed {
      element.dispatchEvent(
        new dom.KeyboardEvent("keydown", new dom.KeyboardEventInit { key = pressed; bubbles = true })
      )
    } *> Dom.idle

  private def blur(element: dom.Element): UIO[Unit] =
    ZIO.succeed(element.dispatchEvent(new dom.FocusEvent("blur"))) *> Dom.idle

  private def visible(page: Dom.Page, selector: String): Boolean = !page.get(selector).hasAttribute("hidden")

  "TextField" - {
    "edits its field, shows the issue after blur and clears it again, all on the same input" in {
      given i18n: AppI18n[String] = KitI18n.make()
      val email                   = Field("email", "", Rule.required.andThen(Rule.email))
      for
        page <- Dom.mount(TextField.email(email).label(i18n.t("email")).required.clearable.ui)
        native = inputOf(page, "email")
        _ <- page.fill("#email", "jana")
        quiet     = page.find("#email-error")
        clearable = visible(page, ".mp-field-clear")
        _ <- blur(native)
        issue = page.get("#email-error").textContent
        _ <- i18n.setLanguage("cs")
        czech = page.get("#email-error").textContent
        _ <- page.fill("#email", "jana@example.com")
        fixed = page.find("#email-error")
        _ <- page.click(".mp-field-clear")
      yield
        assert(quiet.isEmpty)
        assert(clearable)
        assert(issue == "Enter a valid email address")
        assert(czech == "Zadejte platný e-mail")
        assert(fixed.isEmpty)
        assert(email.raw.now() == "")
        assert(native.value == "")
        assert(!visible(page, ".mp-field-clear"))
        assert(dom.document.activeElement eq native)
        assert(inputOf(page, "email") eq native)
        assert(native.getAttribute("autocomplete") == "email")
    }

    "a controlled input shows what its owner made of the edit" in {
      given AppI18n[String] = KitI18n.make()
      val code              = VarRef("")
      for
        page <- Dom.mount(TextField.controlled(code.signal, v => code.set(v.toUpperCase.take(3)), "code").ui)
        _    <- page.fill("#code", "abcd")
        first = inputOf(page, "code").value
        _ <- page.fill("#code", "abcde")
      yield
        assert(first == "ABC")
        assert(inputOf(page, "code").value == "ABC")
    }

    "a password can be shown and hidden" in {
      given AppI18n[String] = KitI18n.make()
      val password          = Field("password", "secret", Rule.required)
      for
        page <- Dom.mount(TextField.password(password).ui)
        kinds  = () => (inputOf(page, "password").`type`, page.get("button").getAttribute("aria-label"))
        hidden = kinds()
        _ <- page.click("button")
      yield
        assert(hidden == ("password", "Show password"))
        assert(kinds() == ("text", "Hide password"))
        assert(inputOf(page, "password").value == "secret")
    }

    "follows disabled and read-only signals, counts, and runs onEnter" in {
      given AppI18n[String] = KitI18n.make()
      val text              = VarRef("abc")
      val off               = VarRef(false)
      for
        entered <- Ref.make(0)
        page    <- Dom.mount(
          TextField.of(text, "note").clearable.counter(5).disabled(off.signal).onEnter(entered.update(_ + 1)).ui
        )
        _ <- press(inputOf(page, "note"), "Enter")
        _ <- text.set("abcdef")
        _ <- off.set(true)
        n <- entered.get
      yield
        assert(n == 1)
        assert(page.get(".mp-field-counter").textContent == "6 / 5")
        assert(page.find(".mp-field-counter-over").isDefined)
        assert(inputOf(page, "note").disabled)
        assert(!visible(page, ".mp-field-clear"))
    }
  }

  "NumberField" - {
    "steps with buttons and arrow keys within its bounds" in {
      given AppI18n[String] = KitI18n.make()
      val qty               = Field("qty", "95", Rule.int)
      for
        page <- Dom.mount(NumberField(qty).min(BigDecimal(10)).max(BigDecimal(100)).step(BigDecimal(10)).stepper.ui)
        plus = page.all("button").last.asInstanceOf[dom.HTMLButtonElement]
        _ <- press(inputOf(page, "qty"), "ArrowUp")
        top    = qty.raw.now()
        capped = plus.disabled
        _ <- press(inputOf(page, "qty"), "ArrowDown")
        _ <- page.click("button")
        down = qty.raw.now()
        _ <- qty.set("")
        _ <- press(inputOf(page, "qty"), "ArrowUp")
      yield
        assert(top == "100")
        assert(capped)
        assert(down == "80")
        assert(!plus.disabled)
        assert(qty.raw.now() == "10")
    }

    "keeps the decimal comma of the user" in {
      given AppI18n[String] = KitI18n.make()
      val width             = VarRef("1,5")
      for
        page <- Dom.mount(NumberField.of(width, "width").decimal.step(BigDecimal("0.1")).suffix("mm").ui)
        _    <- press(inputOf(page, "width"), "ArrowUp")
      yield
        assert(width.now() == "1,6")
        assert(inputOf(page, "width").getAttribute("inputmode") == "decimal")
    }

    "a read-only number does not step" in {
      given AppI18n[String] = KitI18n.make()
      val n                 = VarRef("1")
      for
        page <- Dom.mount(NumberField.of(n, "n").readOnly().ui)
        _    <- press(inputOf(page, "n"), "ArrowUp")
      yield assert(n.now() == "1")
    }
  }

  "TextArea" - {
    "edits its field and shows the counter" in {
      given AppI18n[String] = KitI18n.make()
      val note              = Field("note", "", Rule.maxLength(3), ValidateMode.Live)
      for
        page <- Dom.mount(TextArea(note).rows(4).counter(3).ui)
        _    <- page.fill("#note", "long")
      yield
        assert(note.raw.now() == "long")
        assert(page.get(".mp-field-counter").textContent == "4 / 3")
        assert(page.get("#note-error").textContent == "Enter at most 3 characters")
    }
  }

  "SelectField" - {
    "starts on the placeholder, selects typed options and keeps the choice when the options change" in {
      given i18n: AppI18n[String] = KitI18n.make()
      val size                    = Field("size", Option.empty[Int], Rule.chosen[Int])
      val sizes                   = VarRef(Seq(1, 2, 3))
      def select(page: Dom.Page)  = page.get("select").asInstanceOf[dom.HTMLSelectElement]
      def shown(page: Dom.Page)   = select(page).options(select(page).selectedIndex).textContent
      for
        page <- Dom.mount(SelectField(size, sizes.signal)(n => i18n.t("email").map(t => s"$t $n")).ui)
        empty = shown(page)
        _ <- size.reveal
        required = page.get("#size-error").textContent
        _ <- page.fill("select", "1")
        chosen = (size.result, shown(page))
        _ <- sizes.set(Seq(2, 3, 4))
        moved = shown(page)
        _ <- i18n.setLanguage("cs")
        czech = shown(page)
        _ <- sizes.set(Seq(7))
      yield
        assert(empty == "Choose…")
        assert(required == "This field is required")
        assert(chosen == (Right(2), "Email 2"))
        assert(moved == "Email 2")
        assert(czech == "E-mail 2")
        assert(shown(page) == "Vyberte…")
        assert(size.raw.now() == Some(2))
    }

    "groups neighbouring options" in {
      given AppI18n[String] = KitI18n.make()
      val n                 = VarRef(3)
      for page <- Dom.mount(
          SelectField.of(n, "n", Seq(1, 3, 2))(_.toString).groupBy(i => if i % 2 == 0 then "even" else "odd").ui
        )
      yield
        assert(
          page.all("optgroup").map(g => g.getAttribute("label") -> g.children.length) == List("odd" -> 2, "even" -> 1)
        )
        assert(page.get("select").asInstanceOf[dom.HTMLSelectElement].value == "1")
    }
  }

  "Button" - {
    "runs its program, except while loading or disabled" in {
      val busy = VarRef(false)
      for
        clicks <- Ref.make(0)
        page   <- Dom.mount(Button("Save", clicks.update(_ + 1)).primary.icon(Icon.Check).loading(busy.signal).ui)
        _      <- page.click("button")
        _      <- busy.set(true)
        _      <- page.click("button")
        n      <- clicks.get
      yield
        assert(n == 1)
        assert(page.get("button").getAttribute("type") == "button")
        assert(page.get("button").getAttribute("aria-busy") == "true")
        assert(page.find(".mp-btn-spinner").isDefined)
        assert(page.find("svg").isEmpty)
    }

    "a close button is named in the current language" in {
      given i18n: AppI18n[String] = KitI18n.make()
      for
        clicks <- Ref.make(0)
        page   <- Dom.mount(Button.close(clicks.update(_ + 1)).ui)
        en     <- ZIO.succeed(page.get("button").getAttribute("aria-label"))
        _      <- i18n.setLanguage("cs")
        _      <- page.click("button")
        n      <- clicks.get
      yield assert(en == "Close" && page.get("button").getAttribute("aria-label") == "Zavřít" && n == 1)
    }

    "its tooltip and count follow their signals" in {
      val i18n  = KitI18n.make()
      val count = VarRef(0)
      for
        page <- Dom.mount(
          Button.icon(Icon.Mail, i18n.t("email"), ZIO.unit).tooltip(i18n.t("hint")).count(count.signal).ui
        )
        none = page.find(".mp-count-badge")
        _ <- i18n.setLanguage("cs") *> count.set(120)
      yield
        assert(none.isEmpty)
        assert(page.get("button").getAttribute("aria-label") == "E-mail")
        assert(page.get("button").getAttribute("data-tooltip") == "Nikomu ho nedáme")
        assert(page.get(".mp-count-badge").textContent == "99+")
    }

    "submits the form around it, and other buttons do not" in {
      for
        sent <- Ref.make(0)
        page <- Dom.mount(
          FormLayout.form(sent.update(_ + 1))(
            Button("Other", ZIO.unit).ui,
            Button.submit("Send").primary.ui
          )
        )
        _ <- page.clickText("button", "Other")
        a <- sent.get
        _ <- page.clickText("button", "Send")
        b <- sent.get
      yield
        assert(a == 0)
        assert(b == 1)
    }
  }
