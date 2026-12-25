package mpbuilder.admin.views

import kyo.*
import kyo.test.*
import mpbuilder.admin.TestFiles
import mpbuilder.admin.i18n.AdminTranslations
import mpbuilder.admin.state.BackofficeState
import mpbuilder.identity.demo.SampleIdentity
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.ui.kit.form.FieldIssue

class AdminLoginSpec extends Test[Any]:

  private def withSession[A](
      f: (BackofficeState, AdminLoginView.Session) => A < (Abort[Any] & Async & Scope)
  ): A < (Abort[Any] & Async & Scope) =
    for
      rt      <- SampleShowcaseRuntime.make()
      i18n    <- AdminTranslations.init(Language.En)
      state   <- BackofficeState.init(rt.backoffice, i18n)(TestFiles.staff(rt.backoffice), TestFiles.links)
      session <- AdminLoginView.Session.init(state)
      res     <- f(state, session)
    yield res

  private def signIn(state: BackofficeState, s: AdminLoginView.Session, email: String, password: String): Unit < Async =
    for
      _ <- s.email.edit(email)
      _ <- s.password.edit(password)
      _ <- I18n.let(state.i18n.handle)(s.submit)
      _ <- state.loaders.settled
    yield ()

  private def html(state: BackofficeState, s: AdminLoginView.Session): String < Async =
    I18n.let(state.i18n.handle)(
      UI.runRender(AdminLoginView.view(state, s)).take(1).run.map(_.headMaybe.getOrElse(""))
    )

  "Staff sign-in" - {
    "marks both fields and does not ask the server" in {
      withSession { (state, s) =>
        for
          _        <- signIn(state, s, "admin@", " ")
          email    <- s.email.issue.current
          password <- s.password.issue.current
          error    <- s.error.get
          page     <- html(state, s)
        yield
          assert(email.contains(FieldIssue.InvalidEmail))
          assert(password.contains(FieldIssue.Required))
          assert(error.isEmpty)
          assert(page.split("aria-invalid=\"true\"", -1).length == 3)
      }
    }

    "explains a wrong password in the user's language, then signs in" in {
      withSession { (state, s) =>
        for
          _      <- signIn(state, s, "admin@printshop.cz", "wrong-password")
          en     <- html(state, s)
          _      <- state.i18n.setLanguage(Language.Cs)
          cs     <- html(state, s)
          denied <- state.auth.get
          _      <- signIn(state, s, "admin@printshop.cz", SampleIdentity.demoEmployeePassword.value)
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
