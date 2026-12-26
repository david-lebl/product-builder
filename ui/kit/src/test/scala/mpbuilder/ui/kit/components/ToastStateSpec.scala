package mpbuilder.ui.kit.components

import scala.concurrent.duration.{Duration, DurationInt}

import zio.*
import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{div, idAttr, given}
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.components.KitDomTest.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.i18n.Locale
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom

object ToastStateSpec extends ZSpec:

  "ToastState" - {
    "stacks toasts, each with its own timeout" in {
      for
        toasts <- ToastState.init(timeout = 200.millis)
        _      <- toasts.show("Slow")
        _      <- toasts.show("Quick", timeout = Some(20.millis))
        _      <- toasts.show("Sticky", timeout = Some(Duration.Inf))
        before <- toasts.messages
        _      <- ZIO.sleep(80.millis)
        middle <- toasts.messages
        _      <- ZIO.sleep(250.millis)
        after  <- toasts.messages
      yield
        assert(before == List("Slow", "Quick", "Sticky"))
        assert(middle == List("Slow", "Sticky"))
        assert(after == List("Sticky"))
    }

    "keeps problems and offers longer" in {
      for
        toasts <- ToastState.init(timeout = 100.millis)
        _      <- toasts.show("Saved")
        _      <- toasts.show("Failed", Tone.Danger)
        _      <- toasts.show("Removed", action = Some(Toast.Action("Undo", ZIO.unit)))
        _      <- ZIO.sleep(145.millis)
        longer <- toasts.messages
        _      <- ZIO.sleep(120.millis)
        after  <- toasts.messages
      yield
        assert(longer == List("Failed", "Removed"))
        assert(after.isEmpty)
    }

    "drops the oldest beyond its limit, and dismisses one or all" in {
      for
        toasts <- ToastState.init()
        _      <- ZIO.foreachDiscard(1 to ToastState.MaxShown + 1)(n => toasts.show(n.toString))
        capped <- toasts.messages
        first  <- toasts.toasts.get.map(_.head.id)
        _      <- toasts.dismiss(first)
        fewer  <- toasts.messages
        _      <- toasts.dismissAll
        none   <- toasts.messages
      yield
        assert(capped == List("2", "3", "4", "5"))
        assert(fewer == capped.tail)
        assert(none.isEmpty)
    }

    "stops its timers while paused" in {
      for
        toasts <- ToastState.init(timeout = 60.millis)
        _      <- toasts.show("One")
        _      <- toasts.pause
        _      <- toasts.show("Two")
        _      <- ZIO.sleep(140.millis)
        held   <- toasts.messages
        _      <- toasts.resume
        _      <- ZIO.sleep(140.millis)
        gone   <- toasts.messages
      yield
        assert(held == List("One", "Two"))
        assert(gone.isEmpty)
    }
  }

  "ToastStack" - {
    def fire(target: dom.Element, event: String): Unit =
      val _ = target.dispatchEvent(new dom.Event(event))
    def focused: String = Option(dom.document.activeElement).fold("")(_.id)

    "announces by tone in a region that is always there, and follows the language" in {
      for toasts <- ToastState.init(timeout = 1.minute)
      yield HtmlSnapshot.mounted(ToastStack(toasts)) { root =>
        val region = root.el[dom.Element]("[aria-live=polite]")
        UiRuntime.runNow(toasts.show(i18n.t("taken", Map("who" -> "Eva"))))
        val first = root.el[dom.Element](".mp-toast")
        UiRuntime.runNow(toasts.show("Failed", Tone.Danger))
        assert(first.getAttribute("role") == "status" && first.classList.contains("mp-tone-success"))
        assert(root.textOf("[role=alert].mp-tone-danger") == "Failed")
        i18n.language.unsafeSet(Locale("cs"))
        val (text, close) = (first.textContent, root.el[dom.Element](".mp-toast-close").getAttribute("aria-label"))
        i18n.language.unsafeSet(Locale("en"))
        assert(text == "Eva je obsazeno" && close == "Zavřít")
        assert(root.el[dom.Element](".mp-toast") eq first)
        assert(root.el[dom.Element]("[aria-live=polite]") eq region)
        UiRuntime.runNow(toasts.dismissAll)
      }
    }

    "runs the action once and dismisses the toast" in {
      var undone = 0
      for toasts <- ToastState.init(timeout = 1.minute)
      yield HtmlSnapshot.mounted(ToastStack(toasts)) { root =>
        UiRuntime.runNow(toasts.show("Removed", action = Some(Toast.Action("Undo", ZIO.succeed { undone += 1 }))))
        UiRuntime.runNow(toasts.show("Other"))
        root.click(".mp-toast-action")
        assert(undone == 1 && UiRuntime.runNow(toasts.messages) == List("Other"))
        root.click(".mp-toast-close")
        assert(UiRuntime.runNow(toasts.messages).isEmpty)
      }
    }

    "waits while the pointer or the focus is on it" in {
      for
        toasts <- ToastState.init(timeout = 60.millis)
        root   <- ZIO.succeed(dom.document.createElement("div"))
        view   <- ZIO.succeed {
          dom.document.body.appendChild(root)
          L.render(root, div(Button("Before")(idAttr := "before"), ToastStack(toasts)))
        }
        _       <- toasts.show("One")
        _       <- ZIO.succeed(fire(root.el(".mp-toast-stack"), "pointerenter"))
        _       <- ZIO.sleep(140.millis)
        hovered <- toasts.messages
        _       <- ZIO.succeed {
          root.el[dom.HTMLElement]("#before").focus()
          root.el[dom.HTMLElement](".mp-toast-close").focus()
          fire(root.el(".mp-toast-stack"), "pointerleave")
        }
        _     <- ZIO.sleep(140.millis)
        inUse <- toasts.messages
        back  <- ZIO.succeed { root.click(".mp-toast-close"); focused }
        _     <- toasts.show("Two")
        _     <- ZIO.sleep(140.millis)
        gone  <- toasts.messages
        _     <- ZIO.succeed { view.unmount(); dom.document.body.removeChild(root) }
      yield
        assert(hovered == List("One"))
        assert(inUse == List("One"))
        assert(back == "before")
        assert(gone.isEmpty)
    }

    "can be used while a dialog is open" in {
      val open = VarRef(true)
      for toasts <- ToastState.init(timeout = 1.minute)
      yield HtmlSnapshot.mounted(div(Dialog("d", "Title", open)(_.body(L.input())), ToastStack(toasts))) { root =>
        UiRuntime.runNow(toasts.show("Saved"))
        val close = root.el[dom.HTMLElement](".mp-toast-close")
        close.focus()
        assert(dom.document.activeElement eq close)
        close.click()
        assert(open.now() && UiRuntime.runNow(toasts.messages).isEmpty)
      }
    }
  }
end ToastStateSpec
