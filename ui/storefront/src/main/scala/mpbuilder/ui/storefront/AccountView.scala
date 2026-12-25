package mpbuilder.ui.storefront

import kyo.*
import kyo.UI.*
import kyo.Style.{Prop as _, *}
import mpbuilder.customers.*
import mpbuilder.shared.*
import mpbuilder.storefront.OrderAccess
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.Button
import mpbuilder.ui.kit.components.SignalOps.prompt
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.shared.components.CommonComponents.*

/** Customer Account & Order History page displaying:
  *   - Organization & Billing Profile with color-coded tier badge
  *   - Editable Billing Address & Multiple Delivery Addresses (with default selection)
  *   - Order History with 5-step visual progress bar, separate Payment Status badge,
  *     "View Payment Options" modal for unpaid orders, and Artwork Preflight status + Re-upload
  */
object AccountView:

  def render(state: StorefrontState): UI < Sync =
    AddressEditor.init(state).map(render(state, _))

  def render(state: StorefrontState, addresses: AddressEditor): UI =
    given i18n: AppI18n[Language] = state.i18n
    state.currentCustomer.render {
      case None =>
        div
          .cssClass("mp-card")
          .style(Style.align(Alignment.center).textAlign(TextAlign.center).padding(48.px, 24.px))(
            h1(i18n.t("account-title")).style(sectionTitle.margin(0.px)),
            p(i18n.t("account-not-signed-in")).style(mutedText.margin(0.px)),
            Button(i18n.t("nav-sign-in")).primary.onClick(state.authModalOpen.set(true)).ui
          ): UI

      case Some(cust) =>
        div.style(Style.column.gap(22.px).width(100.pct))(
          div.style(rowBetween)(
            h1(i18n.t("account-title"))
              .style(Style.margin(0.px).fontSize(26.px).fontWeight(FontWeight.w800).color(ink)),
            Button(i18n.t("nav-sign-out")).small.onClick(state.signOut).ui
          ),
          i18n.language.render(profile(cust, _)),
          addresses.render(cust),
          orderHistory(state),
          state.paymentModal.combineLatest(i18n.language).prompt.render {
            case (Some((order, instructions)), lang) => OrderCard.paymentModal(state, order, instructions, lang): UI
            case (None, _)                           => UI.empty: UI
          }
        ): UI
    }

  private def profile(cust: CustomerView, lang: Language)(using i18n: AppI18n[Language]): UI =
    val isCs = lang == Language.Cs
    div.cssClass("mp-card")(
      div.style(rowBetween)(
        h2(i18n.t("account-profile-title")).style(sectionTitle.margin(0.px)),
        div.style(Style.row.gap(6.px))(
          badge(cust.segment.toString, BadgeTone.Neutral),
          tierBadge(cust.tier)
        )
      ),
      div.cssClass("mp-field-row")(
        OrderCard.profileField(
          if isCs then "Kontakt" else "Contact",
          s"${cust.contact.firstName.value} ${cust.contact.lastName.value} · ${cust.contact.email.value}"
        ),
        cust.company match
          case Some(comp) =>
            OrderCard.profileField(
              if isCs then "Společnost" else "Company",
              s"${comp.legalName.value} (IČO ${comp.registrationNumber.value}${comp.vatId.map(v => s", DIČ ${v.value}").getOrElse("")})"
            )
          case None => UI.empty,
        div.cssClass("mp-field")(
          span(i18n.t("account-payment-terms")).style(smallText.fontWeight(FontWeight.w700)),
          cust.paymentTerms match
            case PaymentTerms.PrepaidOnly =>
              span(i18n.t("account-prepaid"))
                .style(Style.fontSize(14.px).fontWeight(FontWeight.w600).color(ink))
            case PaymentTerms.NetInvoice(days, limit) =>
              span(
                i18n.t(
                  "account-net-invoice",
                  Dict("days" -> days.toString, "limit" -> formatMoney(limit.amount, limit.currency, lang))
                )
              ).style(Style.fontSize(14.px).fontWeight(FontWeight.w700).color(emeraldInk))
        )
      )
    )

  /** Orders with a visual stepper, decoupled payment status and artwork preflight. */
  private def orderHistory(state: StorefrontState)(using i18n: AppI18n[Language]): UI =
    state.orders.combineLatest(state.orderArtworks).combineLatest(i18n.language).prompt.render {
      case ((orders, artworks), lang) =>
        div.cssClass("mp-card")(
          div.style(rowBetween)(
            h2(i18n.t("account-orders-title")).style(sectionTitle.margin(0.px)),
            badge(orders.size.toString, BadgeTone.Neutral)
          ),
          if orders.isEmpty then
            div.style(Style.column.align(Alignment.center).gap(10.px).padding(24.px, 0.px))(
              p(i18n.t("account-orders-empty")).style(mutedText.margin(0.px)),
              Button(i18n.t("account-orders-cta")).primary.small.onClick(state.openBuilder()).ui
            )
          else
            div.style(Style.column.gap(14.px))(
              orders.map { order =>
                OrderCard.render(state, order, OrderAccess.Mine(order.id), artworks.getOrElse(order.id, Nil), lang)
              }*
            )
        )
    }
end AccountView
