package mpbuilder.ui.kit.components

import java.time.LocalDate

import com.raquo.laminar.api.L.{input as inputTag, *, given}
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.components.KitDomTest.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels, Locale}
import org.scalajs.dom

object DatesSpec extends ZSpec:

  private val En = Locale("en")
  private val Cs = Locale("cs")

  private def i18nOf(locale: Locale) = AppI18n.unsafeMake(Map(En -> "", Cs -> ""), locale, identity[Locale])

  private def day(iso: String): LocalDate = LocalDate.parse(iso)

  private def focused: dom.Element = dom.document.activeElement

  private def key(name: String, shift: Boolean = false): Unit =
    val o = new dom.KeyboardEventInit {}
    o.key = name
    o.shiftKey = shift
    o.bubbles = true
    o.cancelable = true
    val _ = focused.dispatchEvent(new dom.KeyboardEvent("keydown", o))

  "parsing: day first, ISO, leap days, four-digit years" in {
    val christmas = Some(day("2026-12-24"))
    List("24. 12. 2026", "24.12.2026", " 24/12/2026 ", "2026-12-24", "24 . 12 . 2026").foreach(text =>
      assert(Dates.parse(text) == christmas, text)
    )
    assert(Dates.parse("29. 2. 2028").contains(day("2028-02-29")))
    assert(Dates.parse("29.2.2000").contains(day("2000-02-29")))
    List("29. 2. 2027", "29.2.1900", "31/4/2026", "12/24/2026", "24.12.26", "24. 12.", "0.1.2026", "today", "")
      .foreach(text => assert(Dates.parse(text).isEmpty, text))
  }

  "formatting reads back" in {
    val d = day("2026-03-05")
    assert(Dates.format(d, Cs) == "5. 3. 2026" && Dates.format(d, En) == "05/03/2026")
    List(Cs, En, Locale("de")).foreach(l => assert(Dates.parse(Dates.format(d, l)).contains(d)))
  }

  "rules and their texts" in {
    val rule = Rule.date(Some(day("2026-01-10")), Some(day("2026-01-20")))
    assert(rule("") == Left(FieldIssue.Required))
    assert(rule("30.2.2026") == Left(FieldIssue.InvalidDate))
    assert(rule("10. 1. 2026") == Right(day("2026-01-10")) && rule("2026-01-20").isRight)
    val late = rule("21. 1. 2026").left.toOption.get
    assert(KitLabels.en.issue(late) == "Enter a date from 10/01/2026 to 20/01/2026")
    assert(KitLabels.cs.issue(late) == "Zadejte datum od 10. 1. 2026 do 20. 1. 2026")
    val weekday = Rule.date().to(Rule.day(_.getDayOfWeek.getValue < 6))
    assert(weekday("2026-01-10") == Left(FieldIssue.DateNotAvailable) && weekday("2026-01-12").isRight)
  }

  "typed text stays as typed until the field is left; the raw value is ISO" in {
    val field = FormField.text("d", Rule.date())
    val i18n  = i18nOf(Cs)
    HtmlSnapshot.mounted(DateField(field, "Termín")()(using i18n)) { root =>
      assert(root.input("#d").placeholder == "DD. MM. RRRR")
      root.enter("#d", "24.12.202")
      assert(field.now() == "24.12.202")
      root.enter("#d", "24.12.2026")
      assert(field.now() == "2026-12-24" && root.input("#d").value == "24.12.2026")
      root.enter("#d", "24. 12.2026")
      assert(root.input("#d").value == "24. 12.2026")
      root.leave("#d")
      assert(root.input("#d").value == "24. 12. 2026")
      root.enter("#d", "31.2.2026")
      root.leave("#d")
      assert(root.input("#d").value == "31.2.2026")
    }
  }

  "the calendar: roles, names, keys, choosing gives the focus back" in {
    val field = FormField.text("d", Rule.date(), "2026-12-24")
    HtmlSnapshot.mounted(DateField(field, "Deadline")()(using i18nOf(En))) { root =>
      root.input("#d").focus()
      val _      = root.press("#d", "ArrowDown")
      val dialog = root.el[dom.Element]("[role=dialog]")
      assert(dialog.getAttribute("aria-label") == "Calendar: Deadline")
      assert(root.textOf(".mp-cal-month") == "December 2026")
      assert(root.el[dom.Element]("th").getAttribute("abbr") == "Monday")
      assert(
        focused.getAttribute("aria-label") == "Thursday 24 December 2026" || focused.getAttribute(
          "aria-label"
        ) == "Thursday, 24 December 2026"
      )
      assert(root.querySelectorAll(".mp-cal-day[tabindex='0']").length == 1)
      assert(focused.closest("td").getAttribute("aria-selected") == "true")
      def at = focused.getAttribute("aria-label").replace(",", "").split(' ').drop(1).mkString(" ")
      key("ArrowRight"); assert(at == "25 December 2026")
      key("ArrowDown"); assert(at == "1 January 2027" && root.textOf(".mp-cal-month") == "January 2027")
      key("Home"); assert(at == "28 December 2026")
      key("End"); assert(at == "3 January 2027")
      key("PageDown"); assert(at == "3 February 2027")
      key("PageUp", shift = true); assert(at == "3 February 2026")
      key("ArrowUp"); assert(at == "27 January 2026")
      focused.asInstanceOf[dom.HTMLElement].click()
      assert(field.now() == "2026-01-27" && !root.has("[role=dialog]") && focused.id == "d")
      assert(root.input("#d").value == "27/01/2026")
    }
  }

  "days that are not offered cannot be chosen; Escape closes without a change" in {
    val field = FormField.text("d", Rule.date(), "2026-05-15")
    val view  = DateField(field, "Termín")(
      _.min := day("2026-05-10"),
      _.max := day("2026-05-20"),
      _.dayDisabled(_.getDayOfMonth == 16)
    )(using i18nOf(Cs))
    HtmlSnapshot.mounted(view) { root =>
      root.click("[aria-haspopup=dialog]")
      assert(root.textOf(".mp-cal-month") == "květen 2026")
      key("ArrowRight")
      assert(focused.textContent == "16" && focused.getAttribute("aria-disabled") == "true")
      focused.asInstanceOf[dom.HTMLElement].click()
      assert(field.now() == "2026-05-15" && root.has("[role=dialog]"))
      key("PageDown")
      assert(focused.textContent == "20")
      assert(root.querySelectorAll(".mp-cal-head button[disabled]").length == 2)
      key("Escape")
      assert(!root.has("[role=dialog]") && field.now() == "2026-05-15")
    }
  }

  "a range: the calendar goes on with the end; days before the start are not offered" in {
    val range = DateRange("r", Rule.date(), "2026-03-10", "2026-03-12")
    HtmlSnapshot.mounted(DateRangeField(range, "Validity")()(using i18nOf(En))) { root =>
      assert(root.textOf(s"#${root.el[dom.Element]("[role=group]").getAttribute("aria-labelledby")}") == "Validity")
      def pick(n: Int): Unit = root
        .querySelectorAll(".mp-cal-day:not(.mp-cal-day-out)")
        .toList(n - 1)
        .asInstanceOf[dom.HTMLElement]
        .click()
      root.click("[aria-label='Open calendar: From']")
      assert(root.textOf(".mp-cal-caption") == "From")
      assert(root.querySelectorAll(".mp-cal-between").length == 3)
      pick(15)
      assert(range.start.now() == "2026-03-15" && range.end.now() == "" && root.textOf(".mp-cal-caption") == "To")
      pick(14)
      assert(range.end.now() == "")
      pick(20)
      assert(range.end.now() == "2026-03-20" && !root.has("[role=dialog]"))
    }
  }

  "a range: an end before the start is an issue of the end, and follows the start" in {
    val range = DateRange("r", Rule.optional(Rule.date()))
    HtmlSnapshot.mounted(DateRangeField(range, "Platnost")()(using i18nOf(Cs))) { root =>
      root.enter("#r-from", "10. 3. 2026")
      root.enter("#r-to", "9. 3. 2026")
      range.end.blur()
      assert(root.textOf("#r-to-msg") == "Konec nesmí být před začátkem" && root.textOf("#r-from-msg") == "")
      root.enter("#r-from", "9. 3. 2026")
      assert(root.textOf("#r-to-msg") == "")
    }
    range.valid.either.map(r => assert(r == Right((Some(day("2026-03-09")), Some(day("2026-03-09"))))))
  }

  "leaving the field shows its issue, going to its calendar does not" in {
    val field = FormField.text("d", Rule.date())
    val view  = div(DateField(field, "Deadline")()(using i18nOf(En)), inputTag(idAttr := "next"))
    HtmlSnapshot.mounted(view) { root =>
      root.input("#d").focus()
      val _ = root.press("#d", "ArrowDown")
      assert(root.textOf("#d-msg") == "")
      key("Escape")
      assert(focused.id == "d" && root.textOf("#d-msg") == "")
      root.input("#next").focus()
      assert(root.textOf("#d-msg") == "This field is required")
    }
  }
end DatesSpec
