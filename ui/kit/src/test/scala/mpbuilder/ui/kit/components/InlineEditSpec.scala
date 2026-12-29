package mpbuilder.ui.kit.components

import zio.*
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.components.KitDomTest.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.Rule
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom

object InlineEditSpec extends ZSpec:

  final private class Saved[A](initial: A):
    val value: VarRef[A]         = VarRef(initial)
    var calls: List[A]           = Nil
    def save(next: A): UIO[Unit] = ZIO.succeed { calls = next :: calls } *> value.set(next)

  private def name(saved: Saved[String])(mods: KitMod[InlineEdit.Options]*) =
    InlineEdit("name", saved.value.signal, "Name")(saved.save)(mods*)

  "a click opens the field with the text selected; Enter saves once and gives the focus back" in {
    val saved = Saved("Cards")
    HtmlSnapshot.mounted(name(saved)()) { root =>
      assert(root.el[dom.Element]("#name-view").getAttribute("aria-label") == "Edit: Name, Cards")
      root.click("#name-view")
      val in = root.input("#name")
      assert(focusedId == "name" && in.getAttribute("aria-label") == "Name")
      assert(in.value == "Cards" && in.selectionStart == 0 && in.selectionEnd == 5)
      root.enter("#name", " Flyers ")
      assert(saved.calls.isEmpty)
      assert(!root.press("#name", "Enter"))
      assert(saved.calls == List("Flyers") && root.textOf("#name-view") == "Flyers")
      assert(!root.has("#name") && focusedId == "name-view")
    }
  }

  "leaving saves; Escape takes the old value back and goes no further" in {
    val saved = Saved("Cards")
    val open  = VarRef(true)
    HtmlSnapshot.mounted(Dialog("d", "D", open)(_.body(name(saved)()))) { root =>
      root.click("#name-view")
      root.enter("#name", "Flyers")
      root.leave("#name")
      assert(saved.calls == List("Flyers") && !root.has("#name"))
      root.click("#name-view")
      root.enter("#name", "Posters")
      val _ = root.press("#name", "Escape")
      assert(saved.calls.size == 1 && root.textOf("#name-view") == "Flyers")
      assert(open.now() && focusedId == "name-view")
      root.click("#name-view")
      assert(root.input("#name").value == "Flyers")
    }
  }

  "an unchanged value is not saved" in {
    val saved = Saved("")
    HtmlSnapshot.mounted(name(saved)()) { root =>
      root.click("#name-view")
      root.leave("#name")
      assert(saved.calls.isEmpty && root.has("#name-view"))
    }
  }

  "a refused value stays with its error, which follows the typing" in {
    val saved = Saved("Cards")
    HtmlSnapshot.mounted(name(saved)()) { root =>
      root.click("#name-view")
      root.enter("#name", " ")
      assert(root.input("#name").getAttribute("aria-invalid") == "false")
      val _ = root.press("#name", "Enter")
      assert(root.textOf("#name-msg") == "This field is required" && root.input("#name").value == " ")
      root.leave("#name")
      assert(root.has("#name") && saved.calls.isEmpty)
      root.enter("#name", "A")
      assert(root.textOf("#name-msg").isEmpty)
    }
  }

  "an empty value has a placeholder, and may be allowed" in {
    val saved = Saved("Ring twice")
    HtmlSnapshot.mounted(
      InlineEdit("note", saved.value.signal, "Note", Rule.text)(saved.save)(_.placeholder := "Add a note")
    ) { root =>
      root.click("#note-view")
      root.enter("#note", "")
      val _ = root.press("#note", "Enter")
      assert(saved.calls == List("") && root.textOf(".mp-inline-none") == "Add a note")
    }
    HtmlSnapshot.mounted(name(Saved(""))())(root => inCzech(assert(root.textOf("#name-view") == "Nevyplněno")))
  }

  "a number, with a unit and a decimal comma" in {
    val saved = Saved(BigDecimal("2.5"))
    HtmlSnapshot.mounted(
      InlineEdit.number("w", saved.value.signal, "Width", Rule.decimal(min = Some(1)))(saved.save)(_.suffix := "mm")
    ) { root =>
      assert(root.textOf("#w-view") == "2.5\u00a0mm")
      root.click("#w-view")
      root.enter("#w", "a3,5")
      assert(root.input("#w").value == "3,5" && root.textOf(".mp-input-addon") == "mm")
      val _ = root.press("#w", "Enter")
      assert(saved.calls == List(BigDecimal("3.5")))
      inCzech(assert(root.textOf("#w-view") == "3,5\u00a0mm"))
      root.click("#w-view")
      root.enter("#w", "0")
      val _ = root.press("#w", "Enter")
      assert(root.textOf("#w-msg") == "Enter 1 or more")
    }
  }

  "read-only is text, and ends editing without saving" in {
    val saved  = Saved("Cards")
    val locked = VarRef(false)
    HtmlSnapshot.mounted(name(saved)(_.readOnly <-- locked)) { root =>
      root.click("#name-view")
      root.enter("#name", "Flyers")
      locked.unsafeSet(true)
      assert(!root.has("input") && !root.has("button") && root.textOf("#name-view") == "Cards")
      assert(saved.calls.isEmpty)
    }
  }
end InlineEditSpec
