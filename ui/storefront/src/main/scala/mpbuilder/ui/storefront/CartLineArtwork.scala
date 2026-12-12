package mpbuilder.ui.storefront

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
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

  def render(state: StorefrontState, line: CartLine, onAddArtwork: Option[IO[Unit]]): UI =
    val attached =
      if line.artworkIds.nonEmpty then
        reactiveBadge(
          state.i18n.t("cfg-artwork-attached-badge", Map("count" -> line.artworkIds.size.toString)),
          BadgeTone.Emerald
        )
      else UI.empty
    val gap =
      if missing(line).isEmpty then UI.empty
      else
        onAddArtwork match
          case Some(open) =>
            button(
              cls := "mp-btn mp-btn-secondary mp-btn-sm mp-cart-add-artwork",
              onClick.run(open),
              Icons(Icons.Icon.Upload, 14),
              span(state.i18n.t("cart-add-artwork"))
            )
          case None if line.artworkIds.isEmpty =>
            reactiveBadge(state.i18n.t("cfg-artwork-none-badge"), BadgeTone.Neutral)
          case None => reactiveBadge(state.i18n.t("cart-artwork-missing"), BadgeTone.Amber)
    UI.fragment(attached, gap)
