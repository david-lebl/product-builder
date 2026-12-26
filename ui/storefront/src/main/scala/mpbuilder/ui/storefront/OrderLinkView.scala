package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.{Button as _, *, given}
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.storefront.OrderAccess
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** A guest order's own page, opened by the private link from its e-mails (`#/order/<key>`): the order's progress,
  * payment, contact & delivery details, and its artwork — uploading or replacing files while that is allowed. Works
  * without signing in; the link is the credential, so it covers exactly this one order.
  */
object OrderLinkView:

  def render(state: StorefrontState): UI =
    given i18n: AppI18n[Language] = state.i18n
    UI.fragment(
      state.linkedOrder.combineLatest(i18n.language).render {
        case (LinkedOrder.Loading, _) =>
          Card()(p(cls := "mp-muted", textAlign := "center", padding := "28px 0", i18n.t("order-link-loading")))

        case (LinkedOrder.NotFound, _) =>
          EmptyState(Icon.Link, i18n.t("order-link-invalid-title"))(
            _.text <-- i18n.t("order-link-invalid-text"),
            _.action(Button(i18n.t("order-link-back"))(_.primary, onClick.run(state.openCatalog))),
            cls := "mp-order-link-invalid"
          )

        case (LinkedOrder.Failed(message), _) =>
          Alert(Tone.Danger, i18n.t("order-link-failed"))(_.text := message)

        case (LinkedOrder.Loaded(key, order, artworks), lang) =>
          div(
            cls := "mp-order-link",
            flexDirection.column,
            gap   := "22px",
            width := "100%",
            h1(
              fontSize   := "26px",
              fontWeight := "800",
              color      := ink,
              i18n.t("order-link-title", Map("number" -> order.orderNumber.value))
            ),
            Alert(Tone.Info, i18n.t("order-link-private-title"))(_.text <-- i18n.t("order-link-private-text")),
            details(order),
            linkToAccountCard(state, key),
            OrderCard.render(state, order, OrderAccess.Link(key), artworks, lang)
          )
      },
      OrderCard.paymentDialog(state)
    )

  /** Lets a customer attach a guest order to their existing account: prompts to sign in when browsing as a guest,
    * or offers a one-click link once signed in. Reused on the guest checkout confirmation screen.
    */
  def linkToAccountCard(state: StorefrontState, key: OrderAccessKey): UI =
    given i18n: AppI18n[Language] = state.i18n
    state.currentCustomer.render {
      case None =>
        Card(
          _.title(i18n.t("order-link-claim-guest-title")),
          _.subtitle(i18n.t("order-link-claim-guest-text")),
          _.actions(Button(i18n.t("order-link-claim-sign-in"))(onClick.run(state.authModalOpen.set(true)))),
          cls := "mp-order-link-claim"
        )()
      case Some(cust) =>
        val name = s"${cust.contact.firstName.value} ${cust.contact.lastName.value}"
        Card(
          _.title(i18n.t("order-link-claim-title")),
          _.subtitle(i18n.t("order-link-claim-text", Map("name" -> name, "email" -> cust.contact.email.value))),
          _.actions(
            Button(i18n.t("order-link-claim-btn"))(_.primary, onClick.run(state.linkGuestOrderToAccount(key)))
          ),
          cls := "mp-order-link-claim"
        )()
    }

  /** Who ordered and where it goes (frozen at checkout). */
  private def details(order: OrderView)(using i18n: AppI18n[Language]): UI =
    val customer     = order.customer
    val delivery: UI = order.delivery match
      case DeliverySelection.ShopPickup(_)             => child.text <-- i18n.t("order-link-pickup")
      case DeliverySelection.Courier(_, address, _, _) => OrderCard.formatAddress(address)
    Card(_.title(i18n.t("order-link-details")))(
      Facts(_.columns := 3)(
        Fact(i18n.t("order-link-contact"))(s"${customer.fullName.value} · ${customer.email.value}"),
        Fact(i18n.t("order-link-billing"))(OrderCard.formatAddress(order.billingAddress)),
        Fact(i18n.t("order-link-delivery"))(delivery)
      )
    )
end OrderLinkView
