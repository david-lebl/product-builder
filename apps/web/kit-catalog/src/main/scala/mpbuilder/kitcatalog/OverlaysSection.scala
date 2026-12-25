package mpbuilder.kitcatalog

import com.raquo.laminar.api.L.{Button as _, *, given}
import mpbuilder.ui.kit.components.ConfirmDialog.DialogTone
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.{
  ActionMenu,
  Button,
  Checkbox,
  ConfirmDialog,
  Dialog,
  Drawer,
  FormLayout,
  OverlaySize,
  Popover,
  TextField,
  Tone
}
import mpbuilder.ui.kit.form.{Field, FieldIssue, Form, Rule}
import mpbuilder.ui.kit.reactive.*
import zio.*

object OverlaysSection extends CatalogSection:

  val id   = "overlays"
  val icon = Icon.Layers

  def demos(using I18n): Seq[HtmlElement] =
    Seq(sizes, withForm, stacked, drawers, popovers, confirm, menu)

  private def paragraphs(using i18n: I18n, count: Int = 1): Mod[HtmlElement] =
    Seq.fill(count)(p(cls := "mp-dialog-text", child.text <-- i18n.t("overlay-lorem")))

  private def sizes(using i18n: I18n): HtmlElement =
    val open             = VarRef(Option.empty[OverlaySize])
    val close: UIO[Unit] = open.set(None)
    Demo(
      "overlays-dialog",
      """val open = VarRef(false)
        |Dialog("my-dialog", i18n.t("title"), open.signal, open.set(false))
        |  .subtitle(i18n.t("subtitle")).small      // .large .full, default medium
        |  .body(p("…")).footer(Button("Close", open.set(false)).ui).ui""",
      Some(open.signal.map(s => s"open=${s.fold("-")(_.toString)}")),
      Some("overlays-dialog-note")
    )(
      Demo.row(
        OverlaySize.values.toSeq.map(size => Button(size.toString, open.set(Some(size))).ui)
      ),
      OverlaySize.values.toSeq.map { size =>
        Dialog(
          s"catalog-overlays-dialog-${size.toString.toLowerCase}",
          i18n.t("overlay-dialog-title"),
          open.signal.map(_.contains(size)),
          close
        )
          .subtitle(i18n.t("overlay-dialog-subtitle"))
          .size(size)
          .body(paragraphs(using i18n, if size == OverlaySize.Full || size == OverlaySize.Lg then 12 else 2))
          .footer(Button(i18n.t("overlay-close"), close).ui)
          .ui
      }
    )

  private def withForm(using i18n: I18n): HtmlElement =
    val open  = VarRef(false)
    val name  = Field("catalog-overlays-name", "", Rule.required.andThen(Rule.minLength(2)))
    val email = Field("catalog-overlays-email", "", Rule.required.andThen(Rule.email))
    val form  = Form(name, email)
    val saved = VarRef("")
    val save  = form.submit(for n <- name.result; e <- email.result yield (n, e)) { (n, e) =>
      open.set(false) *> saved.set(s"$n <$e>") *>
        CatalogToasts.state.show(i18n.t("overlay-form-saved", Map("name" -> n)), Tone.Success)
    }
    Demo(
      "overlays-form",
      """Dialog("invite", title, open.signal, open.set(false))
        |  .body(FormLayout.grid(1)(TextField(name).mods(autoFocus := true).ui, TextField.email(email).ui))
        |  .footer(Seq(Button("Cancel", close).ui, Button.submit("Invite").primary.loading(form.busy).ui))
        |  .onSubmit(form.submit(command)(invite))   // Enter submits; focus goes to the first invalid field""",
      Some(saved.signal.map(s => s"invited=\"$s\"")),
      Some("overlays-form-note")
    )(
      Demo.row(Button(i18n.t("overlay-form-open"), form.reset *> open.set(true)).icon(Icon.Plus).primary.ui),
      Dialog("catalog-overlays-form", i18n.t("overlay-form-title"), open.signal, open.set(false))
        .subtitle(i18n.t("overlay-form-subtitle"))
        .body(
          FormLayout.grid(1)(
            TextField(name).label(i18n.t("field-name")).required.mods(autoFocus := true).ui,
            TextField.email(email).label(i18n.t("field-email")).required.ui
          )
        )
        .footer(
          Seq(
            Button(i18n.t("dialog-cancel"), open.set(false)).ui,
            Button.submit(i18n.t("overlay-form-submit")).primary.loading(form.busy).ui
          )
        )
        .onSubmit(save)
        .ui
    )

  private def stacked(using i18n: I18n): HtmlElement =
    val first  = VarRef(false)
    val second = VarRef(false)
    val third  = VarRef(false)
    val result = VarRef("")
    Demo(
      "overlays-stacked",
      """// each dialog is its own Dialog; the newest one owns Escape, Tab and the focus
        |Dialog("first", …, first.signal, first.set(false)).footer(Button("Next", second.set(true)).ui)
        |Dialog("second", …, second.signal, second.set(false))   // closing it returns the focus to its opener""",
      Some(
        first.signal.combineWithFn(second.signal, third.signal)((a, b, c) =>
          s"open=${List(a -> 1, b -> 2, c -> 3).filter(_._1).map(_._2).mkString(",")}"
        )
      ),
      Some("overlays-stacked-note")
    )(
      Demo.row(Button(i18n.t("overlay-stack-open"), first.set(true)).ui),
      Dialog("catalog-overlays-first", i18n.t("overlay-stack-first"), first.signal, first.set(false)).small
        .body(paragraphs)
        .footer(
          Seq(
            Button(i18n.t("overlay-close"), first.set(false)).ui,
            Button(i18n.t("overlay-stack-next"), second.set(true)).primary.ui
          )
        )
        .ui,
      Dialog("catalog-overlays-second", i18n.t("overlay-stack-second"), second.signal, second.set(false)).small
        .body(paragraphs)
        .footer(
          Seq(
            Button(i18n.t("overlay-close"), second.set(false)).ui,
            Button(i18n.t("overlay-stack-next"), third.set(true)).primary.ui
          )
        )
        .ui,
      Dialog("catalog-overlays-third", i18n.t("overlay-stack-third"), third.signal, third.set(false)).small
        .body(paragraphs)
        .footer(
          Button(i18n.t("overlay-stack-close-all"), third.set(false) *> second.set(false) *> first.set(false)).danger.ui
        )
        .ui
    )

  private def drawers(using i18n: I18n): HtmlElement =
    val open             = VarRef(Option.empty[Drawer.Side])
    val close: UIO[Unit] = open.set(None)
    Demo(
      "overlays-drawer",
      """Drawer("filters", i18n.t("title"), open.signal, open.set(false)).left   // .right (default) .bottom
        |  .body(…).footer(…).ui""",
      Some(open.signal.map(s => s"open=${s.fold("-")(_.toString)}")),
      None
    )(
      Demo.row(Drawer.Side.values.toSeq.map(side => Button(side.toString, open.set(Some(side))).ui)),
      Drawer.Side.values.toSeq.map { side =>
        Drawer(
          s"catalog-overlays-drawer-${side.toString.toLowerCase}",
          i18n.t("overlay-drawer-title"),
          open.signal.map(_.contains(side)),
          close
        )
          .side(side)
          .subtitle(i18n.t("overlay-dialog-subtitle"))
          .body(paragraphs(using i18n, 8))
          .footer(Button(i18n.t("overlay-close"), close).ui)
          .ui
      }
    )

  private def popovers(using i18n: I18n): HtmlElement =
    val startOpen                                 = VarRef(false)
    val endOpen                                   = VarRef(false)
    val express                                   = VarRef(true)
    def panel(close: UIO[Unit]): Mod[HtmlElement] =
      div(
        cls := "kc-stack",
        Checkbox.of(express, "catalog-overlays-express").label(i18n.t("popover-express")).ui,
        Button(i18n.t("popover-apply"), close).primary.small.ui
      )
    Demo(
      "overlays-popover",
      """Popover("filter", i18n.t("filter"), open.signal, open.set(false))(
        |  Button("Filter", open.update(!_)).icon(Icon.Filter).ui
        |)(content).alignEnd.ui        // alignEnd: opens towards the left""",
      Some(startOpen.signal.combineWithFn(endOpen.signal, express.signal)((a, b, e) => s"open=${a || b}  express=$e")),
      Some("overlays-popover-note")
    )(
      div(
        cls := "kc-row kc-between",
        Popover("catalog-overlays-popover", i18n.t("popover-filter"), startOpen.signal, startOpen.set(false))(
          Button(i18n.t("popover-filter"), startOpen.update(!_)).icon(Icon.Filter).ui
        )(panel(startOpen.set(false))).ui,
        Popover("catalog-overlays-popover-end", i18n.t("popover-filter"), endOpen.signal, endOpen.set(false))(
          Button(i18n.t("popover-filter"), endOpen.update(!_)).icon(Icon.Filter).ui
        )(panel(endOpen.set(false))).alignEnd.ui
      )
    )

  private def confirm(using i18n: I18n): HtmlElement =
    val dialog                                             = ConfirmDialog.Handle("catalog-overlays-confirm")
    val result                                             = VarRef("")
    def open(tone: DialogTone, reason: Boolean): UIO[Unit] =
      dialog.open(
        ConfirmDialog.Config(
          title = i18n.t("dialog-title"),
          message = i18n.t("dialog-message"),
          confirmLabel = i18n.t("dialog-confirm"),
          cancelLabel = i18n.t("dialog-cancel"),
          tone = tone,
          reasonLabel = Option.when(reason)(i18n.t("dialog-reason")),
          reasonRequired = reason,
          onConfirm = text => result.set(s"confirmed ${tone.toString}${text.fold("")(t => s", reason=\"$t\"")}")
        )
      )
    Demo(
      "overlays-confirm",
      """val dialog = ConfirmDialog.Handle()
        |dialog.open(ConfirmDialog.Config(title, message, confirmLabel, cancelLabel, DialogTone.Danger,
        |  reasonLabel = Some(i18n.t("reason")), reasonRequired = true, onConfirm = reason => remove(reason)))
        |// and once, in the view: dialog.render""",
      Some(result.signal.map(r => s"result=\"$r\"")),
      Some("overlays-confirm-note")
    )(
      Demo.row(
        Button(i18n.t("dialog-open-primary"), open(DialogTone.Primary, reason = false)).ui,
        Button(i18n.t("dialog-open-amber"), open(DialogTone.Amber, reason = false)).ui,
        Button(i18n.t("dialog-open-danger"), open(DialogTone.Danger, reason = true)).danger.ui
      ),
      dialog.render
    )

  private def menu(using i18n: I18n): HtmlElement =
    val last                                                                   = VarRef("")
    val handle                                                                 = ActionMenu.Handle()
    def item(key: String, tone: ActionMenu.ItemTone, divider: Boolean = false) =
      ActionMenu.Item(span(child.text <-- i18n.t(key)), () => handle.close *> last.set(key), tone, divider)
    Demo(
      "overlays-menu",
      """val handle = ActionMenu.Handle()
        |handle.render("row-1", span("Actions"), List(
        |  ActionMenu.Item(span("Edit"), () => edit),
        |  ActionMenu.Item(span("Delete"), () => remove, ActionMenu.ItemTone.Danger, dividerBefore = true)))""",
      Some(last.signal.combineWithFn(handle.openKey.signal)((l, open) => s"open=${open.getOrElse("-")}  last=\"$l\"")),
      Some("overlays-menu-note")
    )(
      div(
        cls := "kc-row kc-between",
        handle.render(
          "catalog-menu",
          span(child.text <-- i18n.t("menu-actions")),
          List(
            item("menu-edit", ActionMenu.ItemTone.Default),
            item("menu-approve", ActionMenu.ItemTone.Primary),
            item("menu-hold", ActionMenu.ItemTone.Amber),
            item("menu-delete", ActionMenu.ItemTone.Danger, divider = true)
          )
        )
      )
    )
