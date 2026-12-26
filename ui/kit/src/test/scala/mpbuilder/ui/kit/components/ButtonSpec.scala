package mpbuilder.ui.kit.components

import kyo.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.FieldTheme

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

  "looks for coloured backgrounds, menus and headers" in {
    for
      light   <- render(Button("Start").primary.large.onColor)
      glass   <- render(Button("Start").onColor)
      item    <- render(Button("Orders").ghost.fullWidth.alignStart.current(true))
      other   <- render(Button("Orders").ghost.current(false))
      compact <- render(Button("Orders").icon(Icon.Cart).iconOnCompact)
    yield
      assert(tag(light, "b").contains("mp-btn-light") && tag(glass, "b").contains("mp-btn-glass"))
      assert(tag(item, "b").contains("""aria-current="page"""") && tag(item, "b").contains("mp-btn-on"))
      assert(tag(item, "b").contains("mp-btn-start"))
      assert(!tag(other, "b").contains("aria-current") && tag(other, "b").contains("mp-btn-ghost"))
      assert(tag(compact, "b").contains("""aria-label="Orders"""") && compact.contains("mp-hide-lg"))
  }

  "IconButton marks deleting" in {
    for
      given AppI18n[Locale] <- initI18n
      delete                <- html(IconButton(Icon.Trash, "Delete").danger.small.id("b").ui)
    yield assert(tag(delete, "b").contains("mp-icon-btn-danger"))
  }

  "IconButton submits a form only when asked to" in {
    for
      given AppI18n[Locale] <- initI18n
      plain                 <- html(IconButton(Icon.Close, "Close").id("b").ui)
      send                  <- html(IconButton(Icon.ArrowRight, "Send").primary.submit.id("b").ui)
    yield
      assert(tag(plain, "b").contains(notSubmit) && !tag(send, "b").contains(notSubmit))
      assert(tag(send, "b").contains("mp-icon-btn-primary"))
  }

  "a button has the font of its page also in an embed, where the document's CSS is missing" in {
    assert(FieldTheme.css.contains(".mp-btn{font-family:inherit}"))
  }

  "IconButton always has a name" in {
    for
      given AppI18n[Locale] <- initI18n
      out                   <- html(IconButton(Icon.Close, "Close").small.tooltip.count(120).id("b").ui)
    yield
      assert(tag(out, "b").contains("""aria-label="Close"""") && tag(out, "b").contains("""data-tooltip="Close""""))
      assert(out.contains("99+"))
  }

  "IconButton shows initials in place of an icon" in {
    for
      given AppI18n[Locale] <- initI18n
      out                   <- html(IconButton.avatar("Jana Nováková", "Jana Nováková · Gold").id("b").ui)
    yield
      assert(tag(out, "b").contains("""aria-label="Jana Nováková · Gold""""))
      assert(out.contains("mp-avatar") && out.contains(">JN<"))
  }
end ButtonSpec
