package mpbuilder.ui.storefront

import kyo.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.{Button, Icons}
import mpbuilder.ui.shared.components.CommonComponents.*

/** Artwork state of a cart line (cart drawer & checkout summary). A printed component without artwork gets an
  * "Add artwork" button that re-opens the line in the configurator, where artwork is uploaded like any other option.
  */
object CartLineArtwork:

  /** Printed components of `line` that have no artwork attached yet. */
  def missing(line: CartLine): List[ComponentKey] =
    line.product.components.toList.filter(c => c.isPrinted && !line.artworkIds.contains(c.key)).map(_.key)

  def render(state: StorefrontState, line: CartLine, onAddArtwork: Option[Unit < Async]): UI =
    val attached =
      if line.artworkIds.nonEmpty then
        reactiveBadge(
          state.i18n.t("cfg-artwork-attached-badge", Dict("count" -> line.artworkIds.size.toString)),
          BadgeTone.Emerald
        )
      else UI.empty
    val gap =
      if missing(line).isEmpty then UI.empty
      else
        onAddArtwork match
          case Some(open) =>
            Button(state.i18n.t("cart-add-artwork")).small
              .icon(Icons.Icon.Upload)
              .layout("mp-cart-add-artwork")
              .onClick(open)
              .ui
          case None if line.artworkIds.isEmpty =>
            reactiveBadge(state.i18n.t("cfg-artwork-none-badge"), BadgeTone.Neutral)
          case None => reactiveBadge(state.i18n.t("cart-artwork-missing"), BadgeTone.Amber)
    UI.fragment(attached, gap)
