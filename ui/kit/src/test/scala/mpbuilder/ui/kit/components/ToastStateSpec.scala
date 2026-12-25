package mpbuilder.ui.kit.components

import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.KitI18n
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.testkit.Dom
import org.scalajs.dom
import zio.*

object ToastStateSpec extends ZSpec:

  private def hover(page: Dom.Page, event: String): UIO[Unit] =
    ZIO.succeed(page.get(".mp-toast-stack").dispatchEvent(new dom.Event(event))) *> Dom.idle

  "ToastState" - {
    "stacks toasts, each with its own timeout" in {
      for
        toast  <- ToastState.init(timeout = 200.millis)
        _      <- toast.show("Slow")
        _      <- toast.show("Quick", timeout = 20.millis)
        _      <- toast.show("Sticky", timeout = Duration.Infinity)
        before <- toast.messages
        _      <- ZIO.sleep(80.millis)
        middle <- toast.messages
        _      <- ZIO.sleep(300.millis)
        after  <- toast.messages
      yield
        assert(before == List("Slow", "Quick", "Sticky"))
        assert(middle == List("Slow", "Sticky"))
        assert(after == List("Sticky"))
    }

    "drops the oldest beyond its limit, and dismisses one or all" in {
      for
        toast  <- ToastState.init(timeout = Duration.Infinity)
        _      <- ZIO.foreachDiscard(1 to ToastState.MaxShown + 1)(n => toast.show(n.toString))
        capped <- toast.messages
        first  <- toast.toasts.get.map(_.head)
        _      <- toast.dismiss(first.id)
        fewer  <- toast.messages
        _      <- toast.dismissAll
        none   <- toast.messages
      yield
        assert(capped == (2 to ToastState.MaxShown + 1).map(_.toString).toList)
        assert(fewer == capped.tail)
        assert(none.isEmpty)
    }
  }

  "ToastStack" - {
    "is one live region that is always there, keeps other toasts mounted and re-translates them" in {
      given i18n: AppI18n[String] = KitI18n.make()
      for
        state  <- ToastState.init(timeout = Duration.Infinity)
        undone <- Ref.make(0)
        page   <- Dom.mount(ToastStack(state))
        region = page.get("[aria-live=polite]")
        _ <- state.show(i18n.t("email"), Tone.Danger, Some(Toast.Action("Undo", undone.update(_ + 1))))
        first = page.get(".mp-toast-danger")
        _ <- state.show("Second")
        _ <- i18n.setLanguage("cs")
        czech = first.textContent
        same  = page.all(".mp-toast").head eq first
        _    <- page.click(".mp-toast-action")
        n    <- undone.get
        left <- state.messages
      yield
        assert(page.get("[aria-live=polite]") eq region)
        assert(czech.startsWith("E-mail"))
        assert(same)
        assert(n == 1)
        assert(left == List("Second"))
    }

    "waits while the pointer is on it" in {
      given AppI18n[String] = KitI18n.make()
      for
        state <- ToastState.init(timeout = 60.millis)
        page  <- Dom.mount(ToastStack(state))
        _     <- state.show("One")
        _     <- hover(page, "mouseenter")
        _     <- state.show("Two")
        _     <- ZIO.sleep(150.millis)
        held  <- state.messages
        _     <- hover(page, "mouseleave")
        _     <- ZIO.sleep(150.millis)
        gone  <- state.messages
      yield
        assert(held == List("One", "Two"))
        assert(gone.isEmpty)
    }
  }

  "Alert" - {
    "announces danger at once, translates and can be dismissed" in {
      given i18n: AppI18n[String] = KitI18n.make()
      for
        closed <- Ref.make(false)
        page   <- Dom.mount(
          Alert.danger(i18n.t("email")).lines(Seq("One", "Two")).text("Text").onDismiss(closed.set(true)).ui
        )
        _         <- i18n.setLanguage("cs")
        _         <- page.click("button")
        dismissed <- closed.get
        calm      <- Dom.renderHtml(Alert.info("Note").ui)
      yield
        val alert = page.get("[role=alert]")
        assert(alert.textContent == "E-mailOneTwoText")
        assert(page.all("li").size == 2)
        assert(page.get("button").getAttribute("aria-label") == "Zavřít")
        assert(dismissed)
        assert(calm.contains("role=\"status\""))
    }
  }
