package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.testkit.Dom
import zio.*

object ButtonsOverlaysSpec extends ZSpec:

  "Button" - {
    "renders loading spinner and suppresses clicks while loading" in {
      val loading = VarRef(false)
      val clicks  = VarRef(0)
      for
        page <- Dom.mount(
          Button.render(
            label = span("Save"),
            onClick = clicks.update(_ + 1),
            variant = Button.Variant.Primary,
            icon = Some(Icon.Check),
            loading = loading.signal
          )
        )
        _ <- page.click("button")
        c1 <- clicks.get
        _  <- loading.set(true)
        hLoad = page.html
        _ <- page.click("button")
        c2 <- clicks.get
      yield
        assert(c1 == 1)
        assert(hLoad.contains("mp-btn-spinner"))
        assert(hLoad.contains("aria-busy=\"true\""))
        assert(c2 == 1)
    }
  }

  "Dialog & Drawer" - {
    "Dialog opens, closes on close button, and renders footer" in {
      val open = VarRef(true)
      for
        page <- Dom.mount(
          Dialog.render(
            open = open.signal,
            onClose = open.set(false),
            title = span("Edit Item"),
            size = Dialog.Size.Lg,
            footer = Some(button(cls := "mp-btn mp-btn-primary", "Apply"))
          )(p("Body text"))
        )
        h0 = page.html
        _ <- page.click("button.mp-icon-btn")
        h1 = page.html
      yield
        assert(h0.contains("mp-modal-lg"))
        assert(h0.contains("Edit Item"))
        assert(h0.contains("Apply"))
        assert(!h1.contains("mp-modal-backdrop"))
    }

    "Drawer renders placement classes and closes via close button" in {
      val open = VarRef(true)
      for
        page <- Dom.mount(
          Drawer.render(
            open = open.signal,
            onClose = open.set(false),
            title = span("Cart"),
            placement = Drawer.Placement.Right,
            footer = Some(span("Checkout"))
          )(p("Items"))
        )
        h0 = page.html
        _ <- page.click("button.mp-icon-btn")
        h1 = page.html
      yield
        assert(h0.contains("mp-drawer-panel"))
        assert(h0.contains("mp-drawer-header"))
        assert(h0.contains("mp-drawer-body"))
        assert(h0.contains("mp-drawer-footer"))
        assert(!h1.contains("mp-drawer-panel"))
    }
  }

  "ToastState v2" - {
    "stacks multiple toned toasts and invokes action callback" in {
      for
        ts     <- ToastState.init(timeout = 5.seconds)
        undone <- Ref.make(false)
        _      <- ts.push("Item deleted", ToastTone.Warning, Some("Undo"), Some(undone.set(true)))
        _      <- ts.push("Sync failed", ToastTone.Error)
        page   <- Dom.mount(Controls.toastStack(ts))
        h0 = page.html
        _ <- page.clickText("button", "Undo")
        wasUndone <- undone.get
        remaining <- ts.getItems
      yield
        assert(h0.contains("mp-toast-stack"))
        assert(h0.contains("Item deleted"))
        assert(h0.contains("Sync failed"))
        assert(wasUndone)
        assert(remaining.size == 1 && remaining.head.message == "Sync failed")
    }
  }
