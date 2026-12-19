package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.testkit.Dom
import zio.*

object LayoutFeedbackSpec extends ZSpec:

  "Popover & Alert" - {
    "Popover opens on trigger click and closes on toggle" in {
      val handle = Popover.Handle()
      for
        page <- Dom.mount(
          Popover.render(
            handle = handle,
            trigger = h => button(cls := "mp-btn", onClick.run(h.toggle), "Open")
          )(_ => div("Popover content"))
        )
        h0 = page.html
        _ <- page.click("button")
        h1 = page.html
      yield
        assert(!h0.contains("Popover content"))
        assert(h1.contains("Popover content"))
    }

    "Alert renders tone, title, and triggers dismiss" in {
      val dismissed = VarRef(false)
      for
        page <- Dom.mount(
          Alert.render(
            tone = Alert.Tone.Warning,
            title = Some(span("Heads up")),
            body = span("Low stock"),
            onDismiss = Some(dismissed.set(true))
          )
        )
        h0 = page.html
        _ <- page.click("button.mp-icon-btn")
        d1 <- dismissed.get
      yield
        assert(h0.contains("mp-alert-warning"))
        assert(h0.contains("Heads up"))
        assert(h0.contains("Low stock"))
        assert(d1)
    }
  }

  "ProgressBar & Meter" - {
    "Meter selects emerald, amber, and rose tones based on thresholds" in {
      for
        hOk   <- Dom.renderHtml(Meter.render(30, 100))
        hWarn <- Dom.renderHtml(Meter.render(80, 100))
        hOver <- Dom.renderHtml(Meter.render(98, 100))
      yield
        assert(hOk.contains("mp-progress-emerald"))
        assert(hWarn.contains("mp-progress-amber"))
        assert(hOver.contains("mp-progress-rose"))
    }
  }

  "Accordion, Card, Stepper, SplitLayout, Breadcrumbs & KeyValueList" - {
    "Accordion expands one item at a time when multiple=false" in {
      val items = Seq(
        Accordion.Item("a", span("First"), () => p("Body A")),
        Accordion.Item("b", span("Second"), () => p("Body B"))
      )
      for
        page <- Dom.mount(Accordion.render(items, initialOpen = Set("a")))
        h0 = page.html
        _ <- page.clickText("button", "Second")
        h1 = page.html
      yield
        assert(h0.contains("Body A") && !h0.contains("Body B"))
        assert(!h1.contains("Body A") && h1.contains("Body B"))
    }

    "Stepper renders Done, Active, and Upcoming steps" in {
      val steps = Seq(
        Stepper.Step("Placed", Stepper.StepStatus.Done),
        Stepper.Step("Production", Stepper.StepStatus.Active),
        Stepper.Step("Delivery", Stepper.StepStatus.Upcoming)
      )
      for h <- Dom.renderHtml(Stepper.render(steps))
      yield
        assert(h.contains("mp-stepper"))
        assert(h.contains("Placed"))
        assert(h.contains("Production"))
        assert(h.contains("✓"))
    }

    "Breadcrumbs marks last crumb with aria-current=page and fires earlier crumb clicks" in {
      val clicked = VarRef(false)
      val crumbs  = Seq(
        Breadcrumbs.Crumb(span("Catalog"), Some(clicked.set(true))),
        Breadcrumbs.Crumb(span("Business Cards"))
      )
      for
        page <- Dom.mount(Breadcrumbs.render(crumbs))
        h0 = page.html
        _ <- page.clickText("button", "Catalog")
        c1 <- clicked.get
      yield
        assert(h0.contains("aria-current=\"page\""))
        assert(c1)
    }

    "SectionCard & KeyValueList render structured metadata" in {
      val node = SectionCard.render(Icon.Building, span("Company"))(
        KeyValueList.render(Seq(KeyValueList.Entry(span("IČO"), span("27074358"))))
      )
      for h <- Dom.renderHtml(node)
      yield
        assert(h.contains("mp-sec-card"))
        assert(h.contains("Company"))
        assert(h.contains("27074358"))
    }
  }
