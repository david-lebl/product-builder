package mpbuilder.ui.kit.form

import com.raquo.laminar.api.L.*
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.testkit.Dom
import org.scalajs.dom
import zio.*

object FormSpec extends ZSpec:

  private final case class SignIn(email: String, age: Int)

  private def visible(field: Field[?, ?]): Option[FieldIssue] = field.visibleIssue.unsafeCurrent

  "Field" - {
    "stays quiet until blur, then follows every edit" in {
      val email = Field("email", "", Rule.required.andThen(Rule.email))
      for
        _ <- email.set("jana")
        typing = visible(email)
        _ <- email.touch
        blurred = visible(email)
        _ <- email.set("jana@example.com")
        fixed = visible(email)
      yield
        assert(typing.isEmpty)
        assert(blurred == Some(FieldIssue.InvalidEmail))
        assert(fixed.isEmpty)
        assert(email.result == Right("jana@example.com"))
    }

    "Live shows the issue from the first edit, OnSubmit only once revealed" in {
      val live   = Field("a", "", Rule.int, ValidateMode.Live)
      val submit = Field("b", "", Rule.int, ValidateMode.OnSubmit)
      val before = visible(live)
      for
        _ <- live.set("x")
        _ <- submit.set("x") *> submit.touch
        quiet = visible(submit)
        _ <- submit.reveal
      yield
        assert(before.isEmpty)
        assert(visible(live) == Some(FieldIssue.NotAnInteger))
        assert(quiet.isEmpty)
        assert(visible(submit) == Some(FieldIssue.NotAnInteger))
    }

    "a server's rejection shows at once and goes with the next edit, also of a shared VarRef" in {
      val state = VarRef("a@b.cz")
      val taken = FieldIssue.App("err-taken")
      val email = Field.over("email", state, Rule.email)
      for
        _ <- email.reject(taken)
        shown = visible(email)
        _ <- email.set("b@b.cz")
        edited = visible(email)
        _ <- email.set("a@b.cz")
        retyped = visible(email)
        _ <- email.reject(taken)
        _ <- state.set("c@b.cz")
      yield
        assert(shown == Some(taken))
        assert(edited.isEmpty)
        assert(retyped.isEmpty)
        assert(visible(email).isEmpty)
    }

    "a dynamic rule re-validates when the state it depends on changes" in {
      val minimum = VarRef(1)
      val qty     = Field.dynamic("qty", VarRef("50"), minimum.map(m => Rule.int.andThen(Rule.min(m))))
      for
        _ <- qty.touch
        ok = visible(qty)
        _ <- minimum.set(100)
      yield
        assert(ok.isEmpty)
        assert(visible(qty) == Some(FieldIssue.OutOfRange(Some(BigDecimal(100)), None)))
        assert(qty.result.isLeft)
    }

    "reset(value) is the new clean baseline" in {
      val name = Field("name", "", Rule.required)
      for
        _ <- name.reveal
        _ <- name.reset("Jana")
        loaded = (name.isDirty.unsafeCurrent, visible(name))
        _ <- name.set("Petr")
        dirty = name.isDirty.unsafeCurrent
        _ <- name.reset
      yield
        assert(loaded == (false, None))
        assert(dirty)
        assert(name.raw.now() == "Jana")
    }
  }

  "Form" - {
    "reveals every issue and focuses the first invalid field instead of running" in {
      val email = Field("form-email", "", Rule.required)
      val age   = Field("form-age", "", Rule.int)
      val form  = Form(email, age)
      for
        page <- Dom.mount(div(input(idAttr := email.id), input(idAttr := age.id)))
        ran  <- Ref.make(false)
        _    <- form.submit(for e <- email.result; a <- age.result yield SignIn(e, a))(_ => ran.set(true))
        first = dom.document.activeElement.id
        _   <- email.set("x")
        _   <- form.validate
        did <- ran.get
      yield
        assert(first == "form-email")
        assert(visible(age) == Some(FieldIssue.Required))
        assert(dom.document.activeElement.id == "form-age")
        assert(!did)
        assert(!form.busy.unsafeCurrent)
    }

    "runs the parsed command once, however often it is submitted meanwhile" in {
      val email = Field("email", " a@b.cz ", Rule.email)
      val age   = Field("age", "42", Rule.int)
      val form  = Form(email, age)
      def cmd   = for e <- email.result; a <- age.result yield SignIn(e, a)
      for
        gate  <- Promise.make[Nothing, Unit]
        calls <- Ref.make(List.empty[SignIn])
        first <- form.submit(cmd)(c => calls.update(c :: _) *> gate.await).fork
        _     <- calls.get.repeatUntil(_.nonEmpty)
        busy = form.busy.unsafeCurrent
        _    <- form.submit(cmd)(c => calls.update(c :: _))
        _    <- gate.succeed(()) *> first.join
        seen <- calls.get
      yield
        assert(busy)
        assert(seen == List(SignIn("a@b.cz", 42)))
        assert(!form.busy.unsafeCurrent)
    }

    "a failed cross-field rule becomes the form's issue until the next submit" in {
      val a        = Field("a", "1", Rule.int)
      val b        = Field("b", "0", Rule.int)
      val form     = Form(a, b)
      val mismatch = FieldIssue.App("err-order")
      def submit   =
        form.submit(for x <- a.result; y <- b.result; r <- Either.cond(x <= y, (x, y), mismatch) yield r)(_ => ZIO.unit)
      for
        _ <- submit
        failed = form.issue.unsafeCurrent
        _ <- b.set("2")
        _ <- submit
      yield
        assert(failed == Some(mismatch))
        assert(form.issue.unsafeCurrent.isEmpty)
    }

    "stops being busy when the command dies" in {
      val form = Form()
      for exit <- form.submit(Right(()))(_ => ZIO.die(new RuntimeException("boom"))).exit
      yield
        assert(exit.isFailure)
        assert(!form.busy.unsafeCurrent)
    }

    "a dynamic form checks only the fields that apply" in {
      val company = VarRef(true)
      val name    = Field("name", "Jana", Rule.required)
      val ico     = Field("ico", "", Rule.required)
      val form    = Form.dynamic(if company.now() then Seq(name, ico) else Seq(name))
      for
        withCompany <- form.validate
        _           <- company.set(false)
        without     <- form.validate
      yield
        assert(!withCompany)
        assert(without)
    }
  }
