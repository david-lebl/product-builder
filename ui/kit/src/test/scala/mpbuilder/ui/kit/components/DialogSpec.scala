package mpbuilder.ui.kit.components

import zio.*
import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.KitDomTest.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.i18n.Locale
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom

object DialogSpec extends ZSpec:

  private def focused: String = Option(dom.document.activeElement).fold("")(_.id)

  /** A press and a release of the mouse button with everything in between on `selector`. */
  private def mouseDown(root: dom.Element, selector: String): Unit =
    val init = new dom.MouseEventInit {}
    init.bubbles = true
    val _ = root.el[dom.Element](selector).dispatchEvent(new dom.MouseEvent("mousedown", init))

  "Dialog" - {
    "is named by its title and described by its subtitle, in the current language" in {
      val open = VarRef(true)
      HtmlSnapshot.mounted(
        Dialog("edit", "Edit order", open)(_.subtitle := "ORD-1", _.icon := Icon.Pencil, _.large, cls := "mine")
      ) { root =>
        val panel = root.el[dom.Element]("[role=dialog]")
        assert(panel.getAttribute("aria-modal") == "true")
        assert(root.textOf(s"#${panel.getAttribute("aria-labelledby")}") == "Edit order")
        assert(root.textOf(s"#${panel.getAttribute("aria-describedby")}") == "ORD-1")
        assert(panel.classList.contains("mp-dialog-lg") && panel.classList.contains("mine"))
        i18n.language.unsafeSet(Locale("cs"))
        val close = root.el[dom.Element](".mp-dialog-close").getAttribute("aria-label")
        i18n.language.unsafeSet(Locale("en"))
        assert(close == "Zavřít")
      }
    }

    "builds its contents at each opening" in {
      val open  = VarRef(false)
      var built = 0
      HtmlSnapshot.mounted(
        Dialog("d", "Title", open)(
          _.body(L.input(idAttr := "in"), { built += 1; "text" }),
          _.footer({ built += 10; "foot" })
        )
      ) { root =>
        assert(built == 0 && !root.has("[role=dialog]"))
        open.unsafeSet(true)
        assert(built == 11 && root.textOf(".mp-dialog-body") == "text" && focused == "in")
        open.unsafeSet(false)
        open.unsafeSet(true)
        assert(built == 22)
      }
    }

    "closes with Escape, the close button and the backdrop, and gives the focus back" in {
      val open = VarRef(false)
      HtmlSnapshot.mounted(
        div(
          Button("Open")(idAttr := "opener", onClick.run(open.set(true))),
          Dialog("d", "Title", open)(_.body(L.input(idAttr := "in")))
        )
      ) { root =>
        def reopen(): Unit =
          root.el[dom.HTMLElement]("#opener").focus()
          root.click("#opener")
          assert(open.now() && focused == "in")
        reopen()
        val _ = root.press("#in", "Escape")
        assert(!open.now() && focused == "opener")
        reopen()
        root.click(".mp-dialog-close")
        assert(!open.now() && focused == "opener")
        reopen()
        root.click(".mp-dialog-body")
        assert(open.now())
        // A selection dragged out of the panel.
        mouseDown(root, "#in")
        root.click(".mp-overlay")
        assert(open.now())
        mouseDown(root, ".mp-overlay")
        root.click(".mp-overlay")
        assert(!open.now() && focused == "opener")
      }
    }

    "refuses to close while it is not dismissible" in {
      val (open, busy) = (VarRef(true), VarRef(true))
      HtmlSnapshot.mounted(
        Dialog("d", "Title", open)(_.body(L.input(idAttr := "in")), _.dismissible <-- busy.signal.map(!_))
      ) { root =>
        val _ = root.press("#in", "Escape")
        root.click(".mp-overlay")
        assert(open.now() && root.has(".mp-dialog-close[hidden]"))
        busy.unsafeSet(false)
        assert(!root.has(".mp-dialog-close[hidden]"))
        val _ = root.press("#in", "Escape")
        assert(!open.now())
      }
    }

    "takes a derived open state and only asks to close" in {
      val edited = VarRef(Option("a"))
      var asked  = 0
      HtmlSnapshot.mounted(
        Dialog("d", "Title", edited.signal.map(_.isDefined), ZIO.succeed { asked += 1 })(
          _.body(L.input(idAttr := "in"))
        )
      ) { root =>
        val node = root.el[dom.Element]("#in")
        val _    = root.press("#in", "Escape")
        edited.unsafeSet(Some("b"))
        assert(asked == 1 && (root.el[dom.Element]("#in") eq node))
        edited.unsafeSet(None)
        assert(!root.has("#in"))
      }
    }

    "submits its form with a button in the footer" in {
      val open  = VarRef(true)
      var saved = 0
      HtmlSnapshot.mounted(
        Dialog("d", "Title", open)(
          _.body(L.input()),
          _.footer(Button("Cancel")(idAttr := "cancel"), Button("Save")(_.submit, idAttr := "save")),
          _.onSubmit(ZIO.succeed { saved += 1 })
        )
      ) { root =>
        root.click("#cancel")
        assert(saved == 0)
        root.click("#save")
        assert(saved == 1 && open.now())
      }
    }

    "Escape closes one layer after the other" in {
      val (first, second) = (VarRef(true), VarRef(false))
      HtmlSnapshot.mounted(
        Dialog("one", "One", first)(
          _.body(
            Button("Open")(idAttr := "opener", onClick.run(second.set(true))),
            Dialog("two", "Two", second)(
              _.body(Menu("Menu")(_.button(idAttr := "menu"), MenuItem("Item")(idAttr := "item")))
            )
          )
        )
      ) { root =>
        root.el[dom.HTMLElement]("#opener").focus()
        root.click("#opener")
        assert(focused == "menu")
        root.click("#menu")
        assert(focused == "item")
        val _ = root.press("#item", "Escape")
        assert(!root.has("#item") && second.now() && focused == "menu")
        val _ = root.press("#menu", "Escape")
        assert(!second.now() && first.now() && focused == "opener")
        val _ = root.press("#opener", "Escape")
        assert(!first.now())
      }
    }
  }

  "Drawer comes from its edge" in {
    val open                                         = VarRef(true)
    def place(mods: KitMod[Drawer.Options]*): String =
      HtmlSnapshot.mounted(Drawer("cart", "Cart", open)(mods*))(_.el[dom.HTMLElement](".mp-overlay").className)
    assert(place().contains("mp-overlay-right"))
    assert(place(_.left).contains("mp-overlay-left"))
    assert(place(_.bottom).contains("mp-overlay-bottom"))
    assert(place(_.bottomOnPhone).contains("mp-overlay-bottom-sm"))
  }

  "ConfirmDialog" - {
    def config(tone: ButtonTone, onConfirm: Option[String] => UIO[Unit], reason: Option[String] = None) =
      ConfirmDialog.Config(
        title = "Delete?",
        message = "It cannot be undone.",
        confirmLabel = "Delete",
        cancelLabel = "Keep",
        tone = tone,
        reasonLabel = reason,
        reasonRequired = reason.isDefined,
        onConfirm = onConfirm
      )

    "starts on cancel for a destructive action, on confirm for others" in {
      for handle <- ConfirmDialog.Handle.make
      yield HtmlSnapshot.mounted(handle.render) { root =>
        for (tone, start) <- Seq(ButtonTone.Danger -> "Keep", ButtonTone.Primary -> "Delete") do
          handle.config.unsafeSet(Some(config(tone, _ => ZIO.unit)))
          assert(dom.document.activeElement.textContent == start)
          assert(root.textOf("#confirm-dialog-text") == "It cannot be undone.")
          assert(root.el[dom.Element]("[role=alertdialog]").getAttribute("aria-describedby") == "confirm-dialog-text")
          handle.config.unsafeSet(None)
      }
    }

    "asks for the reason first and passes it on" in {
      var given_ = Option.empty[Option[String]]
      for handle <- ConfirmDialog.Handle.make
      yield HtmlSnapshot.mounted(handle.render) { root =>
        handle.config.unsafeSet(Some(config(ButtonTone.Danger, r => ZIO.succeed { given_ = Some(r) }, Some("Reason"))))
        assert(focused == "confirm-reason")
        root.click("button[type=submit]")
        assert(given_.isEmpty && root.textOf("#confirm-reason-msg") == "This field is required")
        root.enter("#confirm-reason", "Duplicate")
        root.click("button[type=submit]")
        assert(given_.contains(Some("Duplicate")) && handle.config.now().isEmpty)
      }
    }
  }
end DialogSpec
