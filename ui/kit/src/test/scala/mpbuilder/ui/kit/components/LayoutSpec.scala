package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.KitDomTest.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.i18n.Locale
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom

object LayoutSpec extends ZSpec:

  private def attr(root: dom.Element, selector: String, name: String): String =
    root.el[dom.Element](selector).getAttribute(name)

  "a card is a section named by its title" in {
    val title = Var("Payment")
    HtmlSnapshot.mounted(
      Card(_.title(title.signal), _.subtitle("Due in 14 days"), _.actions(Button("Edit")(_.small)), idAttr := "c")(
        Card(_.section, _.title("Bank"))(span("CZ65"))
      )
    ) { root =>
      assert(attr(root, "section#c", "aria-label") == "Payment" && root.textOf("#c h2") == "Payment")
      assert(root.textOf("#c section h3") == "Bank" && root.textOf("#c > .mp-card-head button") == "Edit")
      title.set("Paid")
      assert(attr(root, "section#c", "aria-label") == "Paid" && root.textOf("#c h2") == "Paid")
    }
  }

  "a card without a title has no title row" in {
    HtmlSnapshot.mounted(Card()(span("x")))(root => assert(!root.has(".mp-card-head")))
  }

  "folds" - {
    "a single accordion closes the others, but not folds inside" in {
      HtmlSnapshot.mounted(
        Accordion(_.single)(
          Fold("A")(_.startsOpen, idAttr := "a")(Fold("Inner")(_.startsOpen, idAttr := "inner")("text")),
          Fold("B")(idAttr := "b")("text")
        )
      ) { root =>
        val (a, b) = (root.el[dom.Element]("#a"), root.el[dom.Element]("#b"))
        assert(a.hasAttribute("open") && !b.hasAttribute("open"))
        b.setAttribute("open", "")
        val _ = b.dispatchEvent(new dom.Event("toggle"))
        assert(!a.hasAttribute("open") && b.hasAttribute("open"))
        assert(root.el[dom.Element]("#inner").hasAttribute("open"))
      }
    }

    "can keep their state in a ref" in {
      val open = VarRef(false)
      HtmlSnapshot.mounted(Fold("A")(_.open(open), idAttr := "a")("text")) { root =>
        val a = root.el[dom.Element]("#a")
        open.unsafeSet(true)
        assert(a.hasAttribute("open"))
        a.removeAttribute("open")
        val _ = a.dispatchEvent(new dom.Event("toggle"))
        assert(!open.now())
      }
    }
  }

  "a stepper says where the process is, in words of the chosen language" in {
    val steps = Var(Seq(Step("Placed", StepState.Current), Step("Printed", StepState.Upcoming)))
    HtmlSnapshot.mounted(Stepper("Order", steps.signal)()) { root =>
      val first = root.el[dom.Element]("ol[aria-label=Order] > li")
      assert(first.getAttribute("aria-current") == "step" && first.textContent.contains("current step"))
      steps.set(Seq(Step("Placed", StepState.Done), Step("Printed", StepState.Waiting, Some("Paper is missing"))))
      assert(root.el[dom.Element]("li") eq first)
      assert(first.getAttribute("aria-current") == "false" && first.textContent.contains("done"))
      assert(root.textOf("li:last-child").contains("on hold") && root.textOf(".mp-step-note") == "Paper is missing")
      i18n.language.unsafeSet(Locale("cs"))
      try assert(root.textOf("li:last-child").contains("pozastaveno"))
      finally i18n.language.unsafeSet(Locale("en"))
    }
  }

  "breadcrumbs are links, buttons or names, and the last one is this page" in {
    val clicks = VarRef(0)
    HtmlSnapshot.mounted(
      Breadcrumbs(
        Crumb("Home")(_.href := "#/"),
        Crumb("Catalog")(onClick.run(clicks.update(_ + 1))),
        Crumb("Cards")(),
        Crumb("Visit cards")(_.href := "#/here")
      )
    ) { root =>
      assert(attr(root, "nav", "aria-label") == "Breadcrumbs" && attr(root, "nav a", "href") == "#/")
      assert(root.el[dom.Element]("nav").querySelectorAll("a, button").length == 2)
      assert(root.textOf("[aria-current=page]") == "Visit cards")
      root.click("nav button")
      assert(clicks.now() == 1)
    }
  }

  "facts are a description list" in {
    HtmlSnapshot.mounted(Facts(_.columns := 2)(Fact("E-mail")("a@b.cz"), Fact("Phone")(span("601")))) { root =>
      assert(root.textOf("dl dt") == "E-mail" && root.textOf("dl > div:last-child dd") == "601")
    }
  }

  "a KPI is a link, a button or plain text" in {
    val opened = VarRef(false)
    val value  = Var("3")
    HtmlSnapshot.mounted(
      div(
        Kpi("Orders", value.signal)(_.href := "#/orders", _.icon := Icon.Inbox, idAttr := "a"),
        Kpi("Late", "1")(_.action(opened.set(true)), _.tone := Tone.Danger, idAttr     := "b"),
        Kpi("Margin", "20 %")(_.hint := "last month", idAttr                           := "c"),
        Kpi("Net", "1 200 Kč")(_.small, idAttr                                         := "d")
      )
    ) { root =>
      assert(attr(root, "a#a", "href") == "#/orders" && root.has("div#c") && root.textOf("#c").contains("last month"))
      value.set("4")
      assert(root.textOf("#a .mp-kpi-number") == "4")
      root.click("button#b")
      assert(opened.now() && root.has("#b.mp-tone-danger"))
      assert(root.has("#d.mp-kpi-sm") && !root.has("#c.mp-kpi-sm"))
    }
  }

  "badges and counts follow their signals" in {
    val (tone, count) = (Var(Tone.Success), Var(0))
    HtmlSnapshot.mounted(
      div(Badge("Paid")(_.tone <-- tone.signal, idAttr := "b"), CountBadge(count.signal)(_.max := 99, idAttr := "n"))
    ) { root =>
      assert(root.has("#b.mp-tone-success") && root.has("#n[hidden]"))
      tone.set(Tone.Danger)
      count.set(120)
      assert(root.has("#b.mp-tone-danger") && !root.has("#b.mp-tone-success"))
      assert(!root.has("#n[hidden]") && root.textOf("#n") == "99+")
    }
  }

  "an avatar shows initials, and says the name only when asked to" in {
    assert(
      Avatar.initials("Jana Marie Nováková") == "JN" && Avatar.initials("eva") == "EV" && Avatar.initials("") == "?"
    )
    HtmlSnapshot.mounted(div(Avatar("Jana Nováková")(idAttr := "a"), Avatar("Eva Malá")(_.named, idAttr := "b"))) {
      root =>
        assert(root.textOf("#a") == "JN" && attr(root, "#a", "aria-hidden") == "true")
        assert(attr(root, "#b", "role") == "img" && attr(root, "#b", "aria-label") == "Eva Malá")
    }
  }

  "an empty state offers what to do" in {
    val clicked = VarRef(false)
    HtmlSnapshot.mounted(
      EmptyState(Icon.Cart, "Nothing here")(
        _.text := "Add something",
        _.action(Button("Add")(onClick.run(clicked.set(true))))
      )
    ) { root =>
      assert(root.textOf("h3") == "Nothing here" && root.textOf("p") == "Add something")
      root.click("button")
      assert(clicked.now())
    }
  }

  "an error state says what failed and loads again" in {
    val (loads, busy, detail) = (VarRef(0), VarRef(false), VarRef(""))
    HtmlSnapshot.mounted(
      ErrorState("Orders did not load")(
        _.text := "Check the connection",
        _.detail <-- detail,
        _.onRetry(loads.update(_ + 1)),
        _.busy <-- busy,
        idAttr := "e"
      )
    ) { root =>
      assert(root.has("#e.mp-empty[role=alert]") && root.textOf("h3") == "Orders did not load")
      assert(root.textOf("p") == "Check the connection" && !root.has("code"))
      detail.unsafeSet("HTTP 503")
      assert(root.textOf("code") == "HTTP 503" && root.textOf("button") == "Try again")
      root.click("button")
      busy.unsafeSet(true)
      root.click("button")
      assert(loads.now() == 1 && attr(root, "button", "aria-busy") == "true")
      busy.unsafeSet(false)
      root.click("button")
      assert(loads.now() == 2)
      inCzech(assert(root.textOf("button") == "Zkusit znovu"))
    }
    HtmlSnapshot.mounted(ErrorState("x")(_.compact)) { root =>
      assert(root.has(".mp-error-state.mp-empty-compact") && !root.has("button"))
    }
  }

  "every icon draws something of its own" in {
    val drawn = Icon.values.toList.map(icon => HtmlSnapshot(Icons(icon)))
    assert(drawn.forall(html => html.contains("<path") || html.contains("<circle") || html.contains("<rect")))
    assert(drawn.distinct.size == drawn.size)
  }
end LayoutSpec
