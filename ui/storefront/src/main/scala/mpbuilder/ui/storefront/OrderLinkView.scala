package mpbuilder.ui.storefront

import kyo.*
import kyo.UI.*
import kyo.Style.{Prop as _, *}
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.storefront.OrderAccess
import mpbuilder.ui.kit.components.{Alert, Button, Card, KeyValue, KeyValues}
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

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
            Card
              .plain(
                p(state.i18n.t("order-link-loading")).style(mutedText.margin(0.px))
              )
              .centered
              .ui

          case LinkedOrder.NotFound =>
            Card
              .plain(
                h1(state.i18n.t("order-link-invalid-title")).style(sectionTitle.margin(0.px)),
                p(state.i18n.t("order-link-invalid-text")).style(mutedText.margin(0.px)),
                Button(state.i18n.t("order-link-back")).primary.onClick(state.openCatalog).ui
              )
              .layout("mp-order-link-invalid")
              .centered
              .ui

          case LinkedOrder.Failed(message) =>
            Alert(state.i18n.t("order-link-failed")).danger.line(message).ui

          case LinkedOrder.Loaded(key, order, artworks) =>
            div
              .cssClass("mp-order-link")
              .style(Style.column.gap(22.px).width(100.pct))(
                h1(state.i18n.t("order-link-title", Dict("number" -> order.orderNumber.value)))
                  .style(Style.margin(0.px).fontSize(26.px).fontWeight(FontWeight.w800).color(ink)),
                Alert(state.i18n.t("order-link-private-title")).line(state.i18n.t("order-link-private-text")).ui,
                details(state, order),
                linkToAccountCard(state, key),
                OrderCard.render(state, order, OrderAccess.Link(key), artworks, lang),
                payModal match
                  case Some((ord, instr)) => OrderCard.paymentModal(state, ord, instr, lang)
                  case None               => UI.empty
              )
    }

  /** Lets a customer attach a guest order to their existing account: prompts to sign in when browsing as a guest,
    * or offers a one-click link once signed in. Reused on the guest checkout confirmation screen.
    */
  def linkToAccountCard(state: StorefrontState, key: OrderAccessKey): UI =
    state.currentCustomer.render {
      case None =>
        Card(state.i18n.t("order-link-claim-guest-title"))()
          .subtitle(state.i18n.t("order-link-claim-guest-text"))
          .actions(Button(state.i18n.t("order-link-claim-sign-in")).onClick(state.authModalOpen.set(true)).ui)
          .layout("mp-order-link-claim")
          .ui
      case Some(cust) =>
        val name = s"${cust.contact.firstName.value} ${cust.contact.lastName.value}"
        Card(state.i18n.t("order-link-claim-title"))()
          .subtitle(
            state.i18n.t(
              "order-link-claim-text",
              Dict("name" -> name, "email" -> cust.contact.email.value)
            )
          )
          .actions(
            Button(state.i18n.t("order-link-claim-btn")).primary
              .onClick(state.loaders.spawn(state.linkGuestOrderToAccount(key)))
              .ui
          )
          .layout("mp-order-link-claim")
          .ui
    }

  /** Who ordered and where it goes (frozen at checkout). */
  private def details(state: StorefrontState, order: OrderView): UI =
    val c        = order.customer
    val delivery = order.delivery match
      case DeliverySelection.ShopPickup(_)             => span(state.i18n.t("order-link-pickup"))
      case DeliverySelection.Courier(_, address, _, _) => span(OrderCard.formatAddress(address))
    Card(state.i18n.t("order-link-details"))(
      KeyValues(
        KeyValue(state.i18n.t("order-link-contact"), span(s"${c.fullName.value} · ${c.email.value}")),
        KeyValue(state.i18n.t("order-link-billing"), span(OrderCard.formatAddress(order.billingAddress))),
        KeyValue(state.i18n.t("order-link-delivery"), delivery)
      ).columns.ui
    ).ui

end OrderLinkView
