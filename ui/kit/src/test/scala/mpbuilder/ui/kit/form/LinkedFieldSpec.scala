package mpbuilder.ui.kit.form

import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.KitI18n
import mpbuilder.ui.kit.components.NumberField
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.testkit.Dom
import org.scalajs.dom
import zio.*

object LinkedFieldSpec extends ZSpec:

  private val rule = Rule.int.andThen(Rule.between(1, 500))

  private def inputOf(page: Dom.Page): dom.HTMLInputElement = page.get("#n").asInstanceOf[dom.HTMLInputElement]

  private def press(page: Dom.Page, pressed: String): UIO[Unit] =
    ZIO.succeed {
      inputOf(page).dispatchEvent(
        new dom.KeyboardEvent("keydown", new dom.KeyboardEventInit { key = pressed; bubbles = true })
      )
    } *> Dom.idle

  private def blur(page: Dom.Page): UIO[Unit] =
    ZIO.succeed(inputOf(page).dispatchEvent(new dom.FocusEvent("blur"))) *> Dom.idle

  "LinkedField" - {
    "live: writes valid input at once and keeps invalid input with its issue" in {
      given AppI18n[String] = KitI18n.make()
      val state             = VarRef(100)
      val link              = LinkedField.live("n", state.signal, rule)(state.set)
      for
        page <- Dom.mount(NumberField.linked(link).ui)
        native = inputOf(page)
        _ <- page.fill("#n", "250")
        written = state.now()
        _ <- page.fill("#n", "")
        blank = (state.now(), native.value, page.find("#n-error").isDefined)
        _ <- page.fill("#n", "9000")
        _ <- blur(page)
        high = (state.now(), native.value, page.get("#n-error").textContent)
        _ <- state.set(300)
        followed = (native.value, page.find("#n-error").isDefined)
        _ <- page.fill("#n", "")
        _ <- link.revert
        _ <- page.fill("#n", "0042")
        _ <- blur(page)
      yield
        assert(written == 250)
        assert(blank == (250, "", true))
        assert(high._1 == 250 && high._2 == "9000" && high._3.contains("500"))
        assert(followed == ("300", false))
        assert(state.now() == 42 && native.value == "42")
        assert(inputOf(page) eq native)
    }

    "on commit: writes on blur, Enter and arrow steps, never untouched rounded input" in {
      given AppI18n[String] = KitI18n.make()
      val state             = VarRef(BigDecimal("12.345"))
      for
        writes <- Ref.make(0)
        link = LinkedField.onCommit("n", state.signal, Rule.decimal, (n: BigDecimal) => f"$n%.1f")(n =>
          writes.update(_ + 1) *> state.set(n)
        )
        page <- Dom.mount(NumberField.linked(link).decimal.ui)
        _    <- blur(page)
        n0   <- writes.get
        _    <- page.fill("#n", "20")
        typed = state.now()
        _ <- press(page, "Enter")
        entered = state.now()
        _ <- press(page, "ArrowUp")
        stepped = state.now()
        _  <- page.fill("#n", "30,25")
        _  <- blur(page)
        n1 <- writes.get
      yield
        assert(n0 == 0)
        assert(typed == BigDecimal("12.345"))
        assert(entered == BigDecimal(20))
        assert(stepped == BigDecimal(21))
        assert(state.now() == BigDecimal("30.25"))
        assert(n1 == 3)
        assert(inputOf(page).value.startsWith("30") && inputOf(page).value.length == 4)
    }

    "lastOf keeps the last accepted value" in {
      val state  = VarRef[Either[String, Int]](Right(1))
      val number = state.lastOf(0)(_.toOption)
      for
        page <- Dom.mount(com.raquo.laminar.api.L.span(com.raquo.laminar.api.L.child.text <-- number.map(_.toString)))
        _    <- state.set(Right(2))
        _    <- state.set(Left("other"))
      yield assert(page.text == "2")
    }
  }
