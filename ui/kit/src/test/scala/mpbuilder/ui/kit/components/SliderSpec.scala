package mpbuilder.ui.kit.components

import zio.*
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.components.KitDomTest.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom

object SliderSpec extends ZSpec:

  private def attr(root: dom.Element, name: String): String = root.input("input").getAttribute(name)

  "every move changes the value and what is written" in {
    val opacity = VarRef(40)
    HtmlSnapshot.mounted(
      Slider(FieldPort.over("opacity", opacity), "Opacity")(0, 100)(_.step := 5, _.suffix := "%", _.help := "Of all")
    ) { root =>
      val range = root.input("#opacity")
      assert(root.textOf("label[for=opacity]") == "Opacity" && root.textOf("#opacity-msg") == "Of all")
      assert(range.`type` == "range" && range.value == "40")
      assert(List("min", "max", "step").map(attr(root, _)) == List("0", "100", "5"))
      assert(root.textOf(".mp-slider-value") == "40\u00a0%" && attr(root, "aria-valuetext") == "40\u00a0%")
      root.enter("#opacity", "55") // `input` only: the thumb is still held
      assert(opacity.now() == 55 && root.textOf(".mp-slider-value") == "55\u00a0%")
      assert(range.style.getPropertyValue("--fill") == "0.55")
      opacity.unsafeSet(10)
      assert(range.value == "10" && (root.input("#opacity") eq range))
    }
  }

  "decimal steps, in the numbers of the language or in own words" in {
    val zoom = VarRef(1.5)
    HtmlSnapshot.mounted(
      div(
        Slider(FieldPort.over("a", zoom), "Zoom")(0.5, 4.0)(_.step := 0.1),
        Slider(FieldPort.over("b", zoom), "Zoom")(0.5, 4.0)(_.step := 0.1, _.valueText(z => s"${(z * 100).round} %"))
      )
    ) { root =>
      root.enter("#a", "2.3")
      assert(zoom.now() == 2.3 && root.input("#b").value == "2.3")
      assert(root.textOf("#a + .mp-slider-value") == "2.3" && root.textOf("#b + .mp-slider-value") == "230 %")
      inCzech(assert(root.textOf("#a + .mp-slider-value") == "2,3"))
    }
  }

  "read-only and disabled do not move" in {
    val value              = VarRef(3)
    val (locked, disabled) = (VarRef(true), VarRef(false))
    HtmlSnapshot.mounted(
      Slider(FieldPort.over("s", value), "S")(0, 10)(_.readOnly <-- locked, _.disabled <-- disabled)
    ) { root =>
      root.enter("#s", "7")
      assert(value.now() == 3 && root.input("#s").value == "3")
      assert(attr(root, "aria-readonly") == "true" && !root.input("#s").disabled)
      locked.unsafeSet(false)
      root.enter("#s", "7")
      assert(value.now() == 7)
      disabled.unsafeSet(true)
      assert(root.input("#s").disabled)
    }
  }

  "a value cut off by a limit comes back with the limit" in {
    val (value, max) = (VarRef(80), Var(100))
    HtmlSnapshot.mounted(Slider(FieldPort.over("s", value), "S")(0, max.signal)(_.hideValue, _.hideLabel)) { root =>
      max.set(50)
      root.input("#s").value = "50" // as a browser does by itself
      assert(value.now() == 80)
      max.set(100)
      assert(root.input("#s").value == "80")
      assert(!root.has(".mp-slider-value") && attr(root, "aria-label") == "S")
    }
  }

  "shows the error of its field" in {
    val field = FormField("s", 1, (n: Int) => Either.cond(n > 5, n, FieldIssue.Message("Too little")))
    HtmlSnapshot.mounted(Slider(field, "S")(0, 10)()) { root =>
      root.leave("#s")
      assert(root.textOf("#s-msg") == "Too little" && attr(root, "aria-invalid") == "true")
      root.enter("#s", "6")
      assert(root.textOf("#s-msg").isEmpty)
    }
  }
end SliderSpec
