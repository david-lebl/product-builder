package mpbuilder.editor

import mpbuilder.design.*
import mpbuilder.editor.i18n.EditorTranslations
import mpbuilder.shared.*
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.testkit.Dom
import org.scalajs.dom
import zio.*

/** The inputs of the editor: they stay mounted while the document changes and write complete edits only. */
object InspectorFormSpec extends ZSpec:

  private final case class Editor(page: Dom.Page, ctrl: EditorController):
    def input(id: String): dom.HTMLInputElement    = page.get(s"#$id").asInstanceOf[dom.HTMLInputElement]
    def steps: UIO[Int]                            = ctrl.history.get.map(_.past.size)
    def element(id: ElementId): UIO[DesignElement] =
      ctrl.doc.get.map(_.allElements.find(_.id == id).get)

    /** Types without leaving the input. */
    def typeInto(id: String, text: String): UIO[Unit] =
      ZIO.succeed {
        input(id).value = text
        input(id).dispatchEvent(new dom.Event("input", new dom.EventInit { bubbles = true }))
      } *> Dom.idle

    def blur(id: String): UIO[Unit] =
      ZIO.succeed(input(id).dispatchEvent(new dom.FocusEvent("blur"))) *> Dom.idle

    def press(id: String, pressed: String): UIO[Unit] =
      ZIO.succeed(
        input(id).dispatchEvent(
          new dom.KeyboardEvent(
            "keydown",
            new dom.KeyboardEventInit { key = pressed; bubbles = true; cancelable = true }
          )
        )
      ) *> Dom.idle

  private def editor(template: Option[String], kind: DesignProductKind): ZIO[Scope, Any, Editor] =
    for
      i18n  <- EditorTranslations.init(Language.En)
      store <- InMemoryDesignStore.make
      ctrl  <- EditorController.init(i18n, EditorHost("device-test", store), EditorLaunch())
      _     <- ctrl.createFromTemplate(template, kind)
      page  <- Dom.mount(EditorApp.render(ctrl))
    yield Editor(page, ctrl)

  private def textOf(el: DesignElement): (String, TextStyle) = el.content match
    case ElementContent.Text(text, style) => (text, style)
    case other                            => throw new AssertionError(s"not a text: $other")

  /** A number as the inspector shows it. */
  private def shown(value: Double): String =
    BigDecimal(math.round(value * 10)).bigDecimal.movePointLeft(1).stripTrailingZeros.toPlainString

  "Inspector form" - {
    "a number is written on blur or Enter as one step; other edits and saves keep the input" in {
      for
        ed <- editor(None, DesignProductKind.Poster)
        _  <- ed.ctrl.addText(TextPreset.Heading)
        id <- ed.ctrl.selection.get.map(_.head)
        x    = ed.input("ve-x")
        size = ed.input("ve-font-size")
        font = ed.input("ve-font")
        text = ed.input("ve-text")
        start  <- ed.steps
        _      <- ed.typeInto("ve-x", "12,5")
        typing <- ed.steps
        // the document changes and is saved under the half-finished edit
        _ <- ed.ctrl.updateSelected(_.copy(opacity = 0.5), Some("opacity"))
        _ <- ed.ctrl.saveNow
        kept = x.value
        before <- ed.steps
        _      <- ed.blur("ve-x")
        moved  <- ed.element(id)
        after  <- ed.steps
        _      <- ed.typeInto("ve-font-size", "33")
        _      <- ed.press("ve-font-size", "Enter")
        sized  <- ed.element(id)
        _      <- ed.ctrl.undo
        _      <- ed.ctrl.undo
        undone <- ed.element(id)
      yield
        assert(typing == start && kept == "12,5")
        assert(moved.frame.x == 12.5 && after == before + 1)
        assert(textOf(sized)._2.sizePt == 33.0)
        assert(undone.frame.x != 12.5 && x.value == shown(undone.frame.x))
        assert(ed.input("ve-x") eq x)
        assert(ed.input("ve-font-size") eq size)
        assert(ed.input("ve-font") eq font)
        assert(ed.input("ve-text") eq text)
    }

    "typing text updates the design live, as one undo step, in the same textarea" in {
      for
        ed    <- editor(None, DesignProductKind.Poster)
        _     <- ed.ctrl.addText(TextPreset.Heading)
        id    <- ed.ctrl.selection.get.map(_.head)
        start <- ed.steps
        area = ed.input("ve-text")
        _     <- ed.typeInto("ve-text", "Hel")
        _     <- ed.typeInto("ve-text", "Hello")
        typed <- ed.element(id)
        end   <- ed.steps
        _     <- ed.ctrl.undo
        after <- ed.element(id)
      yield
        assert(textOf(typed)._1 == "Hello" && end == start + 1)
        assert(textOf(after)._1 == "Heading" && area.value == "Heading")
        assert(ed.input("ve-text") eq area)
        assert(area.getAttribute("data-ve-text-input") == id.value)
    }

    "an invalid number stays in the input with its translated issue and changes nothing" in {
      for
        ed     <- editor(None, DesignProductKind.Poster)
        _      <- ed.ctrl.addText(TextPreset.Heading)
        id     <- ed.ctrl.selection.get.map(_.head)
        before <- ed.element(id)
        _      <- ed.typeInto("ve-font-size", "9999")
        _      <- ed.blur("ve-font-size")
        issue = ed.page.get("#ve-font-size-error").textContent
        after <- ed.element(id)
        _     <- ed.ctrl.i18n.setLanguage(Language.Cs)
        czech = ed.page.get("#ve-font-size-error").textContent
      yield
        assert(before == after && ed.input("ve-font-size").value == "9999")
        assert(issue.nonEmpty && czech.nonEmpty && czech != issue)
    }

    "an edit left by selecting another element is not written to that element" in {
      for
        ed     <- editor(None, DesignProductKind.Poster)
        _      <- ed.ctrl.addText(TextPreset.Heading)
        first  <- ed.ctrl.selection.get.map(_.head)
        _      <- ed.ctrl.addText(TextPreset.Body)
        second <- ed.ctrl.selection.get.map(_.head)
        before <- ed.element(first)
        _      <- ed.typeInto("ve-x", "77")
        old = ed.input("ve-x")
        _     <- ed.ctrl.select(List(first))
        _     <- ZIO.succeed(old.dispatchEvent(new dom.FocusEvent("blur"))) *> Dom.idle
        after <- ed.element(first)
        other <- ed.element(second)
      yield
        assert(after == before && other.frame.x != 77.0)
        assert(ed.input("ve-x").value == shown(before.frame.x))
    }

    "the design name survives autosaves while typed and is renamed on Enter" in {
      for
        ed <- editor(None, DesignProductKind.Poster)
        name     = ed.input("ve-name")
        original = name.value
        _       <- ed.typeInto("ve-name", "Summer sale")
        _       <- ed.ctrl.addText(TextPreset.Body)
        _       <- ed.ctrl.saveNow
        pending <- ed.ctrl.session.get.map(_.get.name)
        kept = name.value
        _       <- ed.press("ve-name", "Enter")
        renamed <- ed.ctrl.session.get.map(_.get.name)
        _       <- ed.typeInto("ve-name", " ")
        _       <- ed.blur("ve-name")
        blank   <- ed.ctrl.session.get.map(_.get.name)
      yield
        assert(pending == original && kept == "Summer sale" && renamed == "Summer sale")
        assert(blank == "Summer sale" && ed.page.find("#ve-name-error").exists(_.textContent.nonEmpty))
        assert(ed.input("ve-name") eq name)
    }

    "cut panel: sliders and the shape select stay mounted and follow the cut" in {
      for
        ed <- editor(Some("sticker-circle-badge"), DesignProductKind.Sticker)
        select = ed.input("ve-cut-standard-shape")
        _ <- ed.ctrl.setCutShape(CutShape.Rectangle(4))
        slider = ed.page.get(".ve-panel .ve-range")
        _ <- ed.ctrl.setCutShape(CutShape.Rectangle(7.5))
        shown = slider.asInstanceOf[dom.HTMLInputElement].value
        same  = ed.page.get(".ve-panel .ve-range") eq slider
        _ <- ed.ctrl.setCutShape(CutShape.Heart)
        glyph = ed.page.all(".ve-panel .ve-seg-btn-active").size
      yield
        assert(shown == "7.5" && same)
        assert(glyph == 2) // the cut mode & the border fill
        assert(ed.input("ve-cut-standard-shape") eq select)
        assert(ed.page.html.contains("Heart"))
    }

    "calendar selects keep their node and re-translate" in {
      for
        ed <- editor(None, DesignProductKind.Poster)
        _  <- ed.ctrl.addCalendar
        id <- ed.ctrl.selection.get.map(_.head)
        month = ed.input("ve-cal-month")
        year  = ed.input("ve-cal-year")
        // the first option is the placeholder
        _    <- ed.page.fill("#ve-cal-month", month.asInstanceOf[dom.HTMLSelectElement].options(3).value)
        spec <- ed.element(id).map(_.content).map { case ElementContent.Calendar(s) => s; case o => sys.error(s"$o") }
        en = month.textContent
        _ <- ed.ctrl.i18n.setLanguage(Language.Cs)
        cs = month.textContent
      yield
        assert(spec.month == 3)
        assert(en.contains("March") && !cs.contains("March") && cs.toLowerCase.contains("březen"))
        assert(ed.input("ve-cal-month") eq month)
        assert(ed.input("ve-cal-year") eq year)
    }
  }
