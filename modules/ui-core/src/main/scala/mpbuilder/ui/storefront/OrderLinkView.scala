package mpbuilder.ui.storefront

import kyo.*
import kyo.UI.*
import kyo.Style.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.storefront.OrderAccess
import mpbuilder.ui.components.CommonComponents.*
import mpbuilder.ui.theme.AppTheme.*
import mpbuilder.ui.theme.AppTheme.Palette.*

/** A guest order's own page, opened by the private link from its e-mails (`#/order/<key>`): the order's progress,
  * payment, contact & delivery details, and its artwork — uploading or replacing files while that is allowed. Works
  * without signing in; the link is the credential, so it covers exactly this one order.
  */
object OrderLinkView:

  def render(state: StorefrontState): UI =
    state.linkedOrder.combineLatest(state.paymentModal).combineLatest(state.i18n.language).render {
      case ((linked, payModal), lang) =>
        linked match
          case LinkedOrder.Loading =>
            div
              .cssClass("mp-card")
              .style(Style.align(Alignment.center).padding(48.px, 24.px))(
                p(state.i18n.t("order-link-loading")).style(mutedText.margin(0.px))
              )

          case LinkedOrder.NotFound =>
            div
              .cssClass("mp-card mp-order-link-invalid")
              .style(Style.align(Alignment.center).textAlign(TextAlign.center).gap(12.px).padding(48.px, 24.px))(
                h1(state.i18n.t("order-link-invalid-title")).style(sectionTitle.margin(0.px)),
                p(state.i18n.t("order-link-invalid-text")).style(mutedText.margin(0.px)),
                button
                  .cssClass("mp-btn mp-btn-primary")
                  .onClick(state.openCatalog)(state.i18n.t("order-link-back"))
              )

          case LinkedOrder.Failed(message) =>
            alertBanner(
              BadgeTone.Rose,
              span(state.i18n.t("order-link-failed")),
              List(message)
            )

          case LinkedOrder.Loaded(key, order, artworks) =>
            div
              .cssClass("mp-order-link")
              .style(Style.column.gap(22.px).width(100.pct))(
                h1(state.i18n.t("order-link-title", Dict("number" -> order.orderNumber.value)))
                  .style(Style.margin(0.px).fontSize(26.px).fontWeight(FontWeight.w800).color(ink)),
                alertBanner(
                  BadgeTone.Brand,
                  div.style(stackXs)(
                    span(state.i18n.t("order-link-private-title")).style(Style.fontWeight(FontWeight.w700)),
                    span(state.i18n.t("order-link-private-text"))
                  ),
                  Nil
                ),
                details(state, order),
                OrderCard.render(state, order, OrderAccess.Link(key), artworks, lang),
                payModal match
                  case Some((ord, instr)) => OrderCard.paymentModal(state, ord, instr, lang)
                  case None               => UI.empty
              )
    }

  /** Who ordered and where it goes (frozen at checkout). */
  private def details(state: StorefrontState, order: OrderView): UI =
    val c        = order.customer
    val delivery = order.delivery match
      case DeliverySelection.ShopPickup(_)             => span(state.i18n.t("order-link-pickup"))
      case DeliverySelection.Courier(_, address, _, _) => span(OrderCard.formatAddress(address))
    div.cssClass("mp-card")(
      h2(state.i18n.t("order-link-details")).style(sectionTitle.margin(0.px)),
      div.cssClass("mp-field-row")(
        field(state.i18n.t("order-link-contact"), span(s"${c.fullName.value} · ${c.email.value}")),
        field(state.i18n.t("order-link-billing"), span(OrderCard.formatAddress(order.billingAddress))),
        field(state.i18n.t("order-link-delivery"), delivery)
      )
    )

  private def field(title: Signal[String], value: UI): UI =
    div.cssClass("mp-field")(
      span(title).style(smallText.fontWeight(FontWeight.w700)),
      div.style(Style.fontSize(14.px).fontWeight(FontWeight.w600).color(ink))(value)
    )
