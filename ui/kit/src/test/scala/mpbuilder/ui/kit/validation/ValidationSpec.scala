package mpbuilder.ui.kit.validation

import com.raquo.laminar.api.L.*
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.i18n.{KitLabels, Locale}
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.testkit.Dom
import zio.*

object ValidationSpec extends ZSpec:

  "FieldModel & FormModel" - {
    "OnBlurThenLive stays quiet until touched or validated, then clears live when fixed" in {
      val emailField = FieldModel.static(
        initial = "",
        validator = Validator.required("Required") & Validator.email("Bad email"),
        mode = ValidateMode.OnBlurThenLive
      )
      for
        err0 <- Dom.current(emailField.error)
        _    <- emailField.set("not-an-email")
        err1 <- Dom.current(emailField.error) // still untouched → quiet
        _    <- emailField.touch
        err2 <- Dom.current(emailField.error) // blurred → shows Bad email
        _    <- emailField.set("ok@example.com")
        err3 <- Dom.current(emailField.error) // fixed → clears immediately
        _    <- emailField.set("")
        err4 <- Dom.current(emailField.error) // emptied while touched → Required
      yield
        assert(err0.isEmpty)
        assert(err1.isEmpty)
        assert(err2 == Some("Bad email"))
        assert(err3.isEmpty)
        assert(err4 == Some("Required"))
    }

    "externalError takes precedence and clears on the next edit" in {
      val field = FieldModel.static("dup@example.com", Validator.required("Required"))
      for
        _    <- field.setExternalError(Some("Email already in use"))
        err0 <- Dom.current(field.error)
        ok0  <- field.validate
        _    <- field.set("unique@example.com")
        err1 <- Dom.current(field.error)
        ok1  <- field.validate
      yield
        assert(err0 == Some("Email already in use"))
        assert(!ok0)
        assert(err1.isEmpty)
        assert(ok1)
    }

    "validator messages react to locale changes" in {
      val locRef = VarRef(Locale("en"))
      val field  = FieldModel(
        initial = "",
        validator = locRef.map(l => Validator.required(KitLabels.of(l))),
        mode = ValidateMode.Live
      )
      for
        enErr <- Dom.current(field.error)
        _     <- locRef.set(Locale("cs"))
        csErr <- Dom.current(field.error)
      yield
        assert(enErr == Some(KitLabels.en.required))
        assert(csErr == Some(KitLabels.cs.required))
    }

    "FormModel.validateAll validates every field without short-circuiting and aggregates errors" in {
      val f1   = FieldModel.static("", Validator.required("Name required"))
      val f2   = FieldModel.static("bad", Validator.email("Invalid email"))
      val form = FormModel(f1, f2)
      for
        valid0 <- form.validateAll
        errs0  <- Dom.current(form.errors)
        _      <- f1.set("Alice")
        _      <- f2.set("alice@example.com")
        valid1 <- form.validateAll
        errs1  <- Dom.current(form.errors)
        _      <- form.resetAll
        v1     <- f1.get
        dirty  <- Dom.current(form.isDirty)
      yield
        assert(!valid0)
        assert(errs0 == List("Name required", "Invalid email"))
        assert(valid1)
        assert(errs1.isEmpty)
        assert(v1 == "")
        assert(!dirty)
    }
  }
