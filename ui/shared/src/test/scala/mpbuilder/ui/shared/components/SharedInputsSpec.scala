package mpbuilder.ui.shared.components

import com.raquo.laminar.api.L.*
import mpbuilder.shared.Language
import mpbuilder.testkit.ZSpec
import mpbuilder.customers.CompanyLookupError
import mpbuilder.ui.kit.form.{Field, FieldIssue}
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.shared.form.DomainRules
import mpbuilder.ui.shared.i18n.Languages
import mpbuilder.ui.testkit.Dom
import org.scalajs.dom
import zio.*

object SharedInputsSpec extends ZSpec:

  "Company lookup" - {
    "edits its form field on one input and shows the field's issue in the current language" in {
      for
        i18n <- Languages.init(Language.En)
        ico    = Field("company-ico", "", DomainRules.ico)
        lookup = CompanyLookup.Controller.over(
          ico.raw,
          _ => ZIO.fail(CompanyLookupError.RegistryUnavailable("down")),
          _ => ZIO.unit
        )
        page <- Dom.mount(
          CompanyLookup
            .field(i18n, lookup, "IČO", required = true, issue = ico.visibleIssue, id = ico.id, onBlur = ico.touch)
        )
        input = page.get("#company-ico")
        _ <- page.fill("#company-ico", "123")
        quiet = page.find("#company-ico-error")
        _ <- ico.reveal
        en = page.get("#company-ico-error").textContent
        _ <- i18n.setLanguage(Language.Cs)
        _ <- Dom.idle
        cs = page.get("#company-ico-error").textContent
        raw <- ico.raw.get
      yield
        assert(raw == "123" && quiet.isEmpty)
        assert(ico.result == Left(FieldIssue.App("err-ico")))
        assert(en.nonEmpty && cs.nonEmpty && en != cs && !cs.contains("‹"))
        assert(page.get("#company-ico") eq input)
    }
  }

  "Production note editor" - {
    "keeps its text area while the line is refreshed and closes once the note is saved" in {
      for
        i18n  <- Languages.init(Language.En)
        saved <- Ref.make(Option.empty[String])
        note   = VarRef[Option[String]](None)
        open   = VarRef(true)
        editor = ProductionNoteEditor.Handle()
        page <- Dom.mount(
          div(
            editor.render("line-1", note.signal, open.signal, i18n, text => saved.set(text) *> note.set(text).as(true))
          )
        )
        _ <- page.click(".mp-production-note-add")
        area = page.get("#production-note-line-1")
        _ <- page.fill("#production-note-line-1", "  Matte side out ")
        _ <- note.set(Some("Changed elsewhere"))
        same = page.get("#production-note-line-1") eq area
        text = area.asInstanceOf[dom.HTMLTextAreaElement].value
        _    <- page.click(".mp-btn-primary")
        sent <- saved.get
      yield
        assert(same && text == "  Matte side out ")
        assert(sent.contains("Matte side out"))
        assert(page.find("textarea").isEmpty && page.get(".mp-production-note").textContent.contains("Matte side out"))
    }

    "stops editing when the line is no longer editable" in {
      for
        i18n <- Languages.init(Language.En)
        open   = VarRef(true)
        editor = ProductionNoteEditor.Handle()
        page <- Dom.mount(div(editor.render("line-1", Val(None), open.signal, i18n, _ => ZIO.succeed(true))))
        _    <- page.click(".mp-production-note-add")
        _    <- open.set(false)
      yield assert(page.find("textarea").isEmpty && page.find("button").isEmpty)
    }
  }
