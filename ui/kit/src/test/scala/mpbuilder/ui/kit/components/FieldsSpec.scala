package mpbuilder.ui.kit.components

import kyo.*
import mpbuilder.ui.kit.components.NumberField.{Step, stepped}
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.task.Loaders

/** What each field adds to the common shell, which [[TextFieldSpec]] covers. */
class FieldsSpec extends KitTest:

  private enum Paper derives CanEqual:
    case Matte, Gloss

  /** The `<option>` tags with their text. */
  private def options(html: String): List[String] = "<option.*?</option>".r.findAllIn(html).toList

  "PasswordField hides the text and asks the browser for the right password" in {
    for
      given AppI18n[Locale] <- initI18n
      password              <- FormField.text("pw", Rule.required)
      saved                 <- html(PasswordField(password, "Password").ui)
      fresh                 <- html(PasswordField(password, "Password").newPassword.ui)
      _                     <- password.unmasked.set(true)
      shown                 <- html(PasswordField(password, "Password").ui)
      _                     <- password.reset
      again                 <- html(PasswordField(password, "Password").ui)
    yield
      assert(!tag(shown, "pw").contains("""type="password"""") && shown.contains("Hide password"))
      assert(tag(again, "pw").contains("""type="password""""))
      assert(tag(saved, "pw").contains("""type="password""""))
      assert(tag(saved, "pw").contains("current-password") && tag(fresh, "pw").contains("new-password"))
      assert(saved.contains("Show password"))
  }

  "SearchField names the input and shows the clear button for a query" in {
    for
      given AppI18n[Locale] <- initI18n
      query                 <- Signal.initRef("ORD-1")
      out                   <- html(SearchField(FieldPort.over("q", query), "Search orders").ui)
    yield
      assert(tag(out, "q").contains("""aria-label="Search orders"""") && tag(out, "q").contains("""role="searchbox""""))
      assert(out.contains("Clear: Search orders"))
  }

  "TextArea tells the input guard what it rendered" in {
    for
      given AppI18n[Locale] <- initI18n
      note                  <- FormField.text("note", Rule.text, "Ring twice")
      out                   <- html(TextArea(note, "Note").rows(5).counter(80).ui)
      json                  <- html(TextArea(note, "JSON").code.ui)
    yield
      val area = tag(out, "note")
      assert(area.startsWith("<textarea") && area.contains("""data-rendered="Ring twice""""))
      assert(area.contains("""data-kyo-prop-rows="5""""))
      assert(out.contains("10 / 80"))
      assert(!area.contains("mp-input-code") && tag(json, "note").contains("mp-input-code"))
      assert(tag(json, "note").contains("""data-kyo-prop-spellcheck="""""))
  }

  "NumberField" - {
    "names its step buttons and hides them when read-only" in {
      for
        given AppI18n[Locale] <- initI18n
        qty                   <- FormField.text("qty", Rule.int(), "50")
        field = NumberField(qty, "Quantity").whole.step(50)
        on       <- html(field.ui)
        readOnly <- html(field.readOnly(true).ui)
        keysOnly <- html(NumberField(qty, "Quantity").whole.arrowStep(50).ui)
      yield
        assert(on.contains("Increase: Quantity") && on.contains("Decrease: Quantity"))
        assert(!readOnly.contains("Increase: Quantity"))
        assert(!keysOnly.contains("Increase: Quantity") && tag(keysOnly, "qty").contains("keydown"))
    }

    "listens to keys only when they do something" in {
      for
        given AppI18n[Locale] <- initI18n
        qty                   <- FormField.text("qty", Rule.int(), "50")
        plain                 <- html(NumberField(qty, "Quantity").ui)
        enter                 <- html(NumberField(qty, "Quantity").onEnter(Kyo.unit).ui)
      yield assert(!tag(plain, "qty").contains("keydown") && tag(enter, "qty").contains("keydown"))
    }

    "steps within the limits and keeps the decimal separator" in {
      val half = Step(BigDecimal("0.5"), Some(1), Some(10))
      assert(stepped("1.5", half, 1, comma = false) == Some("2"))
      assert(stepped("2", half, 1, comma = true) == Some("2,5"))
      assert(stepped("1", half, -1, comma = false) == None)
      assert(stepped("300", half, 1, comma = false) == Some("10"))
      assert(stepped("", half, 1, comma = false) == Some("1"))
      assert(stepped("abc", half, 1, comma = false) == None)
      assert(stepped("950", Step(50, None, None), 1, comma = false) == Some("1000"))
    }
  }

  "SelectField" - {
    "marks the current choice" in {
      for
        given AppI18n[Locale] <- initI18n
        paper                 <- FormField.init("paper", Paper.Gloss, Rule.any[Paper])
        out                   <- html(SelectField(paper, "Paper")(Paper.values.toSeq)(_.toString).ui)
      yield assert(options(out).filter(_.contains(" selected")).map(_.contains("Gloss")) == List(true))
    }

    "an optional one starts with an empty choice in the current language" in {
      for
        given AppI18n[Locale] <- initI18n
        i18n = summon[AppI18n[Locale]]
        paper <- FormField.init("paper", Option.empty[Paper], Rule.chosen[Paper])
        _     <- i18n.setLanguage(Locale("cs"))
        out   <- html(SelectField.optional(paper, "Paper")(Paper.values.toSeq)(p => Signal.initConst(p.toString)).ui)
      yield
        assert(options(out).size == 3)
        assert(options(out).head.contains(" selected") && options(out).head.contains("Vyberte…"))
    }

    "a value that is not offered shows as empty, and read-only shows its text" in {
      for
        given AppI18n[Locale] <- initI18n
        paper                 <- FormField.init("paper", Paper.Matte, Rule.any[Paper])
        gone                  <- html(SelectField(paper, "Paper")(Seq(Paper.Gloss))(_.toString).ui)
        readOnly              <- html(SelectField(paper, "Paper")(Paper.values.toSeq)(_.toString).readOnly(true).ui)
      yield
        assert(options(gone).size == 2 && options(gone).head.contains(" selected"))
        assert(tag(readOnly, "paper").startsWith("<input") && tag(readOnly, "paper").contains("""value="Matte""""))
    }
  }

  "ErrorSummary lists the fields after a refused submit" in {
    for
      given AppI18n[Locale] <- initI18n
      loaders               <- Loaders.init
      name                  <- FormField.text("name", Rule.required)
      form                  <- Form.init(loaders)(name)
      ui     = ErrorSummary(form)(name -> "Full name")
      submit = form.submit(name.valid)(_ => Kyo.unit)
      _       <- name.blur
      visited <- html(ui)
      _       <- submit
      refused <- html(ui)
      _       <- name.edit("Jana")
      fixed   <- html(ui)
    yield
      assert(!visited.contains("mp-error-summary"))
      assert(refused.contains("Full name") && refused.contains("This field is required"))
      assert(!fixed.contains("mp-error-summary"))
  }
end FieldsSpec
