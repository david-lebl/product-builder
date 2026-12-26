package mpbuilder.ui.kit.components

import cats.effect.IO
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.testkit.CESpec
import mpbuilder.ui.kit.components.KitDomTest.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.state.Ref
import org.scalajs.dom

class ChoicesSpec extends CESpec:

  private enum Size derives CanEqual:
    case S, M, L

  private val sizes = Size.values.toSeq

  extension (root: dom.Element)
    /** The names of the ticked inputs. */
    private def chosen: List[String] =
      root.querySelectorAll("input").toList.collect {
        case in: dom.HTMLInputElement if in.checked => in.closest("label").textContent
      }
    private def choose(n: Int): Unit = root.click(s".mp-choice:nth-child($n) input")

  "Checkbox" - {
    "is ticked by its label, and says why it must be" in {
      val terms = FormField("terms", false, Rule.ticked)
      HtmlSnapshot.mounted(Checkbox(terms, "I agree")(_.required, _.help := "Before you order")) { root =>
        assert(root.input("#terms").getAttribute("aria-labelledby") == "terms-label")
        assert(root.textOf("#terms-label") == "I agree" && root.textOf("#terms-msg") == "Before you order")
        root.leave("#terms")
        assert(root.textOf("#terms-msg") == "This field is required")
        assert(root.input("#terms").getAttribute("aria-invalid") == "true")
        root.click("label")
        assert(terms.now() && root.input("#terms").checked && root.textOf("#terms-msg") == "Before you order")
      }
    }

    "shows the old value again when its owner refuses the new one" in {
      val on = Ref.make(false)
      HtmlSnapshot.mounted(Checkbox(FieldPort.of("c", on.signal)(_ => IO.unit), "Always off")()) { root =>
        root.click("#c")
        assert(!root.input("#c").checked)
        on.setNow(true)
        assert(root.input("#c").checked)
      }
    }

    "can be partly ticked" in {
      val some = Ref.make(true)
      val port = FormField("all", false, Rule.any[Boolean])
      HtmlSnapshot.mounted(Checkbox(port, "All")(_.indeterminate <-- some)) { root =>
        assert(root.input("#all").indeterminate)
        root.click("#all")
        assert(port.now() && root.input("#all").checked && !root.input("#all").indeterminate)
      }
    }

    "a switch is announced as one, and a read-only one cannot be changed" in {
      val on    = Ref.make(true)
      val fixed = Ref.make(false)
      HtmlSnapshot.mounted(Switch(FieldPort.over("s", on), "Active")(_.readOnly <-- fixed)) { root =>
        assert(root.input("#s").getAttribute("role") == "switch" && root.input("#s").checked)
        root.click("#s")
        assert(!on.now())
        fixed.setNow(true)
        root.click("#s")
        assert(!on.now() && root.input("#s").disabled)
      }
    }
  }

  "RadioGroup" - {
    "passes typed values and follows its port" in {
      val size = FormField("size", Size.M, Rule.any[Size])
      HtmlSnapshot.mounted(RadioGroup(size, "Size")(sizes, _.toString)()) { root =>
        assert(root.el[dom.Element]("#size").getAttribute("role") == "radiogroup")
        assert(root.el[dom.Element]("#size").getAttribute("aria-labelledby") == "size-label")
        assert(root.chosen == List("M"))
        root.choose(3)
        assert(size.now() == Size.L && root.chosen == List("L"))
        size.edit(Size.S)
        assert(root.chosen == List("S"))
      }
    }

    "shows the old choice again when its owner refuses the new one" in {
      val size = Ref.make(Size.M)
      HtmlSnapshot.mounted(RadioGroup(FieldPort.of("size", size.signal)(_ => IO.unit), "Size")(sizes, _.toString)()) {
        root =>
          root.choose(1)
          assert(root.chosen == List("M"))
      }
    }

    "starts empty when optional, and can offer nothing as a choice" in {
      val size = FormField("size", Option.empty[Size], Rule.chosen[Size])
      HtmlSnapshot.mounted(RadioGroup.optional(size, "Size")(sizes, _.toString)(_.required)) { root =>
        assert(root.chosen.isEmpty)
        size.blur()
        assert(root.textOf("#size-msg") == "This field is required")
        root.choose(1)
        assert(size.now().contains(Size.S) && root.textOf("#size-msg") == "")
      }
      HtmlSnapshot.mounted(RadioGroup.optional(size, "Size", empty = Some("Any"))(sizes, _.toString)()) { root =>
        root.choose(1)
        assert(size.now().isEmpty && root.chosen == List("Any"))
      }
    }

    "keeps the elements of choices that stay, and two copies of a field do not disturb each other" in {
      val size    = FormField("size", Size.M, Rule.any[Size])
      val offered = Ref.make(sizes)
      def group   = RadioGroup(size, "Size")(offered.signal, _.toString)(_.pills)
      HtmlSnapshot.mounted(div(div(cls := "a", group), div(cls := "b", group))) { root =>
        val middle = root.input(".a .mp-choice:nth-child(2) input")
        offered.setNow(sizes.drop(1))
        assert(root.input(".a .mp-choice:nth-child(1) input") eq middle)
        assert(root.chosen == List("M", "M"))
        root.click(".b .mp-choice:nth-child(2) input")
        assert(root.chosen == List("L", "L"))
      }
    }

    "shows more about a choice, and why it cannot be made" in {
      val size = FormField("size", Size.S, Rule.any[Size])
      val sold = Ref.make(true)
      HtmlSnapshot.mounted(
        RadioGroup(size, "Size")(sizes, _.toString)(
          _.cards(3),
          _.describe(s => s"Size ${s.ordinal}"),
          _.trailing(s => span(cls := "price", s"${s.ordinal * 10}")),
          _.optionDisabled(s => if s == Size.L then sold.signal else false)
        )
      ) { root =>
        assert(root.textOf(".mp-choice:nth-child(2)") == "MSize 110")
        assert(root.input(".mp-choice:nth-child(3) input").disabled)
        root.choose(3)
        assert(size.now() == Size.S)
        sold.setNow(false)
        root.choose(3)
        assert(size.now() == Size.L)
      }
    }
  }

  "CheckboxGroup collects a set and reports an empty one" in {
    val picked = FormField("sizes", Set.empty[Size], Rule.someChosen[Size])
    HtmlSnapshot.mounted(CheckboxGroup(picked, "Sizes")(sizes, _.toString)(_.horizontal, _.required)) { root =>
      assert(root.el[dom.Element]("#sizes").getAttribute("role") == "group")
      root.choose(1)
      root.choose(3)
      assert(picked.now() == Set(Size.S, Size.L) && root.chosen == List("S", "L"))
      root.choose(1)
      root.choose(3)
      picked.blur()
      assert(picked.now().isEmpty && root.textOf("#sizes-msg") == "This field is required")
    }
  }

  "FilterPills" - {
    def pressed(root: dom.Element): List[String] =
      root.querySelectorAll("[aria-pressed='true']").toList.map(_.textContent)

    "take one filter back when it is pressed again" in {
      val size = Ref.make(Option.empty[Size])
      HtmlSnapshot.mounted(
        FilterPills.optional(FieldPort.over("f", size), "Size", empty = Some("All"))(sizes, _.toString)(
          _.count(_.ordinal)
        )
      ) { root =>
        assert(pressed(root) == List("All") && root.el[dom.Element]("#f").getAttribute("aria-label") == "Size")
        root.click("button:nth-child(3)")
        assert(size.now().contains(Size.M) && pressed(root) == List("M1"))
        root.click("button:nth-child(3)")
        assert(size.now().isEmpty)
      }
    }

    "combine several, or keep exactly one" in {
      val many = Ref.make(Set.empty[Size])
      HtmlSnapshot.mounted(FilterPills.many(FieldPort.over("f", many), "Size")(sizes, _.toString)()) { root =>
        root.click("button:nth-child(1)")
        root.click("button:nth-child(2)")
        root.click("button:nth-child(1)")
        assert(many.now() == Set(Size.M))
      }
      val one = Ref.make(Size.S)
      HtmlSnapshot.mounted(FilterPills(FieldPort.over("f", one), "Size")(sizes, _.toString)()) { root =>
        root.click("button:nth-child(1)")
        assert(one.now() == Size.S && pressed(root) == List("S"))
      }
    }
  }
end ChoicesSpec
