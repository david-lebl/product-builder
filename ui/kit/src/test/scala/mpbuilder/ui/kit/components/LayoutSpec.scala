package mpbuilder.ui.kit.components

import java.time.LocalDate
import kyo.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n

class LayoutSpec extends KitTest:

  private def count(html: String, part: String): Int = html.sliding(part.length).count(_ == part)

  "Card" - {
    "has a head only with a title" in {
      for
        given AppI18n[Locale] <- initI18n
        plain                 <- html(Card.plain(UI.span("Text")).ui)
        full                  <- html(
          Card("Orders")(UI.span("Text"))
            .icon(Icon.Box)
            .subtitle("This year")
            .tags(Badge("twelve"))
            .actions(Button("New").ui)
            .active(true)
            .ui
        )
      yield
        assert(plain.contains("Text") && !plain.contains("mp-card-head"))
        assert(full.contains("<h2") && full.contains("mp-card-active") && full.contains("This year"))
        assert(full.indexOf("Orders") < full.indexOf("twelve") && full.indexOf("twelve") < full.indexOf("New"))
    }

    "is one heading level lower when it is small" in {
      for
        given AppI18n[Locale] <- initI18n
        out                   <- html(Card("Orders")().small.ui)
      yield assert(out.contains("<h3") && !out.contains("<h2"))
    }
  }

  "Tabs" - {
    def tabs(active: String) =
      Tabs("parts", "Parts", active, _ => Kyo.unit)(Seq(TabItem("a", "First", Some(3)), TabItem("b", "Second")))

    "tell which tab is open, and name its content" in {
      for
        given AppI18n[Locale] <- initI18n
        out                   <- html(tabs("b").panel(UI.span("Content")).ui)
      yield
        val first  = tag(out, "parts-tab-0")
        val second = tag(out, "parts-tab-1")
        val panel  = tag(out, "parts-panel")
        assert(out.contains("""role="tablist"""") && out.contains("""aria-label="Parts""""))
        assert(first.contains("""aria-selected="false"""") && first.contains("""tabindex="-1""""), first)
        assert(second.contains("""aria-selected="true"""") && second.contains("""tabindex="0""""), second)
        assert(second.contains("""aria-controls="parts-panel"""") && !first.contains("aria-controls"), first)
        assert(panel.contains("""role="tabpanel"""") && panel.contains("""aria-labelledby="parts-tab-1""""), panel)
    }

    "do not point to content that is somewhere else" in {
      for
        given AppI18n[Locale] <- initI18n
        out                   <- html(tabs("a").ui)
      yield assert(!out.contains("aria-controls") && !out.contains("tabpanel"))
    }
  }

  "Disclosure builds its content only while it is open" in {
    for
      given AppI18n[Locale] <- initI18n
      open                  <- Signal.initRef(Set.empty[String])
      ui = Accordion(
        Disclosure.in(open, "one", "First")(UI.span("First text")),
        Disclosure.in(open, "two", "Second")(UI.span("Second text"))
      )
      closed <- html(ui)
      _      <- open.set(Set("two"))
      second <- html(ui)
    yield
      assert(!closed.contains("text") && tag(closed, "one").contains("""aria-expanded="false""""))
      assert(second.contains("Second text") && !second.contains("First text"))
      assert(tag(second, "two").contains("""aria-expanded="true""""))
      assert(tag(second, "two-content").contains("""aria-labelledby="two""""))
  }

  "Stepper marks the current step, and none when all are done" in {
    val steps = Seq[Prop[String]]("Placed", "Printed", "Delivered")
    for
      given AppI18n[Locale] <- initI18n
      middle                <- html(Stepper("Order", 1)(steps).warning.ui)
      end                   <- html(Stepper("Order", 3)(steps).ui)
    yield
      assert(count(middle, "aria-current=\"step\"") == 1 && middle.contains("mp-step-warning"))
      assert(count(middle, "mp-step-done") == 1)
      assert(count(end, "mp-step-done") == 3 && !end.contains("aria-current"))
  }

  "Breadcrumbs link the levels above and mark the page" in {
    for
      given AppI18n[Locale] <- initI18n
      out                   <- html(Breadcrumbs(Crumb("Catalog").onClick(Kyo.unit), Crumb("Flyers")))
    yield
      assert(count(out, "<button") == 1 && count(out, "aria-current=\"page\"") == 1)
      assert(out.indexOf("Catalog") < out.indexOf("aria-current") && out.contains("""aria-label="You are here""""))
  }

  "KeyValues and StatCard" in {
    for
      given AppI18n[Locale] <- initI18n
      list  <- html(KeyValues(KeyValue("Net", "10 Kč"), KeyValue("Total", "12 Kč").strong.success).lined.ui)
      stat  <- html(StatCard("On hold", "3").icon(Icon.Pause).danger.note("orders").ui)
      click <- html(StatCard("On hold", "3").onClick(Kyo.unit).ui)
    yield
      assert(count(list, "<li") == 2 && list.contains("mp-kv-lined") && list.contains("mp-kv-value-success"))
      assert(stat.contains("mp-stat-danger") && stat.contains("orders") && !stat.contains("<button"))
      assert(click.contains("<button") && click.contains("""type="button""""))
  }

  "Avatar shows the initials and is hidden from screen readers" in {
    assert(Avatar.initials("Jana Marie Nováková") == "JN")
    assert(Avatar.initials("Acme") == "AC")
    assert(Avatar.initials("  ") == "?")
    for
      given AppI18n[Locale] <- initI18n
      out                   <- html(Avatar("Jana Nováková", AvatarSize.Lg))
    yield assert(out.contains(">JN<") && out.contains("""aria-hidden="true"""") && out.contains("mp-avatar-lg"))
  }

  "Pagination" - {
    "stays inside the list" in {
      val items = (1 to 7).toSeq
      assert(Pagination.slice(items, 0, 3) == Seq(1, 2, 3))
      assert(Pagination.slice(items, 2, 3) == Seq(7))
      assert(Pagination.slice(items, 9, 3) == Seq(7))
      assert(Pagination.slice(items, -1, 3) == Seq(1, 2, 3))
      assert(Pagination.slice(Seq.empty[Int], 0, 3) == Seq.empty)
      assert(Pagination(6, 0, 3)(_ => Kyo.unit).pages == 2)
    }

    "shows buttons only when there is another page" in {
      for
        given AppI18n[Locale] <- initI18n
        one                   <- html(Pagination(3, 0, 10)(_ => Kyo.unit).ui)
        first                 <- html(Pagination(30, 0, 10)(_ => Kyo.unit).ui)
        none                  <- html(Pagination(0, 0, 10)(_ => Kyo.unit).ui)
      yield
        assert(!one.contains("<button"))
        assert(first.contains("1 / 3") && count(first, "<button") == 2 && count(first, "aria-disabled=\"true\"") <= 1)
        assert(!none.contains("mp-pager"))
    }
  }

  "DropZone is a button for the keyboard unless it is disabled" in {
    for
      given AppI18n[Locale] <- initI18n
      on                    <- html(DropZone("z1", "Drop here").hint("PDF").ui)
      off                   <- html(DropZone("z1", "Drop here").disabled(true).ui)
    yield
      assert(on.contains("""role="button"""") && on.contains("""tabindex="0"""") && on.contains("PDF"))
      assert(on.contains("""data-mp-dropzone="z1""""))
      assert(off.contains("""aria-disabled="true"""") && !off.contains("tabindex") && !off.contains("data-mp-activate"))
  }

  "Date fields" - {
    "use the browser's calendar with its limits" in {
      for
        given AppI18n[Locale] <- initI18n
        day                   <- FormField.text("day", Rule.date(), "2026-12-24")
        out <- html(DateField(day, "Day").min(LocalDate.of(2026, 12, 1)).max(LocalDate.of(2026, 12, 31)).ui)
      yield
        val input = tag(out, "day")
        assert(input.contains("""type="date"""") && input.contains("""value="2026-12-24""""), input)
    }

    "a range does not end before it starts" in {
      for
        given AppI18n[Locale] <- initI18n
        range                 <- DateRange.init("period")
        _                     <- range.from.edit("2026-12-10")
        _                     <- range.to.edit("2026-12-09")
        _                     <- range.to.blur
        early                 <- Abort.run(range.valid)
        issue                 <- range.to.issue.current
        _                     <- range.to.edit("2026-12-10")
        same                  <- Abort.run(range.valid)
        _                     <- range.from.edit("")
        open                  <- Abort.run(range.valid)
      yield
        val day = LocalDate.of(2026, 12, 10)
        assert(early.isFailure && issue.contains(FieldIssue.TooEarly(day)))
        assert(same == Result.succeed((Some(day), Some(day))))
        assert(open == Result.succeed((None, Some(day))))
    }
  }
end LayoutSpec
