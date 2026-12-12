package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.Icons
import mpbuilder.ui.shared.components.CommonComponents.*

/** Artwork state of a cart line (cart drawer & checkout summary). A printed component without artwork gets an
  * "Add artwork" button that re-opens the line in the configurator, where artwork is uploaded like any other option.
  */
object CartLineArtwork:

  /** Printed components of `line` that have no artwork attached yet. */
  def missing(line: CartLine): List[ComponentKey] =
    line.product.components.toList.filter(c => c.isPrinted && !line.artworkIds.contains(c.key)).map(_.key)

  def render(state: StorefrontState, line: CartLine, onAddArtwork: Option[UIO[Unit]]): Node =
    val attached =
      if line.artworkIds.nonEmpty then
        reactiveBadge(
          state.i18n.t("cfg-artwork-attached-badge", Map("count" -> line.artworkIds.size.toString)),
          BadgeTone.Emerald
        )
      else emptyNode
    val gap =
      if missing(line).isEmpty then emptyNode
      else
        onAddArtwork match
          case Some(open) =>
            button(
              cls := "mp-btn mp-btn-secondary mp-btn-sm mp-cart-add-artwork",
              onClick.run(open),
              Icons(Icons.Icon.Upload, 14),
              span(child.text <-- state.i18n.t("cart-add-artwork"))
            )
          case None if line.artworkIds.isEmpty =>
            reactiveBadge(state.i18n.t("cfg-artwork-none-badge"), BadgeTone.Neutral)
          case None => reactiveBadge(state.i18n.t("cart-artwork-missing"), BadgeTone.Amber)
    div(display.contents, attached, gap)
