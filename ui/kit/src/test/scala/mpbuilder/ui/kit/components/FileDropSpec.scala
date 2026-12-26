package mpbuilder.ui.kit.components

import scala.scalajs.js

import com.raquo.laminar.api.L.{input as inputTag, *, given}
import mpbuilder.testkit.CESpec
import mpbuilder.ui.kit.components.KitDomTest.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import org.scalajs.dom

class FileDropSpec extends CESpec:

  private def file(name: String, mediaType: String): dom.File =
    js.Dynamic
      .newInstance(js.Dynamic.global.File)(js.Array("x"), name, js.Dynamic.literal(`type` = mediaType))
      .asInstanceOf[dom.File]

  /** jsdom has no `DataTransfer`. */
  private def drop(root: dom.Element, files: dom.File*): Boolean =
    val options = new dom.EventInit {}
    options.bubbles = true
    options.cancelable = true
    val event = new dom.Event("drop", options)
    event.asInstanceOf[js.Dynamic].dataTransfer = js.Dynamic.literal(files = js.Array(files*))
    root.el[dom.Element](".mp-drop-zone").dispatchEvent(event)

  private val pdf = file("a.PDF", "application/pdf")
  private val png = file("b.png", "image/png")
  private val zip = file("c.zip", "application/zip")

  "accepts extensions, media types and groups of them" in {
    assert(FileDrop.accepts(Nil, "x", ""))
    assert(FileDrop.accepts(Seq(".pdf"), "A.PDF", "") && !FileDrop.accepts(Seq(".pdf"), "pdf", ""))
    assert(FileDrop.accepts(Seq("image/*"), "a", "image/png") && !FileDrop.accepts(Seq("image/*"), "a.png", ""))
    assert(FileDrop.accepts(Seq("image/png"), "a", "image/png"))
  }

  "takes what fits and names what does not" in {
    val got = Ref.make(List.empty[String])
    val ui  = FileDrop("art", "Artwork")(fs => got.update(_ ++ fs.map(_.name)))(
      _.accept := Seq(".pdf", "image/*"),
      _.multiple,
      _.progress(span(cls := "progress", "50 %"))
    )
    HtmlSnapshot.mounted(ui) { root =>
      val in = root.input("#art")
      assert(in.`type` == "file" && in.getAttribute("aria-label") == "Artwork" && in.accept == ".pdf,image/*")
      assert(root.textOf("#art-hint") == "Accepted: PDF, IMAGE" && root.textOf(".progress") == "50 %")
      assert(!drop(root, pdf, png, zip))
      assert(got.now() == List("a.PDF", "b.png"))
      assert(root.textOf("#art-msg") == "This type of file is not accepted: c.zip")
      val _ = drop(root, png)
      assert(root.textOf("#art-msg") == "")
    }
  }

  "one file only, unless told otherwise; nothing while disabled" in {
    val got = Ref.make(0)
    val off = Var(false)
    HtmlSnapshot.mounted(FileDrop("one", "Logo")(fs => got.update(_ + fs.size))(_.disabled <-- off.signal)) { root =>
      val _ = drop(root, pdf, png)
      assert(got.now() == 0 && root.textOf("#one-msg") == "Only one file can be added here")
      off.set(true)
      // Still prevented: the browser would open the file.
      assert(!drop(root, pdf) && got.now() == 0 && root.input("#one").disabled)
      off.set(false)
      val _ = drop(root, pdf)
      assert(got.now() == 1)
    }
  }
end FileDropSpec
