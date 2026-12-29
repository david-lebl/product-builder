package mpbuilder.ui.kit.components

import scala.scalajs.js

import zio.*
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.components.KitDomTest.{*, given}
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom

object CopyButtonSpec extends ZSpec:

  private val navigator = dom.window.navigator.asInstanceOf[js.Dynamic]
  private val document  = dom.document.asInstanceOf[js.Dynamic]

  private def define(target: js.Dynamic, name: String, value: js.Any): Unit =
    val _ =
      js.Dynamic.global.Object.defineProperty(target, name, js.Dynamic.literal(value = value, configurable = true))

  /** jsdom has neither way to copy. `modern` answers `writeText`, `legacy` answers `execCommand`. */
  private def browser(
      modern: Option[String => js.Promise[Unit]] = None,
      legacy: Option[() => Boolean] = None
  ): URIO[Scope, Unit] =
    ZIO.acquireRelease(ZIO.succeed {
      modern.foreach(write =>
        define(navigator, "clipboard", js.Dynamic.literal(writeText = write: js.Function1[String, Any]))
      )
      legacy.foreach { run =>
        val command: js.Function1[String, Boolean] = _ => run()
        define(document, "execCommand", command)
      }
    })(_ =>
      ZIO.succeed {
        js.special.delete(navigator, "clipboard")
        js.special.delete(document, "execCommand")
      }
    )

  private val refuse: String => js.Promise[Unit] = _ => js.Promise.reject(new js.Error("NotAllowedError"))

  private def said(root: dom.Element): String = root.textOf("[role=status]")

  "copies the text of the moment, says so, and goes back" in {
    var copied = List.empty[String]
    val number = VarRef("ORD-1")
    for
      _    <- browser(modern = Some { text => copied = text :: copied; js.Promise.resolve[Unit](()) })
      root <- mount(CopyButton(number.signal)(_.label := "Copy the number", _.resetAfter := 10.millis))
      _    <- ZIO.succeed {
        assert(root.el[dom.Element]("button").getAttribute("aria-label") == "Copy the number" && said(root).isEmpty)
        number.unsafeSet("ORD-2")
        root.click("button")
      }
      _ <- root.until(r => said(r) == "Copied" && r.has(".mp-copy-done"))
      _ <- root.until(r => said(r).isEmpty && !r.has(".mp-copy-done"))
    yield
      assert(copied == List("ORD-2"))
      assert(root.el[dom.Element]("button").getAttribute("data-tooltip") == "Copy the number")
  }

  "shows the outcome in the label, in the language of the page" in {
    for
      _    <- browser(modern = Some(_ => js.Promise.resolve[Unit](())))
      root <- mount(CopyButton("x")(_.showLabel))
      _ = assert(root.textOf("button") == "Copy")
      _ = root.click("button")
      _ <- root.until(_.textOf("button") == "Copied")
    yield inCzech(assert(root.textOf("button") == "Zkopírováno" && said(root) == "Zkopírováno"))
  }

  "falls back to execCommand, also in a dialog, and gives the focus back" in {
    var selected = ""
    val open     = VarRef(true)
    for
      _ <- browser(
        modern = Some(refuse),
        legacy = Some { () =>
          dom.document.activeElement match
            case area: dom.HTMLTextAreaElement => selected = area.value
            case _                             => ()
          true
        }
      )
      root <- mount(Dialog("d", "Link", open)(_.body(CopyButton("https://x")(idAttr := "copy"))))
      _ = root.el[dom.HTMLElement]("#copy").focus()
      _ = root.click("#copy")
      _ <- root.until(r => said(r) == "Copied")
    yield
      assert(selected == "https://x" && open.now() && focusedId == "copy")
      assert(dom.document.querySelector("textarea") == null)
  }

  "says when it could not copy" in {
    for
      _    <- browser(modern = Some(refuse), legacy = Some(() => false))
      root <- mount(CopyButton("x")())
      _ = root.click("button")
      _ <- root.until(_.has(".mp-copy-failed"))
    yield assert(said(root) == "Could not copy" && dom.document.querySelector("textarea") == null)
  }

  "a browser without any clipboard is a failure too, not a crash" in {
    for
      root <- mount(CopyButton("x")())
      _ = root.click("button")
      _ <- root.until(_.has(".mp-copy-failed"))
    yield assert(said(root) == "Could not copy")
  }
end CopyButtonSpec
