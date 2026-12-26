package mpbuilder.kitcatalog.pages

import scala.concurrent.duration.DurationInt

import cats.effect.IO
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.kitcatalog.*
import mpbuilder.kitcatalog.Catalog.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.{AppI18n, Locale}
import mpbuilder.ui.kit.state.Ref
import mpbuilder.ui.kit.task.Run

/** What opens above the page; also the pages `scripts/kit-browser-check.scala` tests focus and placement on. */
object OverlayPages:

  /** A button that opens something, and the thing. */
  private def opener(id: String, label: Live[String])(overlay: Ref[Boolean] => UI): UI =
    val open = Ref.make(false)
    UI.fragment(Button(label)(idAttr := id, onClick.run(open.set(true))), overlay(open))

  // ── Dialog ─────────────────────────────────────────────────────────────────

  private val dialog = CatalogPage(
    "dialog",
    "Dialog",
    Icon.Layers,
    "A window above the page. Tab stays inside, Escape and a click on the backdrop close it, the focus returns to what opened it.",
    dialogContent(using _)
  )

  private def dialogContent(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    UI.fragment(
      block("With a form", "Enter submits. While it is saving, the dialog cannot be closed.")(row(formDialog)),
      block("Sizes")(
        row(
          OverlaySize.values.toSeq.map { size =>
            opener(s"dlg-$size", size.toString) { open =>
              Dialog(s"dlg-size-$size", s"Size $size", open)(
                _.size     := size,
                _.icon     := Icon.Layers,
                _.subtitle := "The body scrolls, header and footer stay.",
                _.body((1 to 30).map(n => p(s"Line $n"))),
                _.footer(Button(t("close"))(_.primary, onClick.run(open.set(false))))
              )
            }
          }*
        )
      ),
      block("One above another", "Escape closes them one by one.")(row(nestedDialogs)),
      block("Asking before an action", "The focus starts on Cancel when the action destroys something.")(confirmations),
      block("Code")(
        snippet(
          """Dialog("contact", t("contact"), open)(              // open: Ref[Boolean]
            |  _.body(TextField(name, t("name"))(_.required)),   // built at each opening; the fields live outside
            |  _.footer(
            |    Button(t("cancel"))(onClick.run(open.set(false))),
            |    Button(t("save"))(_.primary, _.submit, _.busy <-- form.busy)
            |  ),
            |  _.onSubmit(save),                                 // Enter in a field or the submit button
            |  _.dismissible <-- form.busy.map(!_)
            |)
            |// An open state derived from something else:
            |Dialog("contact", t("contact"), edited.map(_.isDefined), stopEditing)(…)
            |
            |val dialog = ConfirmDialog.Handle.make              // in the state; dialog.render once in the page
            |dialog.open(ConfirmDialog.Config(title, message, confirmLabel, cancelLabel, ButtonTone.Danger, onConfirm = _ => delete))""".stripMargin
        )
      )
    )
  end dialogContent

  private def formDialog(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val name  = FormField.text("dlg-name", Rule.required)
    val email = FormField.text("dlg-email", Rule.email)
    val form  = Form(name, email)
    val saved = Ref.make(0)
    UI.fragment(
      opener("dlg-open", t("contact-edit")) { open =>
        val save = form.submit(name.valid)(_ => IO.sleep(1.second) *> saved.update(_ + 1) *> open.set(false))
        Dialog("dlg-form", t("contact-edit"), open)(
          _.body(
            TextField(name, t("name"))(_.required),
            TextField(email, t("email"))(_.email, _.required, _.clearable)
          ),
          _.footer(
            Button(t("cancel"))(idAttr := "dlg-cancel", _.disabled <-- form.busy, onClick.run(open.set(false))),
            Button(t("save"))(_.primary, _.submit, _.busy <-- form.busy, idAttr := "dlg-save")
          ),
          _.onSubmit(save),
          _.dismissible <-- form.busy.map(!_)
        )
      },
      span(idAttr := "dlg-saved", child.text <-- saved.signal.map(n => s"Saved $n×"))
    )
  end formDialog

  private def nestedDialogs(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    opener("nest-open", "First") { open =>
      Dialog("nest-1", "First", open)(
        _.body(
          p("The menu is not cut off by the dialog."),
          row(
            opener("nest-open-2", "Second")(second =>
              Dialog("nest-2", "Second", second)(_.small, _.body(p("Escape comes back.")))
            ),
            Menu(t("more"))(_.button(idAttr := "nest-menu"), items)
          )
        )
      )
    }

  private def confirmations(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val dialog                                 = Run.now(ConfirmDialog.Handle.make)
    val answer                                 = Ref.make("")
    def ask(tone: ButtonTone, reason: Boolean) = dialog.open(
      ConfirmDialog.Config(
        title = t("delete-title"),
        message = t("delete-text"),
        confirmLabel = t("delete"),
        cancelLabel = t("cancel"),
        tone = tone,
        reasonLabel = Option.when(reason)(t("delete-reason")),
        reasonRequired = reason,
        onConfirm = why => answer.set(why.fold("Confirmed")(r => s"Confirmed: $r"))
      )
    )
    UI.fragment(
      row(
        Button("Destructive")(
          _.danger,
          idAttr := "confirm-danger",
          onClick.run(ask(ButtonTone.Danger, reason = false))
        ),
        Button("Other")(idAttr         := "confirm-other", onClick.run(ask(ButtonTone.Primary, reason = false))),
        Button("With a reason")(idAttr := "confirm-with", onClick.run(ask(ButtonTone.Danger, reason = true))),
        span(idAttr                    := "confirm-answer", child.text <-- answer.signal)
      ),
      dialog.render
    )
  end confirmations

  // ── Drawer ─────────────────────────────────────────────────────────────────

  private val drawer = CatalogPage(
    "drawer",
    "Drawer",
    Icon.Sliders,
    "A dialog at an edge of the window: a cart, filters, a preview. It has the options of a dialog.",
    drawerContent(using _)
  )

  private def drawerContent(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    def sample(id: String, name: String, option: Drawer.Options => Drawer.Options): UI =
      opener(id, name) { open =>
        Drawer(s"$id-panel", t("cart"), open)(
          option,
          _.icon := Icon.Cart,
          _.actions(Button(t("reset"))(_.ghost, _.small)),
          _.body((1 to 4).map(n => div(cls := "mp-card", s"Item $n"))),
          _.footer(Button(t("save"))(_.primary, _.large, _.fullWidth, onClick.run(open.set(false))))
        )
      }
    UI.fragment(
      block("Edges and sizes", "Right by default. bottomOnPhone comes from the bottom on narrow windows.")(
        row(
          sample("drw-right", "Right", identity),
          sample("drw-phone", "Right, bottom on phone", _.bottomOnPhone),
          sample("drw-left", "Left, small", _.left.small),
          sample("drw-bottom", "Bottom", _.bottom),
          sample("drw-large", "Large", _.large)
        )
      ),
      block("Code")(
        snippet(
          """Drawer("cart", t("cart"), state.cartOpen)(
            |  _.icon := Icon.Cart,
            |  _.bottomOnPhone,
            |  _.actions(Button(t("clear"))(_.ghost, _.small, onClick.run(clear))),   // before the close button
            |  _.body(lines),
            |  _.footer(total, Button(t("checkout"))(_.primary, _.fullWidth))
            |)""".stripMargin
        )
      )
    )
  end drawerContent

  // ── Menu and popover ───────────────────────────────────────────────────────

  private val menu = CatalogPage(
    "menu",
    "Menu & popover",
    Icon.Menu,
    "What opens next to a button. The page stays usable; Escape and a click outside close it.",
    menuContent(using _)
  )

  private def items(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    UI.fragment(
      MenuItem(t("edit"))(_.icon := Icon.Pencil),
      MenuItem(t("copy"))(_.icon := Icon.Copy, _.disabled := true),
      MenuItem(t("orders"))(_.icon := Icon.Package, _.href := "#/button"),
      MenuDivider,
      MenuItem(t("delete"))(_.icon := Icon.Trash, _.danger)
    )

  private def menuContent(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val chosen            = Ref.make("")
    def choose(s: String) = onClick.run(chosen.set(s))
    UI.fragment(
      block("Menu", "Arrow keys, Home, End and first letters move; Enter and Space choose; Tab closes.")(
        row(
          Menu(t("more"))(
            _.button(idAttr := "menu-btn"),
            MenuItem(t("edit"))(_.icon := Icon.Pencil, idAttr := "menu-edit", choose("Edit")),
            MenuItem(t("copy"))(_.icon := Icon.Copy, _.disabled := true, choose("Copy")),
            MenuItem(t("orders"))(_.icon := Icon.Package, _.href := "#/button"),
            MenuDivider,
            MenuItem(t("delete"))(_.icon := Icon.Trash, _.danger, idAttr := "menu-delete", choose("Delete"))
          ),
          Button("Next")(idAttr := "menu-next"),
          Menu(t("more"))(_.button(_.ghost, _.icon := Icon.User), items),
          Menu(t("more"))(_.trigger(IconButton(Icon.More, t("more"))(_.outlined)), items),
          span(idAttr := "menu-chosen", child.text <-- chosen.signal)
        )
      ),
      block("Popover")(row(filter)),
      block("At an edge", "It opens to the side where it is seen whole.")(
        div(
          cls            := "kit-row",
          justifyContent := "space-between",
          Menu(t("more"))(_.button(idAttr := "edge-left"), _.alignEnd, items),
          Menu(t("more"))(_.button(idAttr := "edge-middle"), items),
          Menu(t("more"))(_.button(idAttr := "edge-right"), items)
        )
      ),
      block("Code")(
        snippet(
          """Menu(t("actions"))(
            |  MenuItem(t("edit"))(_.icon := Icon.Pencil, onClick.run(edit)),
            |  MenuItem(t("orders"))(_.href := "#/orders"),
            |  MenuDivider,
            |  MenuItem(t("delete"))(_.danger, _.disabled <-- busy, onClick.run(delete))
            |)
            |Menu(t("more"))(_.trigger(IconButton(Icon.More, t("more"))(_.small)), _.alignEnd, MenuItem(…)(…))
            |
            |Popover("filter", t("filter"), open)(Button(t("filter"))(_.icon := Icon.Filter))(   // a click opens it
            |  _.body(filterForm),
            |  _.alignEnd
            |)""".stripMargin
        )
      )
    )
  end menuContent

  private def filter(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val open  = Ref.make(false)
    val email = FormField.text("pop-email", Rule.text)
    UI.fragment(
      Popover("pop", t("filter"), open)(Button(t("filter"))(_.icon := Icon.Filter, idAttr := "pop-btn"))(
        _.body(
          TextField(email, t("email"))(_.compact),
          Button(t("save"))(_.primary, _.small, onClick.run(open.set(false)))
        )
      )
    )

  val all: Seq[CatalogPage] = Seq(dialog, drawer, menu)
end OverlayPages
