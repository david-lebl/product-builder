package mpbuilder.ui.kit.components

import kyo.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n

class ChoicesSpec extends KitTest:

  private enum Paper derives CanEqual:
    case Matte, Gloss, Kraft

  private def count(html: String, part: String): Int = html.sliding(part.length).count(_ == part)
  private def inputs(html: String): List[String]     = "<input[^>]*>".r.findAllIn(html).toList

  "ChoiceGroup" - {
    "is a named group of native radio buttons in every look" in {
      for
        given AppI18n[Locale] <- initI18n
        paper                 <- Signal.initRef(Paper.Gloss)
        group = ChoiceGroup(FieldPort.over("paper", paper), "Paper")(Paper.values.toSeq)(_.toString)
        all <- Kyo.foreach(Seq(group, group.cards, group.pills, group.segmented))(g => html(g.ui))
      yield all.foreach { out =>
        assert(tag(out, "paper").contains("""role="radiogroup"""") && tag(out, "paper").contains("aria-labelledby"))
        assert(inputs(out).size == 3 && inputs(out).forall(_.contains("""data-kyo-prop-name="paper"""")))
        assert(inputs(out).map(_.contains(" checked")) == List(false, true, false), out)
      }
    }

    "shows an unavailable option and why" in {
      for
        given AppI18n[Locale] <- initI18n
        paper                 <- Signal.initRef(Option.empty[Paper])
        out                   <- html(
          ChoiceGroup
            .optional(FieldPort.over("paper", paper), "Paper")(
              Seq(ChoiceItem(Paper.Matte, "Matte"), ChoiceItem(Paper.Kraft, "Kraft").disabled(true).details("Sold out"))
            )
            .cards
            .ui
        )
      yield
        assert(inputs(out).map(_.contains(" disabled")) == List(false, true), out)
        assert(!inputs(out).exists(_.contains(" checked")) && out.contains("Sold out"))
    }

    "shows the other choice only while no option matches" in {
      for
        given AppI18n[Locale] <- initI18n
        size                  <- Signal.initRef(100)
        group = ChoiceGroup(FieldPort.over("size", size), "Size")(Seq(50, 100))(_.toString).pills.otherwise("Custom").ui
        known <- html(group)
        _     <- size.set(77)
        other <- html(group)
      yield assert(!known.contains("Custom") && other.contains("Custom"))
    }

    "shows its issue once the form is submitted" in {
      for
        given AppI18n[Locale] <- initI18n
        paper                 <- FormField.init("paper", Option.empty[Paper], Rule.chosen[Paper])
        group = ChoiceGroup.optional(paper, "Paper")(Paper.values.toSeq.map(p => ChoiceItem(p, p.toString))).required.ui
        before <- html(group)
        _      <- paper.reveal
        after  <- html(group)
      yield
        assert(tag(before, "paper").contains("""aria-required="true""""))
        assert(!tag(before, "paper").contains("""aria-invalid="true""""))
        assert(tag(after, "paper").contains("""aria-invalid="true"""") && after.contains("This field is required"))
    }
  }

  "CheckboxGroup ticks every value of the set" in {
    for
      given AppI18n[Locale] <- initI18n
      papers                <- Signal.initRef(Set(Paper.Matte, Paper.Kraft))
      out <- html(CheckboxGroup(FieldPort.over("papers", papers), "Papers")(Paper.values.toSeq)(_.toString).pills.ui)
    yield
      assert(tag(out, "papers").contains("""role="group""""))
      assert(inputs(out).map(_.contains(" checked")) == List(true, false, true))
  }

  "Checkbox" - {
    "is labelled, and must be ticked when the rule says so" in {
      for
        given AppI18n[Locale] <- initI18n
        terms                 <- FormField.init("terms", false, Rule.accepted)
        box = Checkbox(terms, "I agree").required.ui
        before <- html(box)
        _      <- terms.reveal
        after  <- html(box)
        _      <- terms.edit(true)
        ticked <- html(box)
      yield
        assert(before.contains("""for="terms"""") && before.contains("I agree"))
        assert(tag(after, "terms").contains("""aria-invalid="true""""))
        assert(tag(ticked, "terms").contains(" checked") && !tag(ticked, "terms").contains("""aria-invalid="true""""))
    }

    "shows the content of its card only while ticked, and a switch says it is one" in {
      for
        given AppI18n[Locale] <- initI18n
        on                    <- Signal.initRef(false)
        port = FieldPort.over("fold", on)
        card = Checkbox(port, "Folding").card(UI.span("Two folds"))
        off    <- html(card)
        _      <- on.set(true)
        ticked <- html(card)
        switch <- html(Switch(port, "Folding").ui)
      yield
        assert(!off.contains("Two folds") && ticked.contains("Two folds"))
        assert(tag(switch, "fold").contains("""role="switch""""))
    }
  }

  "a chip says whether it is on, and a tag names what it removes" in {
    for
      given AppI18n[Locale] <- initI18n
      plain                 <- html(Chip("SUMMER10").small.ui)
      on                    <- html(Chip("Recent").pressed(true).count(4).ui)
      tagged                <- html(RemovableTag("Gloss")(Kyo.unit))
    yield
      assert(!plain.contains("aria-pressed") && on.contains("""aria-pressed="true"""") && on.contains(">4<"))
      assert(tagged.contains("""aria-label="Clear: Gloss""""))
  }

  "ComboBox" - {
    val items = Seq(
      ComboBox.Item("a", "Křídový papír", group = Some("Coated")),
      ComboBox.Item("b", "Kraft", group = Some("Natural"), keywords = "brown")
    )

    "is a button with the chosen option, and a search over a list when open" in {
      for
        given AppI18n[Locale] <- initI18n
        value                 <- Signal.initRef(Option("a"))
        handle                <- ComboBox.Handle.make
        box = ComboBox(FieldPort.over("mat", value), handle, "Material")(items).ui
        closed <- html(box)
        _      <- handle.openAt(0)
        open   <- html(box)
        _      <- handle.query.set("kridovy")
        accent <- html(box)
        _      <- handle.query.set("brown")
        keyed  <- html(box)
        _      <- handle.query.set("xyz")
        none   <- html(box)
      yield
        assert(
          tag(closed, "mat").startsWith("<button") && closed.contains("Křídový papír") && !closed.contains("Kraft")
        )
        assert(open.contains("""role="combobox"""") && open.contains("""role="listbox"""") && open.contains("Kraft"))
        assert(count(open, """role="option"""") == 2 && open.contains("Coated"))
        assert(count(accent, """role="option"""") == 1 && accent.contains("mp-combo-mark"))
        assert(count(keyed, """role="option"""") == 1 && keyed.contains("Kraft"))
        assert(none.contains("mp-combo-empty"))
    }

    "stays closed while disabled" in {
      for
        given AppI18n[Locale] <- initI18n
        value                 <- Signal.initRef(Option.empty[String])
        handle                <- ComboBox.Handle.make
        _                     <- handle.openAt(0)
        out <- html(ComboBox(FieldPort.over("mat", value), handle, "Material")(items).disabled(true).ui)
      yield assert(!out.contains("listbox") || !out.contains("""role="option""""))
    }
  }

  "MultiSelect shows the chosen values as tags and searches the rest without accents" in {
    for
      given AppI18n[Locale] <- initI18n
      values                <- Signal.initRef(Set("Kraft"))
      handle                <- MultiSelect.Handle.make
      field = MultiSelect(FieldPort.over("papers", values), handle, "Papers")(Seq("Křída", "Kraft", "Karton"))(
        identity
      ).ui
      closed <- html(field)
      _      <- handle.show(true)
      _      <- handle.search("krida")
      open   <- html(field)
      _      <- handle.close
      again  <- html(field)
    yield
      assert(closed.contains("Clear: Kraft") && inputs(closed).size == 1)
      assert(inputs(open).count(_.contains("checkbox")) == 1 && open.contains("Křída"))
      assert(inputs(again).size == 1)
  }
end ChoicesSpec
