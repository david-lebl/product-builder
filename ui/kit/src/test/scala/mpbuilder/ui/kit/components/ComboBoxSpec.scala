package mpbuilder.ui.kit.components

import cats.effect.IO
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.testkit.CESpec
import mpbuilder.ui.kit.components.KitDomTest.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.state.Ref
import org.scalajs.dom

class ComboBoxSpec extends CESpec:

  private case class Paper(name: String, family: String, gsm: Int) derives CanEqual
  private val matte  = Paper("Křídový papír matný", "Coated", 300)
  private val gloss  = Paper("Křídový papír lesklý", "Coated", 170)
  private val offset = Paper("Offset", "Uncoated", 90)
  private val vinyl  = Paper("Vinyl", "Film", 100)
  private val papers = Seq(matte, offset, gloss, vinyl)

  extension (root: dom.Element)
    private def names: List[String]        = root.querySelectorAll(".mp-option-name").toList.map(_.textContent)
    private def active: String             = root.textOf(".mp-option-active .mp-option-name")
    private def key(name: String): Boolean = root.press("[role='combobox']", name)
    private def pick(n: Int): Unit         = root.el[dom.HTMLElement](s"#p-list-$n").click()
    private def attr(name: String): String = root.input("#p").getAttribute(name)
    private def chips: List[String]        = root.querySelectorAll(".mp-chip").toList.map(_.textContent)

  private def combo(port: FieldPort[Paper]) =
    ComboBox(port, "Paper")(papers, _.name)(_.groupBy(_.family), _.meta(p => s"${p.gsm} g"))

  "ComboBox" - {
    "shows the choice, and all options when it opens" in {
      val paper = FormField("p", offset, Rule.any[Paper])
      HtmlSnapshot.mounted(combo(paper)) { root =>
        assert(root.input("#p").value == "Offset" && root.attr("aria-expanded") == "false" && !root.has(".mp-options"))
        assert(!root.key("ArrowDown"))
        // Options of a group are together, whatever the order of the values.
        assert(root.names == List(matte.name, gloss.name, "Offset", "Vinyl"))
        assert(root.active == "Offset" && root.attr("aria-activedescendant") == "p-list-2")
        assert(root.textOf("[aria-selected='true'] .mp-option-name") == "Offset")
        root.pick(3)
        assert(paper.now() == vinyl && root.input("#p").value == "Vinyl" && !root.has(".mp-options"))
      }
    }

    "finds without diacritics, in the second line and the group too" in {
      val paper = FormField("p", offset, Rule.any[Paper])
      HtmlSnapshot.mounted(combo(paper)) { root =>
        root.enter("#p", "PAPIR lesk")
        assert(root.names == List(gloss.name) && root.textOf("mark") == "papír")
        assert(root.textOf(".mp-options-foot span") == "1 of 4")
        root.enter("#p", "300")
        assert(root.names == List(matte.name))
        root.enter("#p", "nothing")
        assert(root.names.isEmpty && root.textOf(".mp-options-empty") == "No matching options")
        root.enter("#p", "uncoated")
        assert(!root.key("Enter")) // must not submit the form
        assert(paper.now() == offset)
      }
    }

    "moves with the keyboard, and Enter in a closed one submits" in {
      val paper = FormField("p", matte, Rule.any[Paper])
      HtmlSnapshot.mounted(combo(paper)) { root =>
        assert(root.key("Enter"))
        root.key("ArrowDown")
        root.key("ArrowUp")
        assert(root.active == "Vinyl")
        root.key("ArrowDown")
        assert(root.active == matte.name)
        root.key("End")
        assert(root.active == "Vinyl")
        root.key("Home")
        root.key("PageDown")
        assert(root.active == "Vinyl")
        root.key("Enter")
        assert(paper.now() == vinyl)
      }
    }

    "drops the text when it is left or closed without a choice" in {
      val paper = FormField("p", matte, Rule.any[Paper])
      HtmlSnapshot.mounted(combo(paper)) { root =>
        root.enter("#p", "vin")
        root.key("Escape")
        assert(root.input("#p").value == matte.name && !root.has(".mp-options"))
        root.enter("#p", "")
        root.leave("#p")
        assert(paper.now() == matte && root.input("#p").value == matte.name)
      }
    }

    "an optional one can be emptied, and says when it must not be" in {
      val paper = FormField("p", Option.empty[Paper], Rule.chosen[Paper])
      HtmlSnapshot.mounted(ComboBox.optional(paper, "Paper")(papers, _.name)(_.required)) { root =>
        assert(root.input("#p").placeholder == "Choose…" && !root.has("button"))
        root.leave("#p")
        assert(root.textOf("#p-msg") == "This field is required")
        root.enter("#p", "vin")
        root.key("Enter")
        assert(paper.now().contains(vinyl) && root.textOf("#p-msg") == "")
        root.click("button[aria-label='Clear: Paper']")
        assert(paper.now().isEmpty && root.input("#p").value == "")
        paper.edit(Some(matte))
        root.enter("#p", "")
        root.leave("#p")
        assert(paper.now().isEmpty)
      }
    }

    "shows the old choice again when its owner refuses the new one, and does not open while read-only" in {
      val paper = Ref.make(matte)
      val fixed = Ref.make(false)
      HtmlSnapshot.mounted(
        ComboBox(FieldPort.of("p", paper.signal)(_ => IO.unit), "Paper")(papers, _.name)(_.readOnly <-- fixed)
      ) { root =>
        root.enter("#p", "vin")
        root.key("Enter")
        assert(root.input("#p").value == matte.name)
        fixed.setNow(true)
        root.key("ArrowDown")
        assert(!root.has(".mp-options"))
      }
    }
  }

  "MultiSelect" - {
    "collects chips, and Backspace removes the last" in {
      val some = FormField("p", Set(vinyl), Rule.someChosen[Paper])
      HtmlSnapshot.mounted(MultiSelect(some, "Papers")(papers, _.name)()) { root =>
        assert(root.chips == List("Vinyl"))
        root.key("ArrowDown")
        root.pick(1)
        assert(some.now() == Set(vinyl, offset) && root.has(".mp-options"))
        assert(root.querySelectorAll("[aria-selected='true']").length == 2)
        root.enter("#p", "x")
        root.key("Backspace")
        assert(some.now().size == 2)
        root.enter("#p", "")
        root.key("Backspace")
        assert(some.now() == Set(offset) && root.chips == List("Offset"))
        root.click("button[aria-label='Clear: Offset']")
        assert(some.now().isEmpty)
        root.leave("#p")
        assert(root.textOf("#p-msg") == "This field is required" && !root.has(".mp-options"))
      }
    }
  }
end ComboBoxSpec
