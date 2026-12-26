package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}

/** `Md` for forms and questions, `Lg` for tables, `Xl` for previews. On phones all are as wide as the screen. */
enum DialogSize derives CanEqual:
  case Md, Lg, Xl

/** A window above the page. The page behind it waits: Tab stays inside, and the page does not scroll.
  *
  * {{{
  * UI.when(state.termsOpen)(
  *   Dialog("terms", t("terms"), state.termsOpen.set(false))(text)
  *     .footer(Button(t("agree")).primary.onClick(state.agree).ui)
  *     .ui
  * )
  * }}}
  *
  * It is open while it is rendered; `onClose` must stop that. The close button, Escape and a click next to the dialog
  * call it. The header and the footer stay in place while the content scrolls. When it closes, the control that opened it
  * gets the focus back.
  *
  * The focus starts at the dialog itself, so that screen readers read the title; a field with `autoFocus` gets it
  * instead.
  */
final case class Dialog private (
    id: String,
    title: Prop[String],
    close: Unit < Async,
    content: Seq[UI],
    subtitleText: Option[Prop[String]],
    titleIcon: Option[Icon],
    titleTags: Seq[UI],
    footerParts: Seq[UI],
    dialogSize: DialogSize,
    closesOutside: Boolean,
    isDrawer: Boolean
):
  /** A line below the title. */
  def subtitle(text: Prop[String]): Dialog = copy(subtitleText = Some(text))

  def icon(value: Icon): Dialog = copy(titleIcon = Some(value))

  /** Badges next to the title. */
  def tags(badges: UI*): Dialog = copy(titleTags = badges)

  /** Buttons that stay visible at the bottom, the main one last. A `submit` button belongs into the form instead. */
  def footer(buttons: UI*): Dialog = copy(footerParts = buttons)

  def size(value: DialogSize): Dialog = copy(dialogSize = value)
  def large: Dialog                   = size(DialogSize.Lg)
  def extraLarge: Dialog              = size(DialogSize.Xl)

  /** Keeps it open on a click next to it, for forms where typed text would be lost. */
  def keepOnOutsideClick: Dialog = copy(closesOutside = false)

  def ui(using i18n: AppI18n[?]): UI =
    KitDom.keepOverlays()
    val titleId  = s"$id-title"
    val backdrop = div.cssClass(if isDrawer then "mp-overlay mp-overlay-end" else "mp-overlay")
    val classes  = if isDrawer then "mp-dialog mp-drawer" else s"mp-dialog mp-dialog-${dialogSize.toString.toLowerCase}"
    val panel    = div
      .id(id)
      .cssClass(classes)
      .role("dialog")
      .aria("modal", "true")
      .aria("labelledby", titleId)
      .tabIndex(-1)
      .data("mp-overlay", "modal")
    val described = if subtitleText.isDefined then panel.aria("describedby", s"$id-subtitle") else panel
    (if closesOutside then backdrop.onClickSelf(close) else backdrop) (
      described(
        if isDrawer then div.cssClass("mp-drawer-grabber").aria("hidden", "true") else UI.empty,
        div.cssClass("mp-dialog-head")(
          div.cssClass("mp-dialog-titles")(
            div.cssClass("mp-dialog-title-row")(
              titleIcon.fold(UI.empty)(i => span.cssClass("mp-dialog-icon")(Icons(i, 20))),
              h2(title.asSignal).id(titleId).cssClass("mp-dialog-title"),
              UI.fragment(titleTags*)
            ),
            subtitleText.fold(UI.empty)(text => p(text.asSignal).id(s"$id-subtitle").cssClass("mp-dialog-subtitle"))
          ),
          IconButton(Icon.Close, i18n.locale.map(KitLabels.of(_).close)).small
            .data("mp-dismiss", "true")
            .onClick(close)
            .ui
        ),
        div.cssClass("mp-dialog-body")(UI.fragment(content*)),
        if footerParts.isEmpty then UI.empty else div.cssClass("mp-dialog-foot")(UI.fragment(footerParts*))
      )
    )
end Dialog

object Dialog:

  /** `id` must be unique on the page. */
  def apply(id: String, title: Prop[String], onClose: => Unit < Async)(content: UI*): Dialog =
    make(id, title, onClose, content, drawer = false)

  private[components] def make(
      id: String,
      title: Prop[String],
      onClose: => Unit < Async,
      content: Seq[UI],
      drawer: Boolean
  ): Dialog =
    new Dialog(
      id,
      title,
      Sync.defer(onClose),
      content,
      subtitleText = None,
      titleIcon = None,
      titleTags = Nil,
      footerParts = Nil,
      dialogSize = DialogSize.Md,
      closesOutside = true,
      isDrawer = drawer
    )

/** A [[Dialog]] at the right edge, over the full height; on phones a sheet from the bottom. For content that belongs to
  * the page and may be long, like a cart. The parts of its footer are below each other.
  */
object Drawer:
  def apply(id: String, title: Prop[String], onClose: => Unit < Async)(content: UI*): Dialog =
    Dialog.make(id, title, onClose, content, drawer = true)
