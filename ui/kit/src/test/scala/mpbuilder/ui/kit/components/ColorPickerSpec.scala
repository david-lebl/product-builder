package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.components.KitDomTest.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom

object ColorPickerSpec extends ZSpec:

  private val offered = Seq(ColorSwatch("#FF0000", "Red"), ColorSwatch("#00ff00", "Green"), ColorSwatch("nonsense"))

  private def picker(value: VarRef[String])(mods: KitMod[ColorPicker.Options]*) =
    ColorPicker(FieldPort.over("c", value), "Colour")(((_.swatches := offered): KitMod[ColorPicker.Options]) +: mods*)

  private def checked(root: dom.Element): List[String] =
    root.querySelectorAll(".mp-color-swatch").toList.collect {
      case in: dom.HTMLInputElement if in.checked => in.getAttribute("aria-label")
    }

  private def focusLeaves(root: dom.Element): Unit =
    val _ = root
      .el[dom.Element]("#c-code")
      .dispatchEvent(
        new dom.FocusEvent("focusout", new dom.FocusEventInit { bubbles = true })
      )

  "swatches are radios with names; the one of the value is chosen" in {
    val value = VarRef("#ff0000")
    HtmlSnapshot.mounted(picker(value)()) { root =>
      assert(root.has("#c[role=group][aria-labelledby=c-label]") && root.textOf("#c-label") == "Colour")
      assert(root.querySelectorAll("[role=radiogroup][aria-label=Colours] input[type=radio]").length == 2)
      assert(checked(root) == List("Red"))
      root.click("[aria-label=Green]")
      assert(value.now() == "#00ff00" && checked(root) == List("Green") && root.input("#c-code").value == "#00ff00")
      value.unsafeSet("#123456")
      assert(checked(root).isEmpty && root.input(".mp-color-well").value == "#123456")
    }
  }

  "a typed code counts once it is whole, and stays as typed until the user leaves" in {
    val value = VarRef("#ff0000")
    HtmlSnapshot.mounted(picker(value)()) { root =>
      root.enter("#c-code", "00F")
      assert(value.now() == "#ff0000" && root.input("#c-code").getAttribute("aria-invalid") == "false")
      root.enter("#c-code", "00FF00")
      assert(value.now() == "#00ff00" && root.input("#c-code").value == "00FF00" && checked(root) == List("Green"))
      focusLeaves(root)
      assert(root.input("#c-code").value == "#00ff00")
      root.enter("#c-code", "#12xyz3")
      assert(root.input("#c-code").value == "#123")
      focusLeaves(root)
      assert(root.textOf("#c-msg").startsWith("Enter a colour code") && value.now() == "#00ff00")
      inCzech(assert(root.textOf("#c-msg").startsWith("Zadejte kód barvy")))
      root.click("[aria-label=Red]")
      assert(root.textOf("#c-msg").isEmpty && root.input("#c-code").value == "#ff0000")
    }
  }

  "the error waits until the user leaves, also after an earlier visit or a corrected code" in {
    val value = VarRef("#ff0000")
    HtmlSnapshot.mounted(picker(value)()) { root =>
      focusLeaves(root)
      root.enter("#c-code", "#00")
      assert(root.textOf("#c-msg").isEmpty)
      focusLeaves(root)
      assert(root.textOf("#c-msg").startsWith("Enter a colour code"))
      root.enter("#c-code", "#00ff00")
      root.enter("#c-code", "#00ff0")
      assert(root.textOf("#c-msg").isEmpty && value.now() == "#00ff00")
    }
  }

  "loading shows a spinner beside the code" in {
    val busy = VarRef(true)
    HtmlSnapshot.mounted(picker(VarRef("#ff0000"))(_.loading <-- busy)) { root =>
      assert(root.has(".mp-input-box .mp-spinner"))
      busy.unsafeSet(false)
      assert(!root.has(".mp-spinner"))
    }
  }

  "a change from elsewhere replaces an unfinished code" in {
    val value = VarRef("#ff0000")
    HtmlSnapshot.mounted(picker(value)()) { root =>
      root.enter("#c-code", "#00")
      value.unsafeSet("#0000ff")
      assert(root.input("#c-code").value == "#0000ff")
    }
  }

  "the browser's picker changes the value while dragging" in {
    val value = VarRef("")
    HtmlSnapshot.mounted(picker(value)()) { root =>
      assert(root.has(".mp-color-well-none[type=color][aria-label='Choose a colour: Colour']"))
      root.enter(".mp-color-well", "#abcdef")
      assert(value.now() == "#abcdef" && !root.has(".mp-color-well-none"))
    }
  }

  "recent colours are a group of their own, hidden while empty" in {
    val value  = VarRef("#00ff00")
    val recent = VarRef(Seq.empty[String])
    HtmlSnapshot.mounted(picker(value)(_.recent <-- recent)) { root =>
      assert(root.has(".mp-color-part[hidden] [aria-label=Recent]"))
      recent.unsafeSet(Seq("#0000FF", "#0000ff", "#00ff00"))
      assert(root.querySelectorAll("[aria-label=Recent] input").length == 2)
      assert(checked(root) == List("Green", "#00ff00"))
      root.click("[aria-label='#0000FF']")
      assert(value.now() == "#0000ff" && checked(root) == List("#0000FF"))
    }
  }

  "read-only shows the value and changes nothing" in {
    HtmlSnapshot.mounted(picker(VarRef("#ff0000"))(_.readOnly := true)) { root =>
      assert(root.input("#c-code").readOnly && root.input(".mp-color-well").disabled)
      assert(root.querySelectorAll(".mp-color-swatch:not(:disabled)").length == 0)
    }
  }

  "a required colour of a form" in {
    val field = FormField.text("c", Rule.hexColor)
    HtmlSnapshot.mounted(ColorPicker(field, "Colour")(_.required)) { root =>
      focusLeaves(root)
      assert(root.textOf("#c-msg") == "This field is required")
      root.enter("#c-code", "#AABBCC")
      assert(field.now() == "#aabbcc" && root.textOf("#c-msg").isEmpty)
    }
  }
end ColorPickerSpec
