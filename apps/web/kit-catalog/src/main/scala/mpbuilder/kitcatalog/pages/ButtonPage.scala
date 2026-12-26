package mpbuilder.kitcatalog.pages

import kyo.*
import kyo.UI.*
import mpbuilder.kitcatalog.*
import mpbuilder.kitcatalog.Catalog.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.AppI18n

object ButtonPage:

  val page: CatalogPage = CatalogPage(
    "button",
    "Button",
    Icon.Zap,
    "One primary button per page or dialog. Only a submit button submits the form around it.",
    content
  )

  private def content(env: CatalogEnv): UI < Async =
    given i18n: AppI18n[Locale] = env.i18n
    def t(key: String)          = i18n.t(key)
    for
      clicks <- Signal.initRef(0)
      saving <- Signal.initRef(false)
      grid2  <- Signal.initRef(true)
    yield
      val save = saving.set(true).andThen(env.loaders.spawn(Async.sleep(1.second).andThen(saving.set(false))))
      UI.fragment(
        block("Tones")(
          div.cssClass("kit-row")(
            UI.fragment(ButtonTone.values.toSeq.map(tone => Button(tone.toString).tone(tone).ui)*)
          ),
          div.cssClass("kit-row")(
            UI.fragment(ButtonTone.values.toSeq.map(tone => Button(tone.toString).tone(tone).disabled(true).ui)*)
          )
        ),
        block("Sizes, icons and count")(
          div.cssClass("kit-row")(
            Button("Extra small").extraSmall.icon(Icon.Plus).ui,
            Button("Small").small.icon(Icon.Plus).ui,
            Button("Medium").icon(Icon.Plus).ui,
            Button("Large").large.icon(Icon.Plus).ui,
            Button(t("cart")).primary.icon(Icon.Cart).count(3).ui,
            Button(t("more")).iconEnd(Icon.ChevronDown).expanded(false).ui
          ),
          div.cssClass("kit-stage")(Button(t("save")).primary.large.fullWidth.ui)
        ),
        block("On a coloured background and in navigation")(
          div
            .cssClass("kit-row")
            .style(_.padding(16.px).rounded(12.px).bg(kyo.Style.Color.rgba(79, 70, 229, 1.0)))(
              Button(t("save")).primary.onColor.icon(Icon.Palette).ui,
              Button(t("more")).onColor.ui
            ),
          div.cssClass("kit-stage")(
            Button(t("cart")).ghost.fullWidth.alignStart.icon(Icon.Cart).current(true).ui,
            Button(t("more")).ghost.fullWidth.alignStart.icon(Icon.Grid).ui
          )
        ),
        block("Busy and pressed", "A busy button ignores clicks and keeps the keyboard focus.")(
          div.cssClass("kit-row")(
            Button(saving.switchMap(on => t(if on then "saving" else "save"))).primary
              .icon(Icon.Check)
              .id("btn-save")
              .busy(saving)
              .onClick(clicks.updateAndGet(_ + 1).andThen(save))
              .ui,
            span(clicks.map(n => s"$n clicks")).id("btn-clicks"),
            ButtonGroup(t("view"))(
              Button(t("view-grid")).icon(Icon.Grid).pressed(grid2).onClick(grid2.set(true)).ui,
              Button(t("view-list")).icon(Icon.Menu).pressed(grid2.map(!_)).onClick(grid2.set(false)).ui
            )
          )
        ),
        block("Icon button", "It has no visible text, so its label is required.")(
          div.cssClass("kit-row")(
            IconButton(Icon.Refresh, t("reset")).tooltip.ui,
            IconButton(Icon.Cart, t("cart")).outlined.count(3).ui,
            IconButton(Icon.Star, t("favourite")).pressed(true).ui,
            IconButton(Icon.ArrowRight, t("save")).primary.ui,
            IconButton.avatar("Jana Nováková", "Jana Nováková").tooltip.ui,
            IconButton(Icon.Trash, t("delete")).small.ui,
            IconButton(Icon.Trash, t("delete")).small.disabled(true).ui
          )
        ),
        block("Code")(
          snippet(
            """Button(t("save")).primary.submit.busy(form.busy).ui        // submits the form around it
              |Button(t("add")).icon(Icon.Plus).small.onClick(add).ui
              |Button(t("orders")).ghost.href("#/orders").ui               // a link that looks like a button
              |IconButton(Icon.Trash, t("delete")).small.onClick(remove).ui
              |
              |ButtonGroup(t("view"))(
              |  Button(t("grid")).pressed(isGrid).onClick(showGrid).ui,
              |  Button(t("list")).pressed(isGrid.map(!_)).onClick(showList).ui
              |)""".stripMargin
          )
        )
      )
end ButtonPage
