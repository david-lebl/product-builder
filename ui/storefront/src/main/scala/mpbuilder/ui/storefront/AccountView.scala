package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.{Button as _, *, given}
import zio.*
import mpbuilder.customers.*
import mpbuilder.shared.*
import mpbuilder.storefront.OrderAccess
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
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

  def render(state: StorefrontState): UI = render(state, AddressEditor(state))

  def render(state: StorefrontState, addresses: AddressEditor): UI =
    given i18n: AppI18n[Language] = state.i18n
    state.currentCustomer.distinct.render {
      case None =>
        EmptyState(Icon.User, i18n.t("account-title"))(
          _.text <-- i18n.t("account-not-signed-in"),
          _.action(Button(i18n.t("nav-sign-in"))(_.primary, onClick.run(state.authModalOpen.set(true))))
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
          OrderCard.paymentDialog(state)
        )
    }

  private def profile(cust: CustomerView, lang: Language)(using i18n: AppI18n[Language]): UI =
    val contact = cust.contact
    Card(
      _.title(i18n.t("account-profile-title")),
      _.actions(UI.fragment(Badge(cust.segment.toString)(), tierBadge(cust.tier)))
    )(
      Facts(_.columns := 3)(
        Fact(i18n.t("account-contact"))(
          s"${contact.firstName.value} ${contact.lastName.value} · ${contact.email.value}"
        ),
        cust.company.fold(UI.empty) { company =>
          val vat = company.vatId.fold("")(id => s", DIČ ${id.value}")
          Fact(i18n.t("account-company"))(
            s"${company.legalName.value} (IČO ${company.registrationNumber.value}$vat)"
          )
        },
        Fact(i18n.t("account-payment-terms"))(child.text <-- (cust.paymentTerms match
          case PaymentTerms.PrepaidOnly             => i18n.t("account-prepaid")
          case PaymentTerms.NetInvoice(days, limit) =>
            i18n.t(
              "account-net-invoice",
              Map("days" -> days.toString, "limit" -> formatMoney(limit.amount, limit.currency, lang))
            )))
      )
    )

  /** The customer's orders with their progress, payment and artwork. */
  private def orderHistory(state: StorefrontState)(using i18n: AppI18n[Language]): UI =
    Card(
      _.title(i18n.t("account-orders-title")),
      _.actions(CountBadge(state.orders.map(_.size))(_.showZero))
    )(
      state.orders.combineLatest(state.orderArtworks).combineLatest(i18n.language).render {
        case ((orders, _), _) if orders.isEmpty =>
          EmptyState(Icon.Package, i18n.t("account-orders-empty"))(
            _.compact,
            _.action(Button(i18n.t("account-orders-cta"))(_.primary, _.small, onClick.run(state.openBuilder())))
          )
        case ((orders, artworks), lang) =>
          div(
            cls := "mp-stack-md",
            orders.map { order =>
              OrderCard.render(state, order, OrderAccess.Mine(order.id), artworks.getOrElse(order.id, Nil), lang)
            }
          )
      }
    )
end AccountView
