package mpbuilder.ui.shared.components

import com.raquo.laminar.api.L.Val
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.shared.theme.SharedTheme
import mpbuilder.ui.testkit.Dom
import org.scalajs.dom
import zio.*

object PriceMatrixViewSpec extends ZSpec:

  "The quantities of the price matrix stay in view while it scrolls sideways" in {
    ZIO.scoped {
      for
        _ <- ZIO.acquireRelease(ZIO.succeed {
          val style = dom.document.createElement("style")
          style.textContent = SharedTheme.css
          dom.document.head.appendChild(style)
        })(style => ZIO.succeed { val _ = dom.document.head.removeChild(style) })
        page <- Dom.mount(PriceMatrixView.skeleton(Val("Loading"), rows = 2, cols = 3))
        quantities = page.all(".mp-matrix-scroll .mp-matrix-qty-col")
        styles     = quantities.map(dom.window.getComputedStyle(_))
      yield
        assert(quantities.size == 3) // header and two rows
        assert(styles.forall(s => s.position == "sticky" && s.left.startsWith("0") && s.zIndex == "1"))
        // Opaque, and in the colour of the row, or the prices would show through.
        assert(SharedTheme.css.contains("z-index: 1; background-color: var(--mp-surface);"))
        assert(
          SharedTheme.css.contains(
            ".mp-matrix-row-active > .mp-matrix-qty-col { background-color: var(--mp-surface-alt); }"
          )
        )
    }
  }
