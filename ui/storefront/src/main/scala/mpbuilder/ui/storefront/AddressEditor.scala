package mpbuilder.ui.storefront

import cats.effect.IO
import cats.syntax.all.*
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.customers.CustomerView
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.state.Ref
import mpbuilder.ui.kit.theme.KitTheme.Palette
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** The account's billing address and delivery addresses: shown, or edited together in one form. */
final class AddressEditor(state: StorefrontState):
  import AddressEditor.Edit

  /** The running edit; `None` shows the saved addresses. */
  val editing: Ref[Option[Edit]] = Ref.make(None)

  private val lastId = Ref.make(0)

  def start(customer: CustomerView): IO[Unit] =
    for
      billing    <- fieldsOf(customer.billingAddress)
      deliveries <- customer.shippingAddresses.traverse(fieldsOf)
      _          <- editing.set(Some(Edit(customer.id, billing, deliveries, customer.defaultShippingIndex)))
    yield ()

  def cancel: IO[Unit] = editing.set(None)

  def addDelivery: IO[Unit] =
    newFields.flatMap(added =>
      change(e => e.copy(deliveries = e.deliveries :+ added, defaultIndex = e.defaultIndex.orElse(Some(0))))
    )

  def removeDelivery(index: Int): IO[Unit] = change { e =>
    val remaining = e.deliveries.patch(index, Nil, 1)
    val default   = e.defaultIndex match
      case Some(d) if d == index => Option.when(remaining.nonEmpty)(0)
      case Some(d) if d > index  => Some(d - 1)
      case other                 => other
    e.copy(deliveries = remaining, defaultIndex = default)
  }

  def makeDefault(index: Int): IO[Unit] = change(_.copy(defaultIndex = Some(index)))

  /** Marks every invalid field, or saves the addresses and closes the editor. */
  def save(edit: Edit): IO[Unit] =
    edit.form.submit((edit.billing.valid, edit.deliveries.traverse(_.valid)).tupled) { (billing, deliveries) =>
      val default = edit.defaultIndex.filter(deliveries.indices.contains).orElse(Option.when(deliveries.nonEmpty)(0))
      state.updateMyAddresses(billing, deliveries, default).flatMap(IO.whenA(_)(cancel))
    }

  private def change(f: Edit => Edit): IO[Unit] = editing.update(_.map(f))

  private def newFields: IO[AddressFields] =
    lastId.updateAndGet(_ + 1).map(n => AddressFields(s"account-address-$n"))

  private def fieldsOf(address: Address): IO[AddressFields] = newFields.flatTap(_.load(address))

  // ── View ───────────────────────────────────────────────────────────────────

  def view(customer: CustomerView)(using i18n: AppI18n[Language]): UI =
    // After a sign-out the next customer must not see the edit of the previous one.
    editing.signal.map(_.filter(_.customerId == customer.id)).render {
      case Some(edit) =>
        div(
          cls := "mp-card",
          header(
            div(
              cls := "mp-row-xs",
              Button(i18n.t("account-cancel-edit"))(_.small, onClick.run(cancel)),
              Button(i18n.t("account-save-addresses"))(
                _.primary,
                _.small,
                _.busy <-- edit.form.busy,
                onClick.run(save(edit))
              )
            )
          ),
          editor(edit)
        )
      case None =>
        div(
          cls := "mp-card",
          header(
            Button(i18n.t("account-edit-addresses"))(_.small, _.icon := Icon.Pencil, onClick.run(start(customer)))
          ),
          saved(customer)
        )
    }

  private def header(actions: UI)(using i18n: AppI18n[Language]): UI =
    div(
      cls := "mp-row-between",
      h2(cls := "mp-section-title", margin := "0px", i18n.t("account-addresses-title")),
      actions
    )

  private def saved(customer: CustomerView)(using i18n: AppI18n[Language]): UI =
    div(
      cls := "mp-stack-md",
      OrderCard.profileField(i18n.t("account-billing-address"), OrderCard.formatAddress(customer.billingAddress)),
      div(
        cls := "mp-stack-sm",
        span(cls := "mp-small", fontWeight := "700", i18n.t("account-delivery-addresses")),
        if customer.shippingAddresses.isEmpty then span(cls := "mp-muted", i18n.t("account-delivery-as-billing"))
        else
          div(
            cls := "mp-stack-sm",
            customer.shippingAddresses.zipWithIndex.map { (address, index) =>
              val isDefault =
                customer.defaultShippingIndex.contains(index) || (customer.defaultShippingIndex.isEmpty && index == 0)
              box(isDefault)(
                cls := "mp-row-between",
                span(fontSize := "13px", fontWeight := "600", color := ink, OrderCard.formatAddress(address)),
                if isDefault then defaultBadge else UI.empty
              )
            }
          )
      )
    )

  private def editor(edit: Edit)(using i18n: AppI18n[Language]): UI =
    div(
      cls := "mp-stack-md",
      ErrorSummary(edit.form)(
        (edit.billing.labels(i18n.t("account-billing-address")) ++
          edit.deliveries.zipWithIndex.flatMap((fields, index) => fields.labels(Val(s"#${index + 1}"))))*
      ),
      box(isDefault = false)(
        cls := "mp-stack-sm",
        span(cls := "mp-label", i18n.t("account-billing-address")),
        edit.billing.view("billing")
      ),
      div(
        cls := "mp-stack-sm",
        div(
          cls := "mp-row-between",
          span(cls := "mp-label", i18n.t("account-delivery-addresses")),
          Button(i18n.t("account-add-delivery"))(_.small, _.icon := Icon.Plus, onClick.run(addDelivery))
        ),
        if edit.deliveries.isEmpty then span(cls := "mp-muted", i18n.t("account-delivery-none"))
        else edit.deliveries.zipWithIndex.map((fields, index) => delivery(edit, fields, index))
      )
    )

  private def delivery(edit: Edit, fields: AddressFields, index: Int)(using i18n: AppI18n[Language]): HtmlElement =
    val isDefault = edit.defaultIndex.contains(index)
    box(isDefault)(
      cls := "mp-stack-sm",
      div(
        cls := "mp-row-between",
        div(
          cls := "mp-row-xs",
          span(fontWeight := "700", fontSize := "13px", s"#${index + 1}"),
          if isDefault then defaultBadge
          else Button(i18n.t("account-set-default"))(_.ghost, _.small, onClick.run(makeDefault(index)))
        ),
        Button(i18n.t("account-remove-address"))(
          _.danger,
          _.small,
          _.spoken <-- i18n.t("account-remove-address").map(label => s"$label #${index + 1}"),
          onClick.run(removeDelivery(index))
        )
      ),
      fields.view("shipping")
    )

  private def defaultBadge(using i18n: AppI18n[Language]): UI =
    reactiveBadge(i18n.t("account-default-badge"), BadgeTone.Brand)

  private def box(isDefault: Boolean)(content: UI*): HtmlElement =
    div(
      padding         := "12px",
      borderRadius    := "10px",
      backgroundColor := (if isDefault then brandSoft else surfaceAlt),
      border          := s"1px solid ${if isDefault then brandBorder else Palette.borderDefault}",
      content
    )
end AddressEditor

object AddressEditor:

  /** @param customerId
    *   whose addresses these are
    */
  final case class Edit(
      customerId: CustomerId,
      billing: AddressFields,
      deliveries: List[AddressFields],
      defaultIndex: Option[Int]
  ):
    /** A form's fields are fixed, so an added or removed address has a new form over the same fields. */
    val form: Form = Form((billing.all ++ deliveries.flatMap(_.all))*)
