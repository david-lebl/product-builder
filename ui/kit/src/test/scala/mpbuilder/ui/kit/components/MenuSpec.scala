package mpbuilder.ui.kit.components

import cats.effect.IO
import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.testkit.CESpec
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.KitDomTest.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import org.scalajs.dom

class MenuSpec extends CESpec:

  private def focused: String = Option(dom.document.activeElement).fold("")(_.id)

  "Menu" - {
    def menu(chosen: Ref[List[String]]) = Menu("Actions")(
      _.button(idAttr := "btn"),
      MenuItem("Edit")(_.icon := Icon.Pencil, idAttr := "edit", onClick.run(chosen.update(_ :+ "edit"))),
      MenuItem("Copy")(_.disabled := true, idAttr    := "copy", onClick.run(chosen.update(_ :+ "copy"))),
      MenuDivider,
      MenuItem("Orders")(
        _.href := "#/orders",
        idAttr := "orders",
        onClick.preventDefault.run(chosen.update(_ :+ "orders"))
      ),
      MenuItem("Delete")(_.danger, idAttr := "delete", onClick.run(chosen.update(_ :+ "delete")))
    )

    def isOpen(root: dom.Element): Boolean =
      val open = root.has("[role=menu]")
      assert(root.el[dom.Element]("#btn").getAttribute("aria-expanded") == open.toString)
      open

    "opens with roles and a name, chooses once and gives the focus back" in {
      val chosen = Ref.make(List.empty[String])
      HtmlSnapshot.mounted(menu(chosen)) { root =>
        assert(!isOpen(root) && root.el[dom.Element]("#btn").getAttribute("aria-haspopup") == "menu")
        root.click("#btn")
        assert(isOpen(root) && focused == "edit")
        assert(root.el[dom.Element]("[role=menu]").getAttribute("aria-label") == "Actions")
        assert(root.querySelectorAll("[role=menuitem]").length == 4 && root.has("[role=separator]"))
        root.click("#edit > span")
        assert(!isOpen(root) && focused == "btn" && chosen.now() == List("edit"))
        root.click("#btn")
        root.click("#btn")
        assert(!isOpen(root))
      }
    }

    "moves with the arrow keys, Home, End and the first letter" in {
      HtmlSnapshot.mounted(menu(Ref.make(Nil))) { root =>
        def go(key: String): String =
          val _ = root.press(s"#$focused", key)
          focused
        root.el[dom.HTMLElement]("#btn").focus()
        assert(go("ArrowUp") == "delete" && isOpen(root))
        assert(go("ArrowDown") == "edit")
        assert(go("ArrowUp") == "delete")
        assert(go("ArrowUp") == "orders")
        assert(go("Home") == "edit")
        assert(go("End") == "delete")
        assert(go("c") == "copy")
        assert(go("O") == "orders")
        assert(go("x") == "orders")
        assert(go("Escape") == "btn" && !isOpen(root))
        assert(go("ArrowDown") == "edit")
      }
    }

    "closes on Tab without holding it back" in {
      HtmlSnapshot.mounted(menu(Ref.make(Nil))) { root =>
        root.click("#btn")
        assert(root.press("#edit", "Tab"))
        assert(!isOpen(root) && focused == "btn")
      }
    }

    "a disabled item does nothing, and Space follows a link" in {
      val chosen = Ref.make(List.empty[String])
      HtmlSnapshot.mounted(menu(chosen)) { root =>
        root.click("#btn")
        root.click("#copy")
        assert(isOpen(root) && chosen.now().isEmpty)
        root.el[dom.HTMLElement]("#orders").focus()
        val _ = root.press("#orders", " ")
        assert(chosen.now() == List("orders") && !isOpen(root))
      }
    }

    "a dialog opened from an item gives the focus back to the button" in {
      val open = Ref.make(false)
      HtmlSnapshot.mounted(
        div(
          Menu("Actions")(_.button(idAttr := "btn"), MenuItem("Edit")(idAttr := "edit", onClick.run(open.set(true)))),
          Dialog("d", "Title", open)(_.body(L.input(idAttr := "in")))
        )
      ) { root =>
        root.click("#btn")
        root.click("#edit")
        assert(!isOpen(root) && focused == "in")
        val _ = root.press("#in", "Escape")
        assert(!open.now() && focused == "btn")
      }
    }

    "takes another control as its button" in {
      HtmlSnapshot.mounted(
        Menu("More")(
          _.trigger(IconButton(Icon.More, "More")(idAttr := "btn")),
          _.alignEnd,
          MenuItem("A")(idAttr := "a")
        )
      ) { root =>
        root.click("#btn")
        assert(isOpen(root) && root.has(".mp-popup-end"))
      }
    }
  }

  "Popover" - {
    "opens from its trigger, wires it and closes on a click outside" in {
      val open = Ref.make(false)
      HtmlSnapshot.mounted(
        div(
          Popover("filter", "Filter", open)(Button("Filter")(idAttr := "btn"))(
            _.body(L.input(idAttr := "in")),
            _.alignEnd
          ),
          p(idAttr := "outside")
        )
      ) { root =>
        val button = root.el[dom.Element]("#btn")
        assert(button.getAttribute("aria-expanded") == "false" && button.getAttribute("aria-haspopup") == "dialog")
        root.click("#btn")
        assert(open.now() && focused == "in")
        assert(button.getAttribute("aria-expanded") == "true" && button.getAttribute("aria-controls") == "filter")
        assert(root.el[dom.Element]("#filter[role=dialog]").getAttribute("aria-label") == "Filter")
        root.click("#in")
        assert(open.now())
        root.click("#outside")
        assert(!open.now())
        root.click("#btn")
        root.click("#btn")
        assert(!open.now())
      }
    }

    "can leave the focus on a text field, and takes a derived state" in {
      val text = Ref.make("")
      HtmlSnapshot.mounted(
        Popover("hints", "Hints", text.signal.map(_.nonEmpty), text.set(""))(
          L.input(idAttr := "in", controlled(value <-- text.signal, onInput.mapToValue --> text.writer))
        )(_.keepFocus, _.body(Button("Hint")(idAttr := "hint")))
      ) { root =>
        root.el[dom.HTMLElement]("#in").focus()
        root.enter("#in", "a")
        assert(root.has("#hint") && focused == "in")
        val _ = root.press("#in", "Escape")
        assert(!root.has("#hint") && focused == "in" && text.now().isEmpty)
      }
    }
  }
end MenuSpec
