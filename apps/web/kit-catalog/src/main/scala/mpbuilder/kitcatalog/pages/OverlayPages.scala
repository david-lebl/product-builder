package mpbuilder.kitcatalog.pages

import kyo.*
import kyo.UI.*
import mpbuilder.kitcatalog.*
import mpbuilder.kitcatalog.Catalog.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Badges.{badge, BadgeTone}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n

/** What opens above the page. */
object OverlayPages:

  val all: Seq[CatalogPage] = Seq(dialog, drawer, menu, popover, toast)

  private val longText =
    "The header and the footer stay in place while the content between them scrolls. ".repeat(4).trim

  // ── Dialog ─────────────────────────────────────────────────────────────────

  private def dialog = CatalogPage(
    "dialog",
    "Dialog",
    Icon.Box,
    "A window above the page. Tab stays inside, Escape closes it, and the focus returns to the button that opened it.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      for
        plain   <- Signal.initRef(false)
        form    <- Signal.initRef(false)
        long    <- Signal.initRef(false)
        name    <- FormField.text("dialog-name", Rule.required)
        search  <- Signal.initRef("")
        confirm <- ConfirmDialog.Handle.make
        result  <- Signal.initRef("–")
      yield
        def ask = confirm.open(
          ConfirmDialog.Config(
            title = "Delete the design?",
            message = "This cannot be undone.",
            confirmLabel = "Delete",
            cancelLabel = "Keep it",
            tone = ButtonTone.Danger,
            reasonLabel = Some("Reason"),
            reasonRequired = true,
            reasonErrorText = "Say why",
            onConfirm = reason => result.set(s"deleted: ${reason.getOrElse("–")}")
          )
        )
        UI.fragment(
          block("Kinds")(
            div.cssClass("kit-row")(
              Button("Text").id("open-plain").onClick(plain.set(true)).ui,
              Button("With a form").id("open-form").onClick(form.set(true)).ui,
              Button("Long and wide").id("open-long").onClick(long.set(true)).ui,
              Button("Question with a reason").id("open-confirm").danger.onClick(ask).ui
            ),
            div.id("dialog-result")(result),
            UI.when(plain)(
              Dialog("dialog-plain", "Delivery times", plain.set(false))(
                p("We print on working days. An order paid before noon leaves the next day.").cssClass("mp-dialog-text")
              ).subtitle("Valid until the end of the year")
                .icon(Icon.Truck)
                .tags(badge("New", BadgeTone.Brand))
                .footer(
                  Button("Back").onClick(plain.set(false)).ui,
                  Button("Agree").id("dialog-agree").primary.onClick(result.set("agreed").andThen(plain.set(false))).ui
                )
                .ui
            ),
            UI.when(form)(
              Dialog("dialog-form", i18n.t("section-contact"), form.set(false))(
                SearchField(FieldPort.over("dialog-search", search), i18n.t("search")).ui,
                TextField(name, i18n.t("name")).required.autoFocus.ui,
                Button("Ask a question").id("dialog-nested").small.onClick(ask).ui
              ).keepOnOutsideClick.ui
            ),
            UI.when(long)(
              Dialog("dialog-long", "Terms", long.set(false))(
                (1 to 14).map(n => p(s"$n. $longText").cssClass("mp-dialog-text"))*
              ).large.footer(Button("Close").primary.onClick(long.set(false)).ui).ui
            ),
            confirm.render
          ),
          block("Code")(
            snippet(
              """UI.when(state.termsOpen)(
                |  Dialog("terms", t("terms"), state.termsOpen.set(false))(text)
                |    .footer(Button(t("agree")).primary.onClick(state.agree).ui)
                |    .ui
                |)
                |
                |// a question: one handle per page, rendered once
                |confirm.open(ConfirmDialog.Config(title, message, "Delete", "Keep it", ButtonTone.Danger, onConfirm = …))""".stripMargin
            )
          )
        )
  )

  // ── Drawer ─────────────────────────────────────────────────────────────────

  private def drawer = CatalogPage(
    "drawer",
    "Drawer",
    Icon.Cart,
    "A dialog at the edge for longer content that belongs to the page. On phones it is a sheet from the bottom.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      for open <- Signal.initRef(false)
      yield UI.fragment(
        block("States")(
          div.cssClass("kit-row")(Button(i18n.t("cart")).id("open-drawer").onClick(open.set(true)).ui),
          UI.when(open)(
            Drawer("drawer-main", i18n.t("cart"), open.set(false))(
              (1 to 6).map(n => Alert(s"Business cards $n").neutral.icon(Icon.Package).line("250 pcs · 1 290 Kč").ui)*
            ).icon(Icon.Cart)
              .footer(Button("Go to checkout").primary.large.fullWidth.onClick(open.set(false)).ui)
              .ui
          )
        ),
        block("Code")(
          snippet(
            """UI.when(state.cartOpen)(
              |  Drawer("cart", t("cart"), state.cartOpen.set(false))(lines).icon(Icon.Cart).footer(total, checkout).ui
              |)""".stripMargin
          )
        )
      )
  )

  // ── Menu ───────────────────────────────────────────────────────────────────

  private def menu = CatalogPage(
    "action-menu",
    "Action menu",
    Icon.Menu,
    "Less used actions behind one button. Arrow keys, Home and End move, Escape and Tab close.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      for
        handle  <- ActionMenu.Handle.make
        result  <- Signal.initRef("–")
        confirm <- ConfirmDialog.Handle.make
        count   <- AtomicInt.init(0)
      yield
        def run(name: String) = count.incrementAndGet.map(n => result.set(s"$name $n×"))
        val items             = List(
          ActionMenu.Item(Icons.labeled(Icon.Pencil, span("Edit"), 15), () => run("edited"), Tone.Brand),
          ActionMenu.Item(Icons.labeled(Icon.Copy, span("Duplicate"), 15), () => run("copied")),
          ActionMenu.Item(Icons.labeled(Icon.Pause, span("Pause"), 15), () => run("paused"), Tone.Warning),
          ActionMenu.Item(
            Icons.labeled(Icon.Trash, span("Delete…"), 15),
            () =>
              confirm.open(ConfirmDialog.Config("Delete?", "Really?", "Delete", "No", onConfirm = _ => run("deleted"))),
            Tone.Danger,
            dividerBefore = true
          )
        )
        UI.fragment(
          block("States")(
            div.cssClass("kit-row")(handle.render("demo", "Actions", items)),
            div.id("menu-result")(result),
            confirm.render
          ),
          block("Code")(
            snippet(
              """menu <- ActionMenu.Handle.make          // one per page, `key` tells the menus apart
                |
                |menu.render("order", t("actions"), List(
                |  ActionMenu.Item(span(t("edit")), () => edit),
                |  ActionMenu.Item(span(t("cancel")), () => cancel, Tone.Danger, dividerBefore = true)
                |))""".stripMargin
            )
          )
        )
  )

  // ── Popover ────────────────────────────────────────────────────────────────

  private def popover = CatalogPage(
    "popover",
    "Popover",
    Icon.Message,
    "A small panel at a control, for a few settings or details. A click anywhere else closes it.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      for
        open  <- Signal.initRef(false)
        width <- FormField.text("popover-width", Rule.text)
      yield UI.fragment(
        block("States")(
          div.cssClass("kit-row")(
            Popover.anchor(
              Button("Size").id("open-popover").icon(Icon.Ruler).expanded(open).onClick(open.set(true)).ui,
              UI.when(open)(
                Popover("popover-size", "Size", open.set(false))(
                  TextField(width, i18n.t("width")).ui,
                  Button("Done").small.primary.onClick(open.set(false)).ui
                )
              )
            )
          )
        ),
        block("Code")(
          snippet(
            """Popover.anchor(
              |  Button(t("size")).expanded(open).onClick(open.set(true)).ui,
              |  UI.when(open)(Popover("size-popover", t("size"), open.set(false))(fields))
              |)""".stripMargin
          )
        )
      )
  )

  // ── Toasts ─────────────────────────────────────────────────────────────────

  private def toast = CatalogPage(
    "toasts",
    "Toasts",
    Icon.Inbox,
    "Short results of actions that go away on their own. At most three show at once; errors stay longer.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      for
        toasts <- Toasts.init()
        count  <- AtomicInt.init(0)
        undone <- Signal.initRef("–")
      yield UI.fragment(
        block("Kinds")(
          div.cssClass("kit-row")(
            Button("Success")
              .id("toast-success")
              .onClick(count.incrementAndGet.map(n => toasts.success(s"Saved ($n)")))
              .ui,
            Button("Same again").id("toast-same").onClick(toasts.success("Link copied")).ui,
            Button("Warning").id("toast-warning").onClick(toasts.show("The price has changed", Tone.Warning)).ui,
            Button("Error").id("toast-error").onClick(toasts.error("The order could not be sent")).ui,
            Button("With undo")
              .id("toast-undo")
              .onClick(
                toasts.show("Line removed", Tone.Brand, Some(Toast.Action("Undo", () => undone.set("undone"))))
              )
              .ui
          ),
          div.id("toast-result")(undone),
          toasts.render
        ),
        block("Code")(
          snippet(
            """toasts <- Toasts.init()      // one per app
              |toasts.render               // once, at the end of the page
              |
              |toasts.success(t("saved"))
              |toasts.error(reason)
              |toasts.show(t("removed"), action = Some(Toast.Action(t("undo"), () => restore)))""".stripMargin
          )
        )
      )
  )
end OverlayPages
