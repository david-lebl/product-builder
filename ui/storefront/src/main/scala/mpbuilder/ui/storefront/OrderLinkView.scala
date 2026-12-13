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
import mpbuilder.storefront.OrderAccess
import mpbuilder.ui.kit.components.Badges.*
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
            div(
              cls        := "mp-card",
              alignItems := "center",
              padding    := "48px 24px",
              p(cls := "mp-muted", margin := "0px", state.i18n.t("order-link-loading"))
            )

          case LinkedOrder.NotFound =>
            div(
              cls        := "mp-card mp-order-link-invalid",
              alignItems := "center",
              textAlign  := "center",
              gap        := "12px",
              padding    := "48px 24px",
              h1(cls     := "mp-section-title", margin := "0px", state.i18n.t("order-link-invalid-title")),
              p(cls      := "mp-muted", margin         := "0px", state.i18n.t("order-link-invalid-text")),
              button(cls := "mp-btn mp-btn-primary", onClick.run(state.openCatalog), state.i18n.t("order-link-back"))
            )

          case LinkedOrder.Failed(message) =>
            alertBanner(
              BadgeTone.Rose,
              span(state.i18n.t("order-link-failed")),
              List(message)
            )

          case LinkedOrder.Loaded(key, order, artworks) =>
            div(
              cls := "mp-order-link",
              flexDirection.column,
              gap   := "22px",
              width := "100%",
              h1(
                margin     := "0px",
                fontSize   := "26px",
                fontWeight := ("800"),
                color      := ink,
                state.i18n.t("order-link-title", Map("number" -> order.orderNumber.value))
              ),
              alertBanner(
                BadgeTone.Brand,
                div(
                  cls := "mp-stack-xs",
                  span(fontWeight := ("700"), state.i18n.t("order-link-private-title")),
                  span(state.i18n.t("order-link-private-text"))
                ),
                Nil
              ),
              details(state, order),
              linkToAccountCard(state, key),
              OrderCard.render(state, order, OrderAccess.Link(key), artworks, lang),
              (payModal match
                case Some((ord, instr)) => OrderCard.paymentModal(state, ord, instr, lang)
                case None               => UI.empty
              )
            )
    }

  /** Lets a customer attach a guest order to their existing account: prompts to sign in when browsing as a guest,
    * or offers a one-click link once signed in. Reused on the guest checkout confirmation screen.
    */
  def linkToAccountCard(state: StorefrontState, key: OrderAccessKey): UI =
    state.currentCustomer.render {
      case None =>
        div(
          cls      := "mp-card mp-order-link-claim",
          cls      := "mp-row-between",
          flexWrap := "wrap",
          gap      := "12px",
          div(
            cls      := "mp-stack-xs",
            flexGrow := "1",
            minWidth := "220px",
            h2(cls := "mp-section-title", margin := "0px", state.i18n.t("order-link-claim-guest-title")),
            p(cls  := "mp-muted", margin         := "0px", state.i18n.t("order-link-claim-guest-text"))
          ),
          button(
            cls := "mp-btn mp-btn-secondary mp-order-link-claim-btn",
            onClick.run(state.authModalOpen.set(true)),
            state.i18n.t("order-link-claim-sign-in")
          )
        )
      case Some(cust) =>
        val name = s"${cust.contact.firstName.value} ${cust.contact.lastName.value}"
        div(
          cls      := "mp-card mp-order-link-claim",
          cls      := "mp-row-between",
          flexWrap := "wrap",
          gap      := "12px",
          div(
            cls      := "mp-stack-xs",
            flexGrow := "1",
            minWidth := "220px",
            h2(cls := "mp-section-title", margin := "0px", state.i18n.t("order-link-claim-title")),
            p(
              cls    := "mp-muted",
              margin := "0px",
              state.i18n.t(
                "order-link-claim-text",
                Map("name" -> name, "email" -> cust.contact.email.value)
              )
            )
          ),
          button(
            cls := "mp-btn mp-btn-primary mp-order-link-claim-btn",
            onClick.run(state.linkGuestOrderToAccount(key)),
            state.i18n.t("order-link-claim-btn")
          )
        )
    }

  /** Who ordered and where it goes (frozen at checkout). */
  private def details(state: StorefrontState, order: OrderView): UI =
    val c        = order.customer
    val delivery = order.delivery match
      case DeliverySelection.ShopPickup(_)             => span(state.i18n.t("order-link-pickup"))
      case DeliverySelection.Courier(_, address, _, _) => span(OrderCard.formatAddress(address))
    div(
      cls := "mp-card",
      h2(cls := "mp-section-title", margin := "0px", state.i18n.t("order-link-details")),
      div(
        cls := "mp-field-row",
        field(state.i18n.t("order-link-contact"), span(s"${c.fullName.value} · ${c.email.value}")),
        field(state.i18n.t("order-link-billing"), span(OrderCard.formatAddress(order.billingAddress))),
        field(state.i18n.t("order-link-delivery"), delivery)
      )
    )

  private def field(title: Signal[String], value: UI): UI =
    div(
      cls := "mp-field",
      span(cls     := "mp-small", fontWeight := ("700"), title),
      div(fontSize := "14px", fontWeight     := ("600"), color := ink, value)
    )
