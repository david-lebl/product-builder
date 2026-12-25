package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{Button as _, *}
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.KitI18n
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.testkit.Dom
import org.scalajs.dom
import zio.*

object OverlaySpec extends ZSpec:

  private def focusedId: String = dom.document.activeElement.id

  private def open(page: Dom.Page, selector: String): UIO[Unit] =
    Keys.focus(page.get(selector)) *> page.click(selector)

  "Dialog" - {
    "is labelled, takes the focus, locks the page and gives both back" in {
      given i18n: AppI18n[String] = KitI18n.make()
      val shown                   = VarRef(false)
      val view                    = div(
        button(idAttr := "opener", onClick.run(shown.set(true))),
        Dialog("edit", i18n.t("email"), shown.signal, shown.set(false))
          .subtitle(i18n.t("hint"))
          .body(input(idAttr := "name"))
          .footer(button(idAttr := "save"))
          .ui
      )
      for
        page <- Dom.mount(view)
        before = page.find("[role=dialog]")
        _ <- open(page, "#opener")
        dialog  = page.get("#edit")
        focusIn = focusedId
        locked  = dom.document.body.style.overflow
        title   = page.get(s"#${dialog.getAttribute("aria-labelledby")}").textContent
        about   = page.get(s"#${dialog.getAttribute("aria-describedby")}").textContent
        _ <- i18n.setLanguage("cs")
        czech = (page.get("#edit-title").textContent, page.get(".mp-dialog-close").getAttribute("aria-label"))
        same  = page.get("#edit") eq dialog
        prevented <- Keys.press("Escape")
      yield
        assert(before.isEmpty)
        assert(dialog.getAttribute("aria-modal") == "true")
        assert(title == "Email")
        assert(about == "We never share it")
        assert(focusIn == "name", "the first field, not the close button")
        assert(locked == "hidden")
        assert(czech == ("E-mail", "Zavřít"))
        assert(same)
        assert(prevented)
        assert(page.find("#edit").isEmpty)
        assert(focusedId == "opener")
        assert(dom.document.body.style.overflow == "")
    }

    "keeps Tab inside" in {
      given AppI18n[String] = KitI18n.make()
      val view              = div(
        button(idAttr := "outside"),
        Dialog("d", "Title", Val(true), ZIO.unit)
          .body(
            Seq(
              input(idAttr    := "a", autoFocus    := true),
              button(disabled := true),
              input(typ       := "radio", nameAttr := "r", idAttr := "r1", checked := true),
              input(typ       := "radio", nameAttr := "r", idAttr := "r2")
            )
          )
          .ui
      )
      for
        page <- Dom.mount(view)
        initial = focusedId
        _         <- Keys.focus(page.get("#r1"))
        wrapped   <- Keys.press("Tab")
        first     <- Keys.focused
        back      <- Keys.press(first, "Tab", shift = true)
        last      <- ZIO.succeed(focusedId)
        _         <- Keys.focus(page.get("#a"))
        inBetween <- Keys.press("Tab")
        _         <- Keys.focus(page.get("#outside"))
        pulled    <- Keys.focused
      yield
        assert(initial == "a")
        assert(wrapped && back)
        assert(first eq page.get(".mp-dialog-close"))
        assert(last == "r1", "the chosen radio is the last stop of the dialog")
        assert(!inBetween, "the browser moves between controls inside")
        assert(page.get("#d").contains(pulled))
    }

    "Escape and the backdrop close the topmost layer only, returning the focus level by level" in {
      given AppI18n[String] = KitI18n.make()
      val outer             = VarRef(false)
      val inner             = VarRef(false)
      val view              = div(
        button(idAttr := "opener", onClick.run(outer.set(true))),
        Dialog("inner", "Inner", inner.signal, inner.set(false)).body(button(idAttr := "in-inner")).ui,
        Dialog("outer", "Outer", outer.signal, outer.set(false))
          .body(button(idAttr := "nested", onClick.run(inner.set(true))))
          .ui
      )
      val layers = (page: Dom.Page) => page.all("[role=dialog]").map(_.id)
      for
        page <- Dom.mount(view)
        _    <- open(page, "#opener")
        _    <- open(page, "#nested")
        both = layers(page)
        over = page.get("#inner").parentElement.style.zIndex.toInt > page.get("#outer").parentElement.style.zIndex.toInt
        _ <- Keys.press("Escape")
        one    = layers(page)
        nested = focusedId
        lock   = dom.document.body.style.overflow
        _ <- open(page, "#nested")
        _ <- page.click("#in-inner")
        inside = layers(page)
        _ <- ZIO.succeed(page.get("#inner").parentElement.click()) *> Dom.idle
        clicked = layers(page)
        _ <- Keys.press("Escape")
      yield
        assert(both.toSet == Set("inner", "outer"))
        assert(over)
        assert(one == List("outer"))
        assert(nested == "nested")
        assert(lock == "hidden")
        assert(inside.size == 2)
        assert(clicked == List("outer"))
        assert(layers(page).isEmpty)
        assert(focusedId == "opener")
    }

    "mounts its content once per opening" in {
      given i18n: AppI18n[String] = KitI18n.make()
      val shown                   = VarRef(true)
      val ticks                   = VarRef(0)
      var built                   = 0
      val open                    = shown.signal.combineWithFn(ticks.signal)((on, _) => on)
      val dialog                  = Dialog("d", ticks.map(_.toString), open, shown.set(false))
        .body { built += 1; input(idAttr := "field") }
        .dismissible(ticks.map(_ < 3))
      for
        page <- Dom.mount(dialog.ui)
        field = page.get("#field")
        _ <- page.fill("#field", "typed")
        _ <- ticks.set(3)
        _ <- i18n.setLanguage("cs")
        same = (page.get("#field") eq field) && built == 1
        _ <- Keys.press("Escape")
        stays = page.find("#d").isDefined
        _ <- shown.set(false)
        _ <- shown.set(true)
      yield
        assert(same)
        assert(stays, "not dismissible now")
        assert(built == 2)
        assert(!(page.get("#field") eq field))
    }

    "submits its form from a footer button" in {
      given AppI18n[String] = KitI18n.make()
      for
        sent <- Ref.make(0)
        page <- Dom.mount(
          Dialog("d", "Title", Val(true), ZIO.unit)
            .footer(Button.submit("Save").primary.ui)
            .onSubmit(sent.update(_ + 1))
            .ui
        )
        _ <- page.click(".mp-btn-primary")
        n <- sent.get
      yield assert(n == 1)
    }
  }

  "Drawer" - {
    "slides in from its side as a modal layer" in {
      given AppI18n[String] = KitI18n.make()
      val shown             = VarRef(true)
      for
        page <- Dom.mount(Drawer("cart", "Cart", shown.signal, shown.set(false)).left.small.body("Lines").ui)
        panel = page.get("#cart")
        _ <- page.click(".mp-dialog-close")
      yield
        assert(panel.classList.contains("mp-sheet-left") && panel.classList.contains("mp-sheet-sm"))
        assert(panel.getAttribute("aria-modal") == "true")
        assert(page.find("#cart").isEmpty)
    }
  }

  "Popover" - {
    "flips an end-aligned panel to the start when the trigger is near the left edge" in {
      given AppI18n[String]                 = KitI18n.make()
      val shown                             = VarRef(true)
      val proto                             = scalajs.js.Dynamic.global.HTMLElement.prototype
      val original                          = proto.getBoundingClientRect
      def rect(left: Double, width: Double) = scalajs.js.Dynamic.literal(
        left = left,
        right = left + width,
        top = 0,
        bottom = 20,
        width = width,
        height = 20,
        x = left,
        y = 0
      )
      // 200 px wide panel, 60 px wide trigger at x = 10; right-aligned it would start at x = -130.
      proto.getBoundingClientRect = scalajs.js.ThisFunction.fromFunction1 { (self: scalajs.js.Dynamic) =>
        val classes = self.className.asInstanceOf[String]
        if classes.contains("mp-popover") then rect(if classes.contains("mp-popup-end") then -130 else 10, 200)
        else rect(10, 60)
      }
      val view =
        Popover("pop", "Filter", shown.signal, shown.set(false))(button(idAttr := "trigger"))(span("x")).alignEnd.ui
      Dom
        .mount(view)
        .map(page => page.get("#pop").classList.contains("mp-popup-end"))
        .ensuring(ZIO.succeed(proto.getBoundingClientRect = original))
        .map(stillEnd => assert(!stillEnd))
    }

    "closes on a click outside and on Escape, not on one inside; the dialog below stays" in {
      given AppI18n[String] = KitI18n.make()
      val shown             = VarRef(false)
      val dialog            = VarRef(true)
      val popover           = Popover("filter", "Filter", shown.signal, shown.set(false))(
        button(idAttr := "trigger", onClick.run(shown.update(!_)))
      )(input(idAttr := "query"))
      for
        page <- Dom.mount(
          Dialog("d", "Title", dialog.signal, dialog.set(false)).body(Seq(popover.ui, p(idAttr := "text", "x"))).ui
        )
        trigger = page.get("#trigger")
        _ <- open(page, "#trigger")
        expanded = (trigger.getAttribute("aria-expanded"), trigger.getAttribute("aria-controls"), focusedId)
        _ <- page.click("#query")
        inside = shown.now()
        _ <- page.click("#text")
        outside = (shown.now(), focusedId)
        _ <- page.click("#trigger")
        _ <- page.click("#trigger")
        toggled = shown.now()
        _ <- page.click("#trigger")
        _ <- Keys.press("Escape")
      yield
        assert(expanded == ("true", "filter", "query"))
        assert(inside)
        assert(outside == (false, "trigger"))
        assert(!toggled, "the trigger is not outside")
        assert(!shown.now() && dialog.now())
        assert(trigger.getAttribute("aria-expanded") == "false")
    }
  }

  "ActionMenu" - {
    "is a menu operated by keyboard on a trigger that stays mounted" in {
      val menu = ActionMenu.Handle()
      for
        ran  <- Ref.make(List.empty[String])
        page <- Dom.mount(
          menu.render(
            "m",
            span("Actions"),
            List("Edit", "Hold", "Delete").map(name => ActionMenu.Item(span(name), () => ran.update(name :: _)))
          )
        )
        trigger = page.get("button")
        _ <- open(page, "button")
        first = dom.document.activeElement.textContent
        _ <- Keys.press("ArrowUp")
        wrapped = dom.document.activeElement.textContent
        _     <- Keys.press("Home")
        _     <- Keys.press("ArrowDown")
        _     <- ZIO.succeed(dom.document.activeElement.asInstanceOf[dom.HTMLElement].click()) *> Dom.idle
        names <- ran.get
      yield
        assert(first == "Edit")
        assert(wrapped == "Delete")
        assert(names == List("Hold"))
        assert(page.find("[role=menu]").isEmpty)
        assert(dom.document.activeElement eq trigger)
        assert(page.get("button") eq trigger)
    }
  }
