package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.{Button as _, *, given}
import cats.effect.IO
import mpbuilder.customers.*
import mpbuilder.shared.*
import mpbuilder.storefront.OrderAccess
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.Button
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.shared.components.CommonComponents.*

/** Customer Account & Order History page displaying:
  *   - Organization & Billing Profile with color-coded tier badge
  *   - Editable Billing Address & Multiple Delivery Addresses (with default selection)
  *   - Order History with 5-step visual progress bar, separate Payment Status badge,
  *     "View Payment Options" modal for unpaid orders, and Artwork Preflight status + Re-upload
  */
object AccountView:

  def render(state: StorefrontState): IO[UI] = IO(render(state, AddressEditor(state)))

  def render(state: StorefrontState, addresses: AddressEditor): UI =
    given i18n: AppI18n[Language] = state.i18n
    state.currentCustomer.distinct.render {
      case None =>
        div(
          cls        := "mp-card",
          alignItems := "center",
          textAlign  := "center",
          padding    := "48px 24px",
          h1(cls := "mp-section-title", margin := "0px", i18n.t("account-title")),
          p(cls  := "mp-muted", margin         := "0px", i18n.t("account-not-signed-in")),
          Button(i18n.t("nav-sign-in"))(_.primary, onClick.run(state.authModalOpen.set(true)))
        )

      case Some(cust) =>
        div(
          flexDirection.column,
          gap   := "22px",
          width := "100%",
          div(
            cls := "mp-row-between",
            h1(margin := "0px", fontSize := "26px", fontWeight := "800", color := ink, i18n.t("account-title")),
            Button(i18n.t("nav-sign-out"))(_.small, onClick.run(state.signOut))
          ),
          i18n.language.render(profile(cust, _)),
          addresses.view(cust),
          orderHistory(state),
          state.paymentModal.combineLatest(i18n.language).render {
            case (Some((order, instructions)), lang) => OrderCard.paymentModal(state, order, instructions, lang)
            case (None, _)                           => UI.empty
          }
        )
    }

  private def profile(cust: CustomerView, lang: Language)(using i18n: AppI18n[Language]): UI =
    val isCs = lang == Language.Cs
    div(
      cls := "mp-card",
      div(
        cls := "mp-row-between",
        h2(cls := "mp-section-title", margin := "0px", i18n.t("account-profile-title")),
        div(
          flexDirection.row,
          gap := "6px",
          badge(cust.segment.toString, BadgeTone.Neutral),
          tierBadge(cust.tier)
        )
      ),
      div(
        cls := "mp-field-row",
        OrderCard.profileField(
          if isCs then "Kontakt" else "Contact",
          s"${cust.contact.firstName.value} ${cust.contact.lastName.value} · ${cust.contact.email.value}"
        ),
        cust.company.fold(UI.empty) { comp =>
          OrderCard.profileField(
            if isCs then "Společnost" else "Company",
            s"${comp.legalName.value} (IČO ${comp.registrationNumber.value}${comp.vatId.map(v => s", DIČ ${v.value}").getOrElse("")})"
          )
        },
        div(
          cls := "mp-field",
          span(cls := "mp-small", fontWeight := "700", i18n.t("account-payment-terms")),
          cust.paymentTerms match
            case PaymentTerms.PrepaidOnly =>
              span(fontSize := "14px", fontWeight := "600", color := ink, i18n.t("account-prepaid"))
            case PaymentTerms.NetInvoice(days, limit) =>
              span(
                fontSize   := "14px",
                fontWeight := "700",
                color      := emeraldInk,
                i18n.t(
                  "account-net-invoice",
                  Map("days" -> days.toString, "limit" -> formatMoney(limit.amount, limit.currency, lang))
                )
              )
        )
      )
    )

  /** Orders with a visual stepper, decoupled payment status and artwork preflight. */
  private def orderHistory(state: StorefrontState)(using i18n: AppI18n[Language]): UI =
    state.orders.combineLatest(state.orderArtworks).combineLatest(i18n.language).render {
      case ((orders, artworks), lang) =>
        div(
          cls := "mp-card",
          div(
            cls := "mp-row-between",
            h2(cls := "mp-section-title", margin := "0px", i18n.t("account-orders-title")),
            badge(orders.size.toString, BadgeTone.Neutral)
          ),
          if orders.isEmpty then
            div(
              flexDirection.column,
              alignItems := "center",
              gap        := "10px",
              padding    := "24px 0px",
              p(cls := "mp-muted", margin := "0px", i18n.t("account-orders-empty")),
              Button(i18n.t("account-orders-cta"))(_.primary, _.small, onClick.run(state.openBuilder()))
            )
          else
            div(
              flexDirection.column,
              gap := "14px",
              UI.fragment(orders.map { order =>
                OrderCard.render(state, order, OrderAccess.Mine(order.id), artworks.getOrElse(order.id, Nil), lang)
              }*)
            )
        )
    }
end AccountView
