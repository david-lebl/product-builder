package mpbuilder.ui.kit.form

import kyo.*
import kyo.test.*
import mpbuilder.ui.kit.task.Loaders

class FormSpec extends Test[Any]:

  "FormField" - {
    "stays quiet until the user leaves it, then follows every edit" in {
      for
        email  <- FormField.text("email", Rule.email)
        typing <- email.edit("jan").andThen(email.issue.current)
        left   <- email.blur.andThen(email.issue.current)
        fixed  <- email.edit("jan@example.com").andThen(email.issue.current)
        broken <- email.edit("").andThen(email.issue.current)
      yield
        assert(typing == None)
        assert(left == Some(FieldIssue.InvalidEmail))
        assert(fixed == None)
        assert(broken == Some(FieldIssue.Required))
    }

    "a server issue shows at once and disappears on the next edit" in {
      val taken = FieldIssue.App("email-taken")
      for
        email  <- FormField.text("email", Rule.email, "jan@example.com")
        failed <- email.fail(taken).andThen(email.issue.current)
        edited <- email.edit("eva@example.com").andThen(email.issue.current)
      yield
        assert(failed == Some(taken))
        assert(edited == None)
    }

    "follows a rule that depends on other state, and shows nothing while inactive" in {
      for
        required <- Signal.initRef(true)
        active   <- Signal.initRef(true)
        rule = required.map(r => if r then Rule.required else Rule.text)
        vat     <- FormField.dynamic("vat", "", rule, active)
        shown   <- vat.blur.andThen(vat.issue.current)
        relaxed <- required.set(false).andThen(vat.issue.current)
        off     <- required.set(true).andThen(active.set(false)).andThen(vat.issue.current)
      yield
        assert(shown == Some(FieldIssue.Required))
        assert(relaxed == None)
        assert(off == None)
    }

    "load is the new baseline; reset returns to it" in {
      for
        city    <- FormField.text("city", Rule.required, "Brno")
        clean   <- city.dirty.current
        changed <- city.edit("Praha").andThen(city.dirty.current)
        loaded  <- city.load("Plzeň").andThen(city.dirty.current)
        _       <- city.edit("").andThen(city.blur).andThen(city.reset)
        value   <- city.raw.get
        issue   <- city.issue.current
      yield
        assert(!clean && changed && !loaded)
        assert(value == "Plzeň")
        assert(issue == None)
    }
  }

  "Form" - {
    "an invalid submit shows all issues, focuses the first field and runs nothing" in {
      for
        loaders <- Loaders.init
        focused <- AtomicRef.init(List.empty[String])
        runs    <- AtomicRef.init(List.empty[(String, String)])
        name    <- FormField.text("name", Rule.required)
        email   <- FormField.text("email", Rule.email)
        form    <- Form.make(loaders, id => focused.updateAndGet(id :: _).unit)(name, email)
        submit = form.submit(for n <- name.valid; e <- email.valid yield (n, e))(c => runs.updateAndGet(c :: _).unit)
        _      <- submit
        issues <- form.issues.current
        _      <- name.edit(" Jana ").andThen(email.edit("jana@example.com")).andThen(submit)
        _      <- loaders.settled
        ids    <- focused.get
        sent   <- runs.get
        busy   <- form.busy.get
      yield
        assert(issues == Seq("name" -> FieldIssue.Required, "email" -> FieldIssue.Required))
        assert(ids == List("name"))
        assert(sent == List("Jana" -> "jana@example.com"))
        assert(!busy)
    }

    "does not wait for the action, and ignores a second submit while it runs" in {
      for
        loaders <- Loaders.init
        gate    <- Latch.init(1)
        count   <- AtomicInt.init(0)
        name    <- FormField.text("name", Rule.required, "Jana")
        form    <- Form.init(loaders)(name)
        submit = form.submit(name.valid)(_ => count.incrementAndGet.andThen(gate.await))
        _      <- submit
        during <- form.busy.get
        _      <- submit
        _      <- gate.release
        _      <- loaders.settled
        after  <- form.busy.get
        runs   <- count.get
      yield
        assert(during && !after)
        assert(runs == 1)
    }

    "a failed action ends busy; a check between fields can reject one of them" in {
      for
        loaders <- Loaders.init
        from    <- FormField.text("from", Rule.int(), "10")
        to      <- FormField.text("to", Rule.int(), "5")
        form    <- Form.init(loaders)(from, to)
        order = FieldIssue.App("to-before-from")
        _ <- form.submit {
          for
            a <- from.valid
            b <- to.valid
            _ <- if b < a then to.reject(order) else Kyo.unit
          yield a -> b
        }(_ => Kyo.unit)
        issues <- form.issues.current
        _      <- form.submit(from.valid)(_ => Abort.panic(new Exception("boom")))
        _      <- loaders.settled
        busy   <- form.busy.get
      yield
        assert(issues == Seq("to" -> order))
        assert(!busy)
    }
  }
