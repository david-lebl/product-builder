package mpbuilder.kitcatalog.pages

import scala.concurrent.duration.DurationInt

import cats.effect.IO
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.kitcatalog.*
import mpbuilder.kitcatalog.Catalog.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.i18n.{AppI18n, Locale}
import mpbuilder.ui.kit.state.Ref

object ButtonPage:

  val page: CatalogPage = CatalogPage(
    "button",
    "Button",
    Icon.Zap,
    "One primary button per page or dialog. Only a submit button submits the form around it.",
    content(using _)
  )

  private def content(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val clicks = Ref.make(0)
    val saving = Ref.make(false)
    val isGrid = Ref.make(true)
    val save   = clicks.update(_ + 1) *> saving.set(true) *> IO.sleep(1.second) *> saving.set(false)

    UI.fragment(
      block("Tones")(
        row(ButtonTone.values.toSeq.map(tone => Button(tone.toString)(_.tone := tone))*),
        row(ButtonTone.values.toSeq.map(tone => Button(tone.toString)(_.tone := tone, _.disabled := true))*)
      ),
      block("Sizes, icons and count")(
        row(
          Button("Extra small")(_.extraSmall, _.icon := Icon.Plus),
          Button("Small")(_.small, _.icon := Icon.Plus),
          Button("Medium")(_.icon := Icon.Plus),
          Button("Large")(_.large, _.icon := Icon.Plus),
          Button(t("cart"))(_.primary, _.icon := Icon.Cart, _.count := 3),
          Button(t("more"))(_.iconEnd := Icon.ChevronDown, _.expanded := false)
        ),
        stage(Button(t("save"))(_.primary, _.large, _.fullWidth))
      ),
      block("On a coloured background and in navigation")(
        div(
          cls             := "kit-row",
          padding         := "16px",
          borderRadius    := "12px",
          backgroundColor := "#4F46E5",
          Button(t("save"))(_.primary, _.onColor, _.icon := Icon.Palette),
          Button(t("more"))(_.onColor)
        ),
        stage(
          Button(t("cart"))(_.ghost, _.fullWidth, _.alignStart, _.icon := Icon.Cart, _.current := true),
          Button(t("more"))(_.ghost, _.fullWidth, _.alignStart, _.icon := Icon.Grid)
        )
      ),
      block("Busy and pressed", "A busy button ignores clicks and keeps the keyboard focus.")(
        row(
          Button(saving.signal.flatMapSwitch(on => t(if on then "saving" else "save")))(
            _.primary,
            _.icon := Icon.Check,
            _.busy <-- saving.signal,
            idAttr := "btn-save",
            onClick.run(save)
          ),
          span(idAttr := "btn-clicks", child.text <-- clicks.signal.map(n => s"$n clicks")),
          ButtonGroup(t("view"))(
            Button(t("view-grid"))(
              _.icon := Icon.Grid,
              _.pressed <-- isGrid.signal,
              onClick.run(isGrid.set(true))
            ),
            Button(t("view-list"))(
              _.icon := Icon.Menu,
              _.pressed <-- isGrid.signal.map(!_),
              onClick.run(isGrid.set(false))
            )
          )
        )
      ),
      block("Link", "It looks like a button but goes to a page. A disabled one has no address.")(
        row(
          Button(t("more"))(_.href := "#/button", _.iconEnd := Icon.ArrowRight, idAttr := "btn-link"),
          Button(t("more"))(_.href := "#/button", _.disabled := true, idAttr           := "btn-link-off")
        )
      ),
      block("Icon button", "It has no visible text, so its label is required.")(
        row(
          IconButton(Icon.Refresh, t("reset"))(_.tooltip),
          IconButton(Icon.Cart, t("cart"))(_.outlined, _.count := 3),
          IconButton(Icon.Star, t("favourite"))(_.pressed := true),
          IconButton(Icon.ArrowRight, t("save"))(_.primary),
          IconButton(Icon.Trash, t("delete"))(_.small, _.danger),
          IconButton(Icon.Trash, t("delete"))(_.small, _.disabled := true)
        )
      ),
      block("Code")(
        snippet(
          """Button(t("save"))(_.primary, _.submit, _.busy <-- form.busy)   // submits the form around it
            |Button(t("add"))(_.small, _.icon := Icon.Plus, onClick.run(add))
            |Button(t("orders"))(_.ghost, _.href := "#/orders")             // a link that looks like a button
            |IconButton(Icon.Trash, t("delete"))(_.small, _.danger, onClick.run(remove))
            |
            |ButtonGroup(t("view"))(
            |  Button(t("grid"))(_.pressed <-- isGrid, onClick.run(showGrid)),
            |  Button(t("list"))(_.pressed <-- isGrid.map(!_), onClick.run(showList))
            |)""".stripMargin
        )
      )
    )
end ButtonPage
