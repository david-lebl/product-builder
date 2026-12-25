package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{Button as _, *}
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.KitI18n
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.testkit.Dom
import org.scalajs.dom
import zio.*

object ChoiceSpec extends ZSpec:

  private enum Speed derives CanEqual:
    case Slow, Normal, Fast

  private def inputOf(page: Dom.Page, selector: String): dom.HTMLInputElement =
    page.get(selector).asInstanceOf[dom.HTMLInputElement]

  private def checked(page: Dom.Page): List[Boolean] =
    page.all("input").map(_.asInstanceOf[dom.HTMLInputElement].checked)

  "Checkbox" - {
    "ticks its field, and says when it has to be ticked, in both languages" in {
      given i18n: AppI18n[String] = KitI18n.make()
      val terms                   = Field("terms", false, Rule.checked)
      val form                    = Form(terms)
      for
        page <- Dom.mount(Checkbox(terms).label(i18n.t("email")).description(i18n.t("hint")).required.ui)
        native = inputOf(page, "#terms")
        _ <- form.validate
        focused = dom.document.activeElement
        issue   = page.get("#terms-error").textContent
        about   = native.getAttribute("aria-describedby")
        _ <- i18n.setLanguage("cs")
        czech = (page.get("#terms-error").textContent, page.get("label").textContent)
        _ <- page.click("label")
      yield
        assert(focused eq native)
        assert(issue == "This field is required")
        assert(about == "terms-error terms-helper")
        assert(czech == ("Toto pole je povinné", "E-mail*"))
        assert(terms.result == Right(true) && native.checked)
        assert(page.find("#terms-error").isEmpty)
        assert(inputOf(page, "#terms") eq native)
    }

    "shows what its owner made of the click, a dash for a partial choice, and a lock" in {
      given AppI18n[String] = KitI18n.make()
      val on                = VarRef(false)
      val partly            = VarRef(true)
      val locked            = VarRef(false)
      for
        page <- Dom.mount(
          div(
            Checkbox.controlled(Val(false), _ => ZIO.unit, "refuses").ui,
            Checkbox.of(on, "all").indeterminate(partly.signal).readOnly(locked.signal).ui
          )
        )
        _ <- page.click("#refuses")
        dash = inputOf(page, "#all").indeterminate
        _ <- partly.set(false)
        plain = inputOf(page, "#all").indeterminate
        _ <- page.click("#all")
        _ <- locked.set(true)
      yield
        assert(!inputOf(page, "#refuses").checked)
        assert(dash && !plain)
        assert(on.now() && inputOf(page, "#all").checked)
        assert(inputOf(page, "#all").disabled)
    }

    "is a switch, too" in {
      given AppI18n[String] = KitI18n.make()
      val on                = VarRef(true)
      for
        page <- Dom.mount(Switch.of(on, "dark").label("Dark").ui)
        native = inputOf(page, "[role=switch]")
        was    = native.checked
        _ <- page.click("#dark")
      yield
        assert(was)
        assert(!on.now() && !native.checked)
    }
  }

  "RadioGroup" - {
    "is one named group; a missing choice is reported and focused" in {
      given i18n: AppI18n[String] = KitI18n.make()
      val speed                   = Field("speed", Option.empty[Speed], Rule.chosen[Speed])
      val form                    = Form(speed)
      for
        page <- Dom.mount(
          RadioGroup(speed, Speed.values.toSeq)(_.toString)
            .label(i18n.t("email"))
            .required
            .cards(3)
            .icon(_ => Icon.Clock)
            .describe(s => if s == Speed.Slow then "" else s"$s delivery")
            .trailing(s => s"${s.ordinal} Kč")
            .disableOption(_ == Speed.Slow)
            .ui
        )
        group = page.get("#speed")
        _ <- form.validate
        focused = dom.document.activeElement
        issue   = page.get("#speed-error").textContent
        invalid = group.getAttribute("aria-invalid")
        native  = page.all("input")
        _ <- page.clickText("label", "Fast")
        first = checked(page)
        _ <- page.clickText("label", "Normal")
      yield
        assert(group.getAttribute("role") == "radiogroup")
        assert(group.getAttribute("aria-required") == "true")
        assert(page.get(s"#${group.getAttribute("aria-labelledby")}").textContent == "Email*")
        assert(focused eq native(1), "the first radio that can be picked")
        assert(issue == "This field is required" && invalid == "true")
        assert(native.map(_.getAttribute("name")).distinct == List("speed"))
        assert(first == List(false, false, true))
        assert(checked(page) == List(false, true, false))
        assert(speed.result == Right(Speed.Normal))
        assert(page.find("#speed-error").isEmpty)
        assert(page.all(".mp-choice-on").size == 1)
        assert(page.all("input") == native)
        assert(page.all(".mp-choice-description").map(_.hasAttribute("hidden")) == List(true, false, false))
    }

    "keeps the elements of options that stay, and the choice its owner insists on" in {
      given AppI18n[String] = KitI18n.make()
      val options           = VarRef(Seq("a", "b"))
      for
        page <- Dom.mount(
          RadioGroup.controlled(Val(Some("a")), _ => ZIO.unit, "r", options.signal)((o: String) => o).horizontal.ui
        )
        before = page.all("input")
        _ <- page.clickText("label", "b")
        kept = checked(page)
        _ <- options.set(Seq("c", "a", "b"))
      yield
        assert(kept == List(true, false))
        assert(page.all("input").tail == before)
        assert(checked(page) == List(false, true, false))
    }

    "touches its field when the focus leaves the group, not when it moves inside" in {
      given AppI18n[String] = KitI18n.make()
      val speed             = Field("speed", Option.empty[Speed], Rule.chosen[Speed])
      for
        page <- Dom.mount(div(RadioGroup(speed, Speed.values.toSeq)(_.toString).ui, input(idAttr := "next")))
        _    <- Keys.focus(page.all("input").head)
        _    <- Keys.focus(page.all("input")(1))
        inside = page.find("#speed-error")
        _ <- Keys.focus(page.get("#next"))
      yield
        assert(inside.isEmpty)
        assert(page.find("#speed-error").isDefined)
    }
  }

  "CheckboxGroup" - {
    "collects a set" in {
      given AppI18n[String] = KitI18n.make()
      val days              = Field("days", Set("Mon"), Rule.someChosen[String])
      for
        page <- Dom.mount(CheckboxGroup(days, Seq("Mon", "Tue", "Wed"))(d => d).label("Days").ui)
        _    <- page.clickText("label", "Wed")
        both = days.raw.now()
        _ <- page.clickText("label", "Mon")
        _ <- page.clickText("label", "Wed")
        _ <- days.reveal
      yield
        assert(both == Set("Mon", "Wed"))
        assert(days.result == Left(FieldIssue.Required))
        assert(page.get("#days-error").textContent == "This field is required")
        assert(page.get("#days").getAttribute("role") == "group")
    }
  }

  private val fruit                      = Seq("Apple", "Apricot", "Banana", "Černý rybíz")
  private def kind(name: String): String = if name.startsWith("A") then "A" else "Other"
  private def options(page: Dom.Page)    = page.all("[role=option]").map(_.querySelector(".mp-combo-label").textContent)
  private def active(page: Dom.Page, input: String): String =
    page.get(s"#${page.get(input).getAttribute("aria-activedescendant")}").querySelector(".mp-combo-label").textContent

  "ComboBox" - {
    "searches without diacritics, is driven by the keyboard and gives the focus back" in {
      given AppI18n[String] = KitI18n.make()
      val choice            = Field("fruit", Option.empty[String], Rule.chosen[String])
      for
        page <- Dom.mount(ComboBox(choice, fruit)(f => f).label("Fruit").groupBy(kind).meta(kind).ui)
        trigger = page.get("#fruit")
        closed  = trigger.textContent
        _ <- Keys.focus(trigger)
        _ <- Keys.press("ArrowDown")
        search = page.get("#fruit-search")
        opened = (dom.document.activeElement eq search, trigger.getAttribute("aria-expanded"), options(page))
        groups = page.all("[role=group]").map(_.getAttribute("aria-label"))
        _ <- Keys.press("ArrowUp")
        last = active(page, "#fruit-search")
        _ <- Keys.press("ArrowDown")
        _ <- Keys.press("ArrowDown")
        second = active(page, "#fruit-search")
        _ <- page.fill("#fruit-search", "cerny")
        found     = options(page)
        sameInput = page.get("#fruit-search") eq search
        _       <- page.fill("#fruit-search", "xyz")
        _       <- Keys.press("Enter")
        nothing <- choice.raw.get
        _       <- page.clickText("button", "Clear search")
        all = options(page).size
        _         <- page.fill("#fruit-search", "ban")
        prevented <- Keys.press(page.get("#fruit-search"), "Enter")
      yield
        assert(closed == "Choose…")
        assert(opened == (true, "true", fruit.toList))
        assert(groups == List("A", "Other"))
        assert(last == "Černý rybíz" && second == "Apricot")
        assert(found == List("Černý rybíz"))
        assert(sameInput)
        assert(nothing.isEmpty)
        assert(all == 4)
        assert(prevented, "does not submit the form")
        assert(choice.raw.now() == Some("Banana"))
        assert(page.find("[role=listbox]").isEmpty)
        assert(page.get("#fruit") eq trigger)
        assert(dom.document.activeElement eq trigger)
        assert(trigger.textContent.contains("Banana"))
    }

    "closes on Escape without closing the dialog it is in, reopens at the choice, and shows its issue" in {
      given i18n: AppI18n[String] = KitI18n.make()
      val choice                  = Field("fruit", Option("Banana"), Rule.chosen[String])
      val shown                   = VarRef(true)
      for
        page <- Dom.mount(
          Dialog("d", "Title", shown.signal, shown.set(false)).body(ComboBox(choice, fruit)(f => f).clearable.ui).ui
        )
        _ <- page.click("#fruit")
        at = active(page, "#fruit-search")
        _ <- Keys.press("Escape")
        still = (page.find("#d").isDefined, page.find("[role=listbox]").isEmpty)
        _ <- page.click(".mp-combo-clear")
        _ <- choice.reveal
        issue = page.get("#fruit-error").textContent
        _ <- i18n.setLanguage("cs")
        czech = (page.get("#fruit-error").textContent, page.get("#fruit").textContent)
        _ <- Keys.press("Escape")
      yield
        assert(at == "Banana")
        assert(still == (true, true))
        assert(issue == "This field is required")
        assert(czech == ("Toto pole je povinné", "Vyberte…"))
        assert(!shown.now())
    }
  }

  "MultiSelect" - {
    "picks several options with the keyboard, keeping the input, and drops them again" in {
      given i18n: AppI18n[String] = KitI18n.make()
      val basket                  = Field("basket", Set("Durian"), Rule.someChosen[String])
      val offered                 = VarRef(fruit)
      for
        page <- Dom.mount(MultiSelect(basket, offered.signal)(f => f).label("Basket").groupBy(kind).ui)
        native = page.get("#basket")
        _ <- Keys.focus(native)
        quiet = page.find("[role=listbox]")
        _         <- Keys.press("ArrowDown")
        prevented <- Keys.press("Enter")
        _         <- page.fill("#basket", "ban")
        _         <- Keys.press("Enter")
        picked   = basket.raw.now()
        cleared  = native.asInstanceOf[dom.HTMLInputElement].value
        stays    = active(page, "#basket")
        chosen   = page.all("[aria-selected=true]").size
        chipText = page.all(".mp-token").map(_.textContent)
        chip     = page.all(".mp-token").head
        _ <- Keys.press("Backspace")
        fewer = basket.raw.now()
        _ <- offered.set(fruit :+ "Durian")
        _ <- i18n.setLanguage("cs")
        remove   = page.get(".mp-token button").getAttribute("aria-label")
        sameChip = page.all(".mp-token").head eq chip
        _ <- page.click(".mp-token button")
        _ <- Keys.press("Escape")
      yield
        assert(quiet.isEmpty)
        assert(prevented)
        assert(picked == Set("Durian", "Apple", "Banana"))
        assert(cleared == "" && stays == "Banana" && chosen == 2)
        assert(chipText == List("Apple", "Banana", "Durian"))
        assert(fewer == Set("Apple", "Banana"))
        assert(remove == "Odebrat: Apple")
        assert(sameChip)
        assert(basket.raw.now() == Set("Banana"))
        assert(page.find("[role=listbox]").isEmpty)
        assert(page.get("#basket") eq native)
        assert(dom.document.activeElement eq native)
    }

    "closes and validates when the focus leaves; is locked when read-only" in {
      given AppI18n[String] = KitI18n.make()
      val basket            = Field("basket", Set.empty[String], Rule.someChosen[String])
      val locked            = VarRef(false)
      for
        page <- Dom.mount(
          div(MultiSelect(basket, fruit)(f => f).readOnly(locked.signal).ui, input(idAttr := "next"))
        )
        _ <- Keys.focus(page.get("#basket"))
        _ <- page.click("#basket")
        open = (page.find("[role=listbox]").isDefined, page.find("#basket-error").isEmpty)
        _ <- Keys.focus(page.get("#next"))
        left = (page.find("[role=listbox]").isEmpty, page.get("#basket-error").textContent)
        _ <- locked.set(true)
      yield
        assert(open == (true, true))
        assert(left == (true, "This field is required"))
        assert(inputOf(page, "#basket").disabled)
    }
  }
