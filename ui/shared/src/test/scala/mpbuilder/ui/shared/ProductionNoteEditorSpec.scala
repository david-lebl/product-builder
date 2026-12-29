package mpbuilder.ui.shared.components

import mpbuilder.shared.Language
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.shared.i18n.Languages
import mpbuilder.ui.testkit.Dom
import org.scalajs.dom
import zio.*

object ProductionNoteEditorSpec extends ZSpec:

  private val Save   = ".mp-production-note-editor .mp-btn-primary"
  private val Cancel = ".mp-production-note-editor .mp-btn-ghost"
  private val Field  = "#production-note"

  /** An editor that is open on "line" with the note "Old". */
  private def opened(onSave: Option[String] => UIO[Boolean], lang: Language = Language.En) =
    for
      i18n   <- Languages.init(lang)
      handle <- ProductionNoteEditor.Handle.make
      page   <- Dom.mount(handle.render("line", Some("Old"), editable = true, i18n, onSave))
      _      <- handle.start("line", Some("Old"))
    yield (handle, page)

  private def press(page: Dom.Page, name: String): UIO[dom.KeyboardEvent] = ZIO.succeed {
    val ev = new dom.KeyboardEvent(
      "keydown",
      new dom.KeyboardEventInit { key = name; bubbles = true; cancelable = true }
    )
    page.get(Field).dispatchEvent(ev)
    ev
  }

  "ProductionNoteEditor" - {
    "saves once while a save is running, and nothing else can be done with the note until it is answered" in {
      ZIO.scoped {
        for
          answer         <- Promise.make[Nothing, Boolean]
          saved          <- Ref.make(List.empty[Option[String]])
          (handle, page) <- opened(note => saved.update(note :: _) *> answer.await)
          _              <- page.fill(Field, " New ")
          _              <- ZIO.succeed { page.get(Save).click(); page.get(Save).click() }
          busy     = page.get(Save).getAttribute("aria-busy")
          readOnly = page.get(Field).hasAttribute("readonly")
          noCancel = page.get(Cancel).hasAttribute("disabled")
          _    <- press(page, "Escape")
          _    <- handle.start("other", None)
          open <- handle.editingKey.get
          _    <- answer.succeed(true)
          _    <- Dom.idle
          sent <- saved.get
          done <- handle.editingKey.get
          free <- handle.saving.get
        yield
          assert(busy == "true" && readOnly && noCancel)
          assert(open.contains("line"))
          assert(sent == List(Some("New")))
          assert(done.isEmpty && !free && page.find(Field).isEmpty)
      }
    }

    "a refused save keeps the text and says so at the field until the text changes" in {
      ZIO.scoped {
        ZIO
          .foreach(List(Language.En -> "could not be saved", Language.Cs -> "nepodařilo uložit")) { (lang, message) =>
            for
              (_, page) <- opened(_ => ZIO.succeed(false), lang)
              _         <- page.fill(Field, "New")
              before = page.text
              _ <- page.click(Save)
              after   = page.text
              invalid = page.get(Field).getAttribute("aria-invalid")
              busy    = page.get(Save).getAttribute("aria-busy")
              kept    = page.html.contains(">New</textarea>")
              _ <- page.fill(Field, "Newer")
            yield
              assert(!before.contains(message) && after.contains(message))
              assert(invalid == "true" && busy == "false" && kept)
              assert(!page.text.contains(message))
          }
          .unit
      }
    }

    "Escape cancels, and a dialog around it does not get the key" in {
      ZIO.scoped {
        for
          (handle, page) <- opened(_ => ZIO.succeed(true))
          other          <- press(page, "a")
          still          <- handle.editingKey.get
          escape         <- press(page, "Escape")
          closed         <- handle.editingKey.get
        yield
          assert(!other.defaultPrevented && still.contains("line"))
          assert(escape.defaultPrevented && closed.isEmpty && page.text.contains("Old"))
      }
    }
  }
