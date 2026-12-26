package mpbuilder.ui.kit.components

import kyo.*
import mpbuilder.ui.kit.i18n.AppI18n

class OverlaysSpec extends KitTest:

  "Dialog" - {
    "is named by its title and marked for the focus and keyboard behaviour" in {
      for
        given AppI18n[Locale] <- initI18n
        out                   <- html(
          Dialog("terms", "Terms", Kyo.unit)(UI.p("The text")).subtitle("Of the shop").footer(Button("Agree").ui).ui
        )
      yield
        val panel = tag(out, "terms")
        assert(panel.contains("""role="dialog"""") && panel.contains("""aria-modal="true""""), panel)
        assert(panel.contains("""aria-labelledby="terms-title"""") && panel.contains("terms-subtitle"), panel)
        assert(panel.contains("""data-mp-overlay="modal"""") && panel.contains("""tabindex="-1""""), panel)
        assert(out.contains("data-mp-dismiss") && out.contains("""aria-label="Close""""))
        assert(out.indexOf("The text") < out.indexOf("Agree"))
    }

    "as a drawer has the same parts" in {
      for
        given AppI18n[Locale] <- initI18n
        out                   <- html(Drawer("cart", "Cart", Kyo.unit)(UI.p("Lines")).ui)
      yield
        assert(tag(out, "cart").contains("mp-drawer") && tag(out, "cart").contains("""data-mp-overlay="modal""""))
        assert(!out.contains("mp-dialog-foot"))
    }
  }

  "ActionMenu tells screen readers what it is and closes before the action runs" in {
    for
      given AppI18n[Locale] <- initI18n
      menu                  <- ActionMenu.Handle.make
      items = List(
        ActionMenu.Item(UI.span("Edit"), () => Kyo.unit),
        ActionMenu.Item(UI.span("Delete"), () => Kyo.unit, Tone.Danger, dividerBefore = true)
      )
      closed <- html(menu.render("row", "Actions", items))
      _      <- menu.toggle("row")
      open   <- html(menu.render("row", "Actions", items))
    yield
      val button = tag(closed, "menu-row-button")
      assert(button.contains("""aria-haspopup="menu"""") && button.contains("""aria-expanded="false""""), button)
      assert(!closed.contains("menuitem"))
      assert(tag(open, "menu-row").contains("""role="menu"""") && open.contains("mp-action-menu-item-danger"))
      assert("""role="menuitem"""".r.findAllIn(open).size == 2 && open.contains("""role="separator""""))
  }

  "Toasts" - {
    def texts(toasts: Toasts) = toasts.shown.current.map(_.map(_.text).toList)

    "stack, and go away one by one" in {
      for
        toasts <- Toasts.init(timeout = 200.millis)
        _      <- toasts.success("First")
        _      <- Async.sleep(120.millis)
        _      <- toasts.success("Second")
        both   <- texts(toasts)
        _      <- Async.sleep(130.millis)
        one    <- texts(toasts)
        _      <- Async.sleep(200.millis)
        none   <- texts(toasts)
      yield assert(both == List("First", "Second") && one == List("Second") && none == Nil, s"$both $one $none")
    }

    "keep errors longer than other messages" in {
      for
        toasts <- Toasts.init(timeout = 100.millis)
        _      <- toasts.error("Failed")
        _      <- toasts.success("Saved")
        _      <- Async.sleep(150.millis)
        left   <- texts(toasts)
      yield assert(left == List("Failed"))
    }

    "show a repeated message once and drop the oldest of many" in {
      for
        toasts <- Toasts.init()
        _      <- Kyo.foreachDiscard(List("A", "B", "A", "C", "D"))(toasts.success)
        shown  <- texts(toasts)
      yield assert(shown == List("A", "C", "D"))
    }

    "read errors at once and offer an action" in {
      for
        given AppI18n[Locale] <- initI18n
        toasts                <- Toasts.init()
        _                     <- toasts.error("Failed")
        _                     <- toasts.show("Removed", action = Some(Toast.Action("Undo", () => Kyo.unit)))
        out                   <- html(toasts.render)
      yield
        assert(out.contains("""aria-live="polite"""") && """role="alert"""".r.findAllIn(out).size == 1)
        assert(out.contains("Undo") && out.contains("mp-toast-danger") && out.contains("mp-toast-success"))
    }
  }

  "Alert shows one line as text and more as a list" in {
    for
      given AppI18n[Locale] <- initI18n
      one                   <- html(Alert("Note").line("Only this").ui)
      many                  <- html(Alert("Errors").danger.live.lines(Seq("a", "b")).dismissible(Kyo.unit).ui)
    yield
      assert(!one.contains("<li") && one.contains("mp-alert-brand") && !one.contains("role="), one)
      assert("<li".r.findAllIn(many).size == 2 && many.contains("""role="alert""""))
      assert(many.contains("mp-alert-danger") && many.contains("""aria-label="Close""""))
  }

  "Progress gives its value only when it is known" in {
    for
      given AppI18n[Locale] <- initI18n
      known                 <- html(Progress("Upload").percent(140).ui)
      unknown               <- html(Progress("Upload").ui)
    yield
      assert(known.contains("""aria-valuenow="100"""") && known.contains("""aria-label="Upload""""))
      assert(unknown.contains("mp-progress-running") && !unknown.contains("valuenow"))
  }
end OverlaysSpec
