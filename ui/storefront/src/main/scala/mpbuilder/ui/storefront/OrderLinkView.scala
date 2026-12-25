package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.{Button as _, TextArea as _, *, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.artwork.ArtworkSubmissionView
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.storefront.OrderAccess
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.Button
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** A guest order's own page, opened by the private link from its e-mails (`#/order/<key>`): the order's progress,
  * payment, contact & delivery details, and its artwork — uploading or replacing files while that is allowed. Works
  * without signing in; the link is the credential, so it covers exactly this one order.
  */
object OrderLinkView:

  def render(state: StorefrontState): Node =
    val loaded = state.linkedOrder.map {
      case LinkedOrder.Loaded(key, order, artworks) => Some((key, order, artworks))
      case _                                        => None
    }
    div(
      display.contents,
      child.maybe <-- state.linkedOrder.map {
        case LinkedOrder.Loading =>
          Some(
            div(
              cls        := "mp-card",
              alignItems := "center",
              padding    := "48px 24px",
              p(mutedText, margin := "0", child.text <-- state.i18n.t("order-link-loading"))
            )
          )
        case LinkedOrder.NotFound =>
          Some(
            div(
              cls        := "mp-card mp-order-link-invalid",
              alignItems := "center",
              textAlign  := "center",
              gap        := "12px",
              padding    := "48px 24px",
              h1(sectionTitle, margin := "0", child.text <-- state.i18n.t("order-link-invalid-title")),
              p(mutedText, margin     := "0", child.text <-- state.i18n.t("order-link-invalid-text")),
              Button(state.i18n.t("order-link-back"), state.openCatalog).primary.ui
            )
          )
        case LinkedOrder.Failed(message) =>
          Some(alertBanner(BadgeTone.Rose, span(child.text <-- state.i18n.t("order-link-failed")), List(message)))
        case _: LinkedOrder.Loaded => None
      },
      // The page of one order stays mounted while the order is refreshed.
      child.maybe <-- loaded.split(_._1)((key, _, linked) => orderPage(state, key, linked.map(_._2), linked.map(_._3)))
    )

  private def orderPage(
      state: StorefrontState,
      key: OrderAccessKey,
      order: Signal[OrderView],
      artworks: Signal[List[ArtworkSubmissionView]]
  ): HtmlElement =
    div(
      cls := "mp-order-link",
      flexDirection.column,
      gap   := "22px",
      width := "100%",
      h1(
        margin     := "0",
        fontSize   := "26px",
        fontWeight := "800",
        color      := ink,
        child.text <-- state.i18n.t("order-link-title", Map("number" -> order.map(_.orderNumber.value)))
      ),
      alertBanner(
        BadgeTone.Brand,
        div(
          stackXs,
          span(fontWeight := "700", child.text <-- state.i18n.t("order-link-private-title")),
          span(child.text <-- state.i18n.t("order-link-private-text"))
        ),
        Nil
      ),
      child <-- order.distinct.map(details(state, _)),
      linkToAccountCard(state, key),
      OrderCard.render(state, order, OrderAccess.Link(key), artworks),
      OrderCard.paymentModal(state)
    )

  /** Lets a customer attach a guest order to their existing account: prompts to sign in when browsing as a guest,
    * or offers a one-click link once signed in. Reused on the guest checkout confirmation screen.
    */
  def linkToAccountCard(state: StorefrontState, key: OrderAccessKey): Node =
    div(
      display.contents,
      child <-- state.currentCustomer.map({
        case None =>
          div(
            cls := "mp-card mp-order-link-claim",
            rowBetween,
            flexWrap := "wrap",
            gap      := "12px",
            div(
              stackXs,
              flexGrow := 1.0,
              minWidth := "220px",
              h2(sectionTitle, margin := "0", child.text <-- state.i18n.t("order-link-claim-guest-title")),
              p(mutedText, margin     := "0", child.text <-- state.i18n.t("order-link-claim-guest-text"))
            ),
            Button(state.i18n.t("order-link-claim-sign-in"), state.authModalOpen.set(true))
              .mods(cls := "mp-order-link-claim-btn")
              .ui
          )
        case Some(cust) =>
          val name = s"${cust.contact.firstName.value} ${cust.contact.lastName.value}"
          div(
            cls := "mp-card mp-order-link-claim",
            rowBetween,
            flexWrap := "wrap",
            gap      := "12px",
            div(
              stackXs,
              flexGrow := 1.0,
              minWidth := "220px",
              h2(sectionTitle, margin := "0", child.text <-- state.i18n.t("order-link-claim-title")),
              p(
                mutedText,
                margin := "0",
                child.text <-- state.i18n.t(
                  "order-link-claim-text",
                  Map("name" -> name, "email" -> cust.contact.email.value)
                )
              )
            ),
            Button(state.i18n.t("order-link-claim-btn"), state.linkGuestOrderToAccount(key)).primary
              .mods(cls := "mp-order-link-claim-btn")
              .ui
          )
      })
    )

  /** Who ordered and where it goes (frozen at checkout). */
  private def details(state: StorefrontState, order: OrderView): Node =
    val c        = order.customer
    val delivery = order.delivery match
      case DeliverySelection.ShopPickup(_)             => span(child.text <-- state.i18n.t("order-link-pickup"))
      case DeliverySelection.Courier(_, address, _, _) => span(OrderCard.formatAddress(address))
    div(
      cls := "mp-card",
      h2(sectionTitle, margin := "0", child.text <-- state.i18n.t("order-link-details")),
      div(
        cls := "mp-field-row",
        field(state.i18n.t("order-link-contact"), span(s"${c.fullName.value} · ${c.email.value}")),
        field(state.i18n.t("order-link-billing"), span(OrderCard.formatAddress(order.billingAddress))),
        field(state.i18n.t("order-link-delivery"), delivery)
      )
    )

  private def field(heading: Signal[String], content: Node): Node =
    div(
      cls := "mp-field",
      span(smallText, fontWeight := "700", child.text <-- heading),
      div(fontSize               := "14px", fontWeight := "600", color := ink, content)
    )
