package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.testkit.Dom
import zio.*

import java.time.LocalDate

object DatePickerSpec extends ZSpec:

  "DatePicker" - {
    "parses ISO and Czech dates, validates min/max bounds, and clears cleanly" in {
      val ref = VarRef[Option[LocalDate]](None)
      val min = LocalDate.of(2026, 1, 1)
      val max = LocalDate.of(2026, 12, 31)
      for
        page <- Dom.mount(DatePicker.of(ref, label = Some(span("Expiry")), min = Some(min), max = Some(max)))
        _    <- page.fill("input", "2026-06-15")
        d1   <- ref.get
        _    <- page.fill("input", "20.7.2026")
        d2   <- ref.get
        _    <- page.fill("input", "2025-12-31")
        hErr = page.html
        _    <- page.click("button.mp-field-clear")
        dCleared <- ref.get
      yield
        assert(d1 == Some(LocalDate.of(2026, 6, 15)))
        assert(d2 == Some(LocalDate.of(2026, 7, 20)))
        assert(hErr.contains("mp-input-box-invalid"))
        assert(dCleared.isEmpty)
    }

    "opens calendar popup and selects a day" in {
      val ref = VarRef[Option[LocalDate]](Some(LocalDate.of(2026, 5, 10)))
      for
        page <- Dom.mount(DatePicker.of(ref, label = Some(span("Date"))))
        _    <- page.click("button.mp-dp-toggle")
        hOpen = page.html
        _    <- page.clickText("button.mp-dp-day", "15")
        d    <- ref.get
        hClosed = page.html
      yield
        assert(hOpen.contains("May 2026"))
        assert(d == Some(LocalDate.of(2026, 5, 15)))
        assert(!hClosed.contains("mp-dp-panel"))
    }
  }

  "DateRangePicker" - {
    "shows inline error when end date precedes start date" in {
      val start = VarRef[Option[LocalDate]](Some(LocalDate.of(2026, 6, 20)))
      val end   = VarRef[Option[LocalDate]](Some(LocalDate.of(2026, 6, 10)))
      for h <- Dom.renderHtml(DateRangePicker.of(start, end, label = Some(span("Period"))))
      yield assert(h.contains("End date must be on or after start date"))
    }
  }
