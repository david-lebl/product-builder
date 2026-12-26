package mpbuilder.ui.kit.form

import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import zio.*

object FormSpec extends ZSpec:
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
      UiRuntime.runNow(email.fail(App("taken")))
      assert(email.issue.peek() == Some(App("taken")))
      email.edit("b@b.cz")
      assert(email.issue.peek() == None)
    }

    "load hides issues and sets what reset returns to" in {
      for
        name <- ZIO.succeed(FormField.text("name", Rule.required))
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
      val min     = VarRef(2)
      val company = VarRef(true)
      val rule    = min.signal.map[Rule[String, String]](m => Rule.required.to(Rule.minLength(m)))
      val ico     = FormField.dynamic("ico", "abc", rule, active = company)
      ico.blur()
      assert(ico.issue.peek() == None)
      min.unsafeSet(5)
      assert(ico.issue.peek() == Some(TooShort(5)))
      company.unsafeSet(false)
      assert(ico.issue.peek() == None)
    }
  }

  "Form" - {
    final class Fixture:
      val name              = FormField.text("name", Rule.required)
      val email             = FormField.text("email", Rule.email)
      val focused           = VarRef("")
      val saved             = VarRef(List.empty[(String, String)])
      val form              = Form.withFocus(focused.set)(name, email)
      def submit: UIO[Unit] = form.submit(name.valid.zip(email.valid))(c => saved.update(c :: _))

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
        gate  <- Promise.make[Nothing, Unit]
        runs  <- Ref.make(0)
        first <- f.form.submit(f.name.valid)(_ => runs.update(_ + 1) *> gate.await).fork
        _     <- ZIO.yieldNow.repeatUntilZIO(_ => ZIO.succeed(f.form.busy.peek()))
        _     <- f.form.submit(f.name.valid)(_ => runs.update(_ + 1))
        _     <- gate.succeed(())
        _     <- first.join
        n     <- runs.get
      yield
        assert(n == 1)
        assert(!f.form.busy.peek())
    }

    "busy ends when the action dies" in {
      val f = Fixture()
      f.name.edit("Jana")
      f.form.submit(f.name.valid)(_ => ZIO.die(new Exception("boom"))).exit.map { r =>
        assert(r.isFailure)
        assert(!f.form.busy.peek())
      }
    }

    "a check between fields can refuse the submit" in {
      val f = Fixture()
      f.name.edit("Jana")
      f.form.submit(f.name.valid.flatMap(_ => f.email.reject[String](App("differs"))))(_ => ZIO.unit).map { _ =>
        assert(f.focused.now() == "email")
        assert(f.email.issue.peek() == Some(App("differs")))
      }
    }
  }
