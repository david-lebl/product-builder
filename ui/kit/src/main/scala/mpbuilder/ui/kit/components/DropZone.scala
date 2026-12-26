package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dom.KitDom

/** An area to drop files on, or to click for the file dialog. This is only what the user sees: the browser code of the
  * host finds it by `data-mp-dropzone`, handles the files and passes them on, e.g. through a [[DropZoneRegistry]]. It
  * sets the class `mp-dropzone-active` while a file is dragged over it.
  *
  * {{{
  * DropZone("line-1", t("drop-here")).hint(t("pdf-300-dpi")).disabled(uploading).ui
  * }}}
  */
final case class DropZone private (
    id: String,
    title: Prop[String],
    hintText: Option[Prop[String]],
    isSmall: Boolean,
    isDisabled: Boolean
):
  /** What files are accepted. */
  def hint(text: Prop[String]): DropZone = copy(hintText = Some(text))

  def small: DropZone = copy(isSmall = true)

  def disabled(value: Boolean): DropZone = copy(isDisabled = value)

  def ui: UI =
    KitDom.keepKeys()
    val classes = List(
      "mp-dropzone",
      if isSmall then "mp-dropzone-sm" else "",
      if isDisabled then "mp-dropzone-disabled" else ""
    ).filter(_.nonEmpty).mkString(" ")
    val zone = div
      .cssClass(classes)
      .data("mp-dropzone", id)
      .data("mp-dropzone-disabled", isDisabled.toString)
      .role("button")
      .aria("disabled", isDisabled.toString)
    (if isDisabled then zone else zone.tabIndex(0).data("mp-activate", "true")) (
      span.cssClass("mp-dropzone-icon")(Icons(Icon.Upload, if isSmall then 14 else 17)),
      span.cssClass("mp-dropzone-texts")(
        span.cssClass("mp-dropzone-title")(title.asText),
        hintText.fold(UI.empty)(text => span.cssClass("mp-dropzone-hint")(text.asText))
      )
    )
end DropZone

object DropZone:
  /** `id` must be unique on the page. */
  def apply(id: String, title: Prop[String]): DropZone =
    new DropZone(id, title, None, isSmall = false, isDisabled = false)
