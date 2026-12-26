package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.testkit.Dom
import zio.*

object ChoiceControlsSpec extends ZSpec:

  "Checkbox & Switch" - {
    "Checkbox toggles VarRef and displays inline error" in {
      val ref = VarRef(false)
      val err = VarRef[Option[String]](Some("Must accept terms"))
      for
        page <- Dom.mount(Checkbox.of(ref, span("Accept terms"), error = err.signal))
        h0 = page.html
        _ <- page.click("input[type='checkbox']")
        v1 <- ref.get
        _  <- err.set(None)
        h1 = page.html
      yield
        assert(h0.contains("Accept terms"))
        assert(h0.contains("Must accept terms"))
        assert(v1)
        assert(!h1.contains("Must accept terms"))
    }

    "Switch toggles role=switch and aria-checked" in {
      val ref = VarRef(false)
      for
        page <- Dom.mount(Switch.of(ref, span("Enable notifications")))
        h0 = page.html
        _ <- page.click("button[role='switch']")
        v1 <- ref.get
        h1 = page.html
      yield
        assert(h0.contains("aria-checked=\"false\""))
        assert(v1)
        assert(h1.contains("aria-checked=\"true\""))
        assert(h1.contains("mp-switch-track-on"))
    }
  }

  "RadioGroup & OptionCardGroup" - {
    "OptionCardGroup marks active card and updates selection on click" in {
      val ref  = VarRef("standard")
      val opts = List(
        OptionCardGroup.CardOption("standard", span("Standard"), Some(span("3–5 days"))),
        OptionCardGroup.CardOption("express", span("Express"), Some(span("Next day")))
      )
      for
        page <- Dom.mount(OptionCardGroup.of(ref, opts, label = Some(span("Speed"))))
        h0 = page.html
        _ <- page.clickText("button", "Express")
        v1 <- ref.get
        h1 = page.html
      yield
        assert(h0.contains("mp-option-card-active"))
        assert(v1 == "express")
        assert(h1.contains("aria-checked=\"true\""))
    }
  }

  "MultiSelectComboBox" - {
    "renders chips for selected items and clears all via clear button" in {
      val sel   = VarRef(List("matte", "uv"))
      val items = List(
        MultiSelectComboBox.Item("matte", "Matte Lamination"),
        MultiSelectComboBox.Item("uv", "Spot UV"),
        MultiSelectComboBox.Item("foil", "Gold Foil")
      )
      for
        page <- Dom.mount(MultiSelectComboBox.of(sel, items, label = Some(span("Finishes"))))
        h0 = page.html
        _ <- page.click("button.mp-field-clear")
        after <- sel.get
      yield
        assert(h0.contains("Matte Lamination"))
        assert(h0.contains("Spot UV"))
        assert(after.isEmpty)
    }
  }
