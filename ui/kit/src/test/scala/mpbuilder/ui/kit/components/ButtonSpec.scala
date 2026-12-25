package mpbuilder.ui.kit.components

import kyo.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.AppI18n

class ButtonSpec extends KitTest:

  private val notSubmit = """data-kyo-prop-type="button""""

  private def render(button: Button): String < Async = initI18n.map(i18n => html(button.id("b").ui)(using i18n))

  "Button" - {
    "never submits a form unless asked to" in {
      for
        plain  <- render(Button("Clear"))
        submit <- render(Button("Save").primary.submit)
        busy   <- render(Button("Save").primary.submit.busy(true))
      yield
        assert(tag(plain, "b").contains(notSubmit) && tag(plain, "b").contains("mp-btn-secondary"))
        assert(!tag(submit, "b").contains(notSubmit) && tag(submit, "b").contains("mp-btn-primary"))
        assert(tag(busy, "b").contains(notSubmit))
    }

    "a busy one shows a spinner instead of its icon and keeps the focus" in {
      for out <- render(Button("Save").icon(Icon.Check).busy(true))
      yield
        assert(tag(out, "b").contains("""aria-busy="true"""") && tag(out, "b").contains("""aria-disabled="true""""))
        assert(!tag(out, "b").contains(" disabled"))
        assert(out.contains("mp-spinner") && !out.contains("<svg"))
    }

    "says its state and the spoken label" in {
      for
        out  <- render(Button("Remove").spoken("Remove Flyers").pressed(true).expanded(false).count(3))
        none <- render(Button("Cart").count(0))
      yield
        val b = tag(out, "b")
        assert(b.contains("""aria-label="Remove Flyers""""))
        assert(
          b.contains("""aria-pressed="true"""") && b.contains("""aria-expanded="false"""") && b.contains("mp-btn-on")
        )
        assert(out.contains("mp-count-pill") && !none.contains("mp-count-pill"))
    }

    "a link is an anchor, and a plain disabled button when it cannot be followed" in {
      for
        link     <- render(Button("Open").href("#/orders"))
        disabled <- render(Button("Open").href("#/orders").disabled(true))
      yield
        assert(tag(link, "b").startsWith("<a") && tag(link, "b").contains("""href="#/orders""""))
        assert(tag(disabled, "b").startsWith("<button") && tag(disabled, "b").contains(" disabled"))
    }
  }

  "IconButton always has a name" in {
    for
      given AppI18n[Locale] <- initI18n
      out                   <- html(IconButton(Icon.Close, "Close").small.tooltip.count(120).id("b").ui)
    yield
      assert(tag(out, "b").contains("""aria-label="Close"""") && tag(out, "b").contains("""data-tooltip="Close""""))
      assert(out.contains("99+"))
  }
end ButtonSpec
