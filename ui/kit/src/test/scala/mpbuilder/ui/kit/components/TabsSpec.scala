package mpbuilder.ui.kit.components

import cats.effect.IO
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.testkit.CESpec
import mpbuilder.ui.kit.components.KitDomTest.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.state.Ref
import org.scalajs.dom

class TabsSpec extends CESpec:

  private def selected(root: dom.Element): List[String] =
    root.querySelectorAll("[role=tab][aria-selected=true]").toList.map(_.textContent)

  private def stops(root: dom.Element): List[String] =
    root.querySelectorAll("[role=tab][tabindex='0']").toList.map(_.textContent)

  private def press(root: dom.Element, key: String): Unit =
    val _ = root.press("[role=tab][tabindex='0']", key)

  "arrow keys, Home and End show another tab and keep the focus" in {
    val tab = Ref.make("a")
    HtmlSnapshot.mounted(Tabs(FieldPort.over("t", tab), "Parts")(Seq("a", "b", "c"), _.toUpperCase)()) { root =>
      assert(root.el[dom.Element]("[role=tablist]").getAttribute("aria-label") == "Parts")
      root.el[dom.HTMLElement]("[role=tab]").focus()
      press(root, "ArrowLeft")
      assert(tab.now() == "c" && selected(root) == List("C") && stops(root) == List("C"))
      assert(dom.document.activeElement.textContent == "C")
      press(root, "ArrowRight")
      assert(tab.now() == "a")
      press(root, "End")
      assert(tab.now() == "c")
      press(root, "Home")
      assert(tab.now() == "a" && dom.document.activeElement.textContent == "A")
    }
  }

  "the owner may refuse a change" in {
    val tab  = Ref.make("a")
    val port = FieldPort.of("t", tab.signal)(to => IO.whenA(to != "b")(tab.set(to)))
    HtmlSnapshot.mounted(Tabs(port, "Parts")(Seq("a", "b"), _.toUpperCase)()) { root =>
      root.el[dom.HTMLElement]("[role=tab]").focus()
      press(root, "ArrowRight")
      assert(selected(root) == List("A") && dom.document.activeElement.textContent == "A")
    }
  }

  "the panel is named by the active tab and holds only its content" in {
    val tab    = Ref.make("a")
    val counts = Var(Map("b" -> 0))
    HtmlSnapshot.mounted(
      Tabs(FieldPort.over("t", tab), "Parts")(Seq("a", "b"), _.toUpperCase)(
        _.panels(x => span(s"content $x")),
        _.count(x => counts.signal.map(_.get(x)))
      )
    ) { root =>
      val panel = root.el[dom.Element]("[role=tabpanel]")
      def name  = root.textOf(s"#${panel.getAttribute("aria-labelledby")}")
      assert(root.el[dom.Element]("[role=tab]").getAttribute("aria-controls") == panel.id)
      assert(panel.textContent == "content a" && name == "A" && root.textOf("#t-tab-1") == "B0")
      root.click("#t-tab-1")
      assert(panel.textContent == "content b" && name == "B")
      counts.set(Map("b" -> 5))
      assert(root.textOf("#t-tab-1") == "B5")
    }
  }

  "tabs keep their elements when others come and go" in {
    val (tab, all) = (Ref.make("b"), Var(Seq("a", "b")))
    HtmlSnapshot.mounted(Tabs(FieldPort.over("t", tab), "Parts")(all.signal, _.toUpperCase)()) { root =>
      val b = root.el[dom.Element]("#t-tab-1")
      all.set(Seq("b", "c"))
      assert(root.el[dom.Element]("#t-tab-0") eq b)
      all.set(Seq("a", "c"))
      assert(selected(root).isEmpty && stops(root) == List("A"))
    }
  }
end TabsSpec
