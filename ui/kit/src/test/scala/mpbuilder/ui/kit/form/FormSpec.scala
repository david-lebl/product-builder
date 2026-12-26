package mpbuilder.ui.kit.form

import cats.effect.{Deferred, IO}
import cats.syntax.all.*
import mpbuilder.testkit.CESpec
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.ui.kit.task.Run

class FormSpec extends CESpec:
  import FieldIssue.*

  "FormField" - {
    "an issue shows after leaving the field, then follows every edit" in {
      val email = FormField.text("email", Rule.email)
      email.edit("ja")
      assert(email.issue.peek() == None)
      email.blur()
      assert(email.issue.peek() == Some(InvalidEmail))
      email.edit("ja@example.com")
      assert(email.issue.peek() == None)
      email.edit("")
      assert(email.issue.peek() == Some(Required))
    }

    "a server issue shows at once and disappears on the next edit" in {
      val email = FormField.text("email", Rule.email, "a@b.cz")
      Run.now(email.fail(App("taken")))
      assert(email.issue.peek() == Some(App("taken")))
      email.edit("b@b.cz")
      assert(email.issue.peek() == None)
    }

    "load hides issues and sets what reset returns to" in {
      for
        name <- IO(FormField.text("name", Rule.required))
        _    <- name.reveal
        _    <- name.load("Jana")
        clean = (name.issue.peek(), name.dirty.peek())
        _     = name.edit("Eva")
        dirty = name.dirty.peek()
        _ <- name.reset
      yield
        assert(clean == (None, false))
        assert(dirty)
        assert(name.now() == "Jana")
    }

    "the rule and whether the field takes part follow other state" in {
      val min     = Ref.make(2)
      val company = Ref.make(true)
      val rule    = min.signal.map[Rule[String, String]](m => Rule.required.to(Rule.minLength(m)))
      val ico     = FormField.dynamic("ico", "abc", rule, active = company)
      ico.blur()
      assert(ico.issue.peek() == None)
      min.setNow(5)
      assert(ico.issue.peek() == Some(TooShort(5)))
      company.setNow(false)
      assert(ico.issue.peek() == None)
    }
  }

  "Form" - {
    final class Fixture:
      val name             = FormField.text("name", Rule.required)
      val email            = FormField.text("email", Rule.email)
      val focused          = Ref.make("")
      val saved            = Ref.make(List.empty[(String, String)])
      val form             = Form.withFocus(focused.set)(name, email)
      def submit: IO[Unit] = form.submit((name.valid, email.valid).tupled)(c => saved.update(c :: _))

    "a refused submit shows every issue, focuses the first field and runs nothing" in {
      val f = Fixture()
      f.submit.map { _ =>
        assert(f.form.issues.peek() == Seq("name" -> Required, "email" -> Required))
        assert(f.form.refused.peek())
        assert(f.focused.now() == "name")
        assert(f.saved.now() == Nil)
      }
    }

    "an accepted submit gets the parsed values" in {
      val f = Fixture()
      f.name.edit("  Jana ")
      f.email.edit("jana@example.com")
      f.submit.map { _ =>
        assert(f.saved.now() == List("Jana" -> "jana@example.com"))
        assert(!f.form.refused.peek())
      }
    }

    "a second submit while the first is running is ignored" in {
      val f = Fixture()
      f.name.edit("Jana")
      f.email.edit("jana@example.com")
      for
        gate  <- Deferred[IO, Unit]
        runs  <- IO.ref(0)
        first <- f.form.submit(f.name.valid)(_ => runs.update(_ + 1) *> gate.get).start
        _     <- IO.cede.untilM_(IO(f.form.busy.peek()))
        _     <- f.form.submit(f.name.valid)(_ => runs.update(_ + 1))
        _     <- gate.complete(())
        _     <- first.join
        n     <- runs.get
      yield
        assert(n == 1)
        assert(!f.form.busy.peek())
    }

    "busy ends when the action fails" in {
      val f = Fixture()
      f.name.edit("Jana")
      f.form.submit(f.name.valid)(_ => IO.raiseError(new Exception("boom"))).attempt.map { r =>
        assert(r.isLeft)
        assert(!f.form.busy.peek())
      }
    }

    "a check between fields can refuse the submit" in {
      val f = Fixture()
      f.name.edit("Jana")
      f.form.submit(f.name.valid.flatMap(_ => f.email.reject[String](App("differs"))))(_ => IO.unit).map { _ =>
        assert(f.focused.now() == "email")
        assert(f.email.issue.peek() == Some(App("differs")))
      }
    }
  }
