package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.testkit.CESpec
import mpbuilder.ui.kit.components.KitDomTest.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import org.scalajs.dom

class OverlaySpec extends CESpec:

  private def focused: String = Option(dom.document.activeElement).fold("")(_.id)

  private def button_(name: String)(mods: UI*): HtmlElement = button(typ := "button", idAttr := name, mods)

  "a modal layer" - {
    def page(open: Ref[Boolean]) = div(
      button_("opener")(onClick.run(open.set(true))),
      child.maybe <-- open.signal.map(
        Option.when(_)(
          div(
            idAttr := "panel",
            button_("close")(Overlay.focusLast),
            L.input(idAttr := "first"),
            button_("last")(),
            Overlay.modal(open.set(false))
          )
        )
      )
    )

    "takes the focus, keeps Tab inside and gives the focus back" in {
      val open = Ref.make(false)
      HtmlSnapshot.mounted(page(open)) { root =>
        root.el[dom.HTMLElement]("#opener").focus()
        root.click("#opener")
        assert(focused == "first" && dom.document.body.style.overflow == "hidden")
        root.el[dom.HTMLElement]("#last").focus()
        val _ = root.press("#last", "Tab")
        assert(focused == "close")
        val _ = root.press("#close", "Escape")
        assert(!open.now() && focused == "opener" && dom.document.body.style.overflow == "")
      }
    }

    "leaves Escape to a control that uses it" in {
      val open  = Ref.make(true)
      val query = Ref.make("x")
      HtmlSnapshot.mounted(
        div(
          child.maybe <-- open.signal.map(
            Option.when(_)(
              div(
                onKeyDown.filter(_ => query.now().nonEmpty).stopPropagation --> (_ => query.setNow("")),
                L.input(idAttr := "q"),
                Overlay.modal(open.set(false))
              )
            )
          )
        )
      ) { root =>
        val _ = root.press("#q", "Escape")
        assert(open.now() && query.now().isEmpty)
        val _ = root.press("#q", "Escape")
        assert(!open.now())
      }
    }
  }

  "a popup closes on a click outside, above a modal that stays" in {
    val (dialog, list) = (Ref.make(true), Ref.make(false))
    HtmlSnapshot.mounted(
      div(
        child.maybe <-- dialog.signal.map(
          Option.when(_) {
            val trigger = button_("trigger")(onClick.run(list.update(!_)))
            div(
              trigger,
              child.maybe <-- list.signal.map(
                Option.when(_)(div(button_("item")(), Overlay.popup(list.set(false), trigger.ref)))
              ),
              button_("other")(),
              Overlay.modal(dialog.set(false))
            )
          }
        )
      )
    ) { root =>
      root.click("#trigger")
      assert(list.now() && focused == "item")
      root.click("#item")
      assert(list.now())
      root.click("#other")
      assert(!list.now() && dialog.now())
      root.click("#trigger")
      val _ = root.press("#item", "Escape")
      assert(!list.now() && dialog.now())
      val _ = root.press("#trigger", "Escape")
      assert(!dialog.now())
    }
  }
