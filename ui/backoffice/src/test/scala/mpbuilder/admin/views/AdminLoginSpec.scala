package mpbuilder.admin.views

import zio.*
import mpbuilder.admin.TestFiles
import mpbuilder.admin.i18n.AdminTranslations
import mpbuilder.admin.state.BackofficeState
import mpbuilder.identity.demo.SampleIdentity
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.form.FieldIssue

object AdminLoginSpec extends ZSpec:

  private def withSession[A](f: (BackofficeState, AdminLoginView.Session) => ZIO[Scope, Any, A]): ZIO[Scope, Any, A] =
    for
      rt    <- SampleShowcaseRuntime.make()
      i18n  <- AdminTranslations.init(Language.En)
      state <- BackofficeState.init(rt.backoffice, i18n)(TestFiles.staff(rt.backoffice), TestFiles.links)
      res   <- f(state, AdminLoginView.Session(state))
    yield res

  private def signIn(s: AdminLoginView.Session, email: String, password: String): UIO[Unit] =
    ZIO.succeed {
      s.email.edit(email)
      s.password.edit(password)
    } *> s.submit

  "Staff sign-in" - {
    "marks both fields and does not ask the server" in {
      withSession { (state, s) =>
        for
          _        <- signIn(s, "admin@", " ")
          email    <- s.email.issue.current
          password <- s.password.issue.current
          error    <- s.error.get
          page     <- HtmlSnapshot.html(AdminLoginView.view(state, s))
        yield
          assert(email.contains(FieldIssue.InvalidEmail))
          assert(password.contains(FieldIssue.Required))
          assert(error.isEmpty)
          assert(page.split("aria-invalid=\"true\"", -1).length == 3)
      }
    }

    "explains a wrong password in the user's language, then signs in" in {
      withSession { (state, s) =>
        val page = AdminLoginView.view(state, s)
        for
          _      <- signIn(s, "admin@printshop.cz", "wrong-password")
          en     <- HtmlSnapshot.html(page)
          _      <- state.setLanguage(Language.Cs)
          cs     <- HtmlSnapshot.html(AdminLoginView.view(state, s))
          denied <- state.auth.get
          _      <- signIn(s, "admin@printshop.cz", SampleIdentity.demoEmployeePassword.value)
          auth   <- state.auth.get
          error  <- s.error.get
        yield
          assert(en.contains("role=\"alert\"") && en.contains("The e-mail or the password is not correct."))
          assert(cs.contains("E-mail nebo heslo nesouhlasí."))
          assert(Seq(en, cs).forall(h => !h.contains("‹") && !h.contains("›")))
          assert(denied.isEmpty && auth.isDefined && error.isEmpty)
      }
    }
  }
