package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.testkit.CESpec
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import org.scalajs.dom

import KitDomTest.*

class ButtonSpec extends CESpec:

  private def classes(e: dom.Element): Set[String] = e.getAttribute("class").split(' ').toSet

  "Button" - {
    "never submits a form unless asked to" in {
      HtmlSnapshot.mounted(
        UI.fragment(Button("Clear")(idAttr := "a"), Button("Save")(_.primary, _.submit, idAttr := "b"))
      ) { root =>
        assert(root.el[dom.Element]("#a").getAttribute("type") == "button")
        assert(root.el[dom.Element]("#b").getAttribute("type") == "submit")
        assert(classes(root.el("#a")).contains("mp-btn-secondary") && classes(root.el("#b")).contains("mp-btn-primary"))
      }
    }

    "a busy one shows a spinner in place of its icon, keeps the focus and ignores clicks" in {
      val busy   = Var(true)
      val clicks = Var(0)
      HtmlSnapshot.mounted(
        Button("Save")(
          _.icon := Icon.Check,
          _.busy <-- busy.signal,
          onClick --> (_ => clicks.update(_ + 1)),
          idAttr := "b"
        )
      ) { root =>
        val b = root.el[dom.HTMLButtonElement]("#b")
        assert(b.getAttribute("aria-busy") == "true" && b.getAttribute("aria-disabled") == "true" && !b.disabled)
        assert(root.has(".mp-spinner") && !root.has("svg"))
        root.click("#b")
        assert(clicks.now() == 0)
        busy.set(false)
        assert(!root.has(".mp-spinner") && root.has("svg"))
        root.click("#b")
        assert(clicks.now() == 1)
        assert(root.el[dom.Element]("#b") eq b)
      }
    }

    "a busy submit button does not submit" in {
      val sent = Var(0)
      HtmlSnapshot.mounted(
        form(
          onSubmit.preventDefault --> (_ => sent.update(_ + 1)),
          Button("Save")(_.submit, _.busy := true, idAttr := "busy"),
          Button("Save")(_.submit, idAttr                 := "ready")
        )
      ) { root =>
        root.click("#busy")
        assert(sent.now() == 0)
        root.click("#ready")
        assert(sent.now() == 1)
      }
    }

    "says its state and the spoken label" in {
      val count = Var(3)
      HtmlSnapshot.mounted(
        Button("Remove")(
          _.spoken   := "Remove Flyers",
          _.pressed  := true,
          _.expanded := false,
          _.count <-- count.signal,
          idAttr := "b"
        )
      ) { root =>
        val b = root.el[dom.Element]("#b")
        assert(b.getAttribute("aria-label") == "Remove Flyers")
        assert(b.getAttribute("aria-pressed") == "true" && b.getAttribute("aria-expanded") == "false")
        assert(classes(b).contains("mp-btn-on") && root.textOf(".mp-count-pill") == "3")
        count.set(0)
        assert(!root.has(".mp-count-pill"))
      }
    }

    "a link is an anchor, without an address while it is disabled" in {
      val off = Var(true)
      HtmlSnapshot.mounted(Button("Open")(_.href := "#/orders", _.disabled <-- off.signal, idAttr := "b")) { root =>
        val b = root.el[dom.Element]("#b")
        assert(b.tagName == "A" && !b.hasAttribute("href") && b.getAttribute("aria-disabled") == "true")
        off.set(false)
        assert(b.getAttribute("href") == "#/orders" && b.getAttribute("aria-disabled") == "false")
      }
    }

    "looks for coloured backgrounds, menus and headers" in {
      HtmlSnapshot.mounted(
        UI.fragment(
          Button("Start")(_.primary, _.large, _.onColor, idAttr                          := "light"),
          Button("Start")(_.onColor, idAttr                                              := "glass"),
          Button("Orders")(_.ghost, _.fullWidth, _.alignStart, _.current := true, idAttr := "item"),
          Button("Orders")(_.icon := Icon.Cart, _.iconOnCompact, idAttr                  := "compact"),
          Button("Jana")(_.leading(span("JN")), _.trailing(span("Gold")), idAttr         := "account")
        )
      ) { root =>
        assert(
          classes(root.el("#light")).contains("mp-btn-light") && classes(root.el("#glass")).contains("mp-btn-glass")
        )
        val item = root.el[dom.Element]("#item")
        assert(item.getAttribute("aria-current") == "page")
        assert(Set("mp-btn-on", "mp-btn-start", "mp-btn-full").subsetOf(classes(item)))
        assert(
          root.el[dom.Element]("#compact").getAttribute("aria-label") == "Orders" && root.has("#compact .mp-hide-lg")
        )
        assert(root.textOf("#account") == "JNJanaGold")
      }
    }
  }

  "IconButton always has a name" in {
    HtmlSnapshot.mounted(IconButton(Icon.Close, "Close")(_.small, _.danger, _.tooltip, _.count := 120, idAttr := "b")) {
      root =>
        val b = root.el[dom.Element]("#b")
        assert(b.getAttribute("aria-label") == "Close" && b.getAttribute("data-tooltip") == "Close")
        assert(b.getAttribute("type") == "button" && classes(b).contains("mp-icon-btn-danger"))
        assert(root.textOf(".mp-count-badge") == "99+")
    }
  }
end ButtonSpec
