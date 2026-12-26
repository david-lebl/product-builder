package mpbuilder.ui.storefront

import zio.*
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.customers.CustomerView
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*

/** The account's billing address and delivery addresses: shown, or edited together in one form. */
final class AddressEditor(state: StorefrontState):
  import AddressEditor.Edit

  /** The running edit; `None` shows the saved addresses. */
  val editing: VarRef[Option[Edit]] = VarRef(None)

  private val lastId = VarRef(0)

  def start(customer: CustomerView): UIO[Unit] =
    for
      billing    <- fieldsOf(customer.billingAddress)
      deliveries <- ZIO.foreach(customer.shippingAddresses)(fieldsOf)
      _          <- editing.set(Some(Edit(customer.id, billing, deliveries, customer.defaultShippingIndex)))
    yield ()

  def cancel: UIO[Unit] = editing.set(None)

  def addDelivery: UIO[Unit] =
    newFields.flatMap(added =>
      change(e => e.copy(deliveries = e.deliveries :+ added, defaultIndex = e.defaultIndex.orElse(Some(0))))
    )

  def removeDelivery(index: Int): UIO[Unit] = change { e =>
    val remaining = e.deliveries.patch(index, Nil, 1)
    val default   = e.defaultIndex match
      case Some(d) if d == index => Option.when(remaining.nonEmpty)(0)
      case Some(d) if d > index  => Some(d - 1)
      case other                 => other
    e.copy(deliveries = remaining, defaultIndex = default)
  }

  def makeDefault(index: Int): UIO[Unit] = change(_.copy(defaultIndex = Some(index)))

  /** Marks every invalid field, or saves the addresses and closes the editor. */
  def save(edit: Edit): UIO[Unit] =
    val cmd =
      for
        billing    <- edit.billing.valid
        deliveries <- ZIO.foreach(edit.deliveries)(_.valid)
      yield (billing, deliveries)
    edit.form.submit(cmd) { (billing, deliveries) =>
      val default = edit.defaultIndex.filter(deliveries.indices.contains).orElse(Option.when(deliveries.nonEmpty)(0))
      state.updateMyAddresses(billing, deliveries, default).flatMap(ZIO.when(_)(cancel).unit)
    }

  private def change(f: Edit => Edit): UIO[Unit] = editing.update(_.map(f))

  private def newFields: UIO[AddressFields] =
    lastId.updateAndGet(_ + 1).map(n => AddressFields(s"account-address-$n"))

  private def fieldsOf(address: Address): UIO[AddressFields] = newFields.tap(_.load(address))

  // ── View ───────────────────────────────────────────────────────────────────

  def view(customer: CustomerView)(using i18n: AppI18n[Language]): UI =
    // After a sign-out the next customer must not see the edit of the previous one.
    editing.signal.map(_.filter(_.customerId == customer.id)).render {
      case Some(edit) =>
        Card(
          _.title(i18n.t("account-addresses-title")),
          _.footer(
            FormLayout.actions(
              Button(i18n.t("account-save-addresses"))(
                _.primary,
                _.busy <-- edit.form.busy,
                onClick.run(save(edit))
              ),
              Button(i18n.t("account-cancel-edit"))(onClick.run(cancel))
            )
          )
        )(editor(edit))
      case None =>
        Card(
          _.title(i18n.t("account-addresses-title")),
          _.actions(
            Button(i18n.t("account-edit-addresses"))(_.small, _.icon := Icon.Pencil, onClick.run(start(customer)))
          )
        )(saved(customer))
    }

  private def saved(customer: CustomerView)(using i18n: AppI18n[Language]): UI =
    Facts()(
      Fact(i18n.t("account-billing-address"))(OrderCard.formatAddress(customer.billingAddress)),
      Fact(i18n.t("account-delivery-addresses"))(
        if customer.shippingAddresses.isEmpty then span(cls := "mp-muted", i18n.t("account-delivery-as-billing"))
        else
          div(
            cls := "mp-stack-sm",
            customer.shippingAddresses.zipWithIndex.map { (address, index) =>
              val isDefault =
                customer.defaultShippingIndex.contains(index) || (customer.defaultShippingIndex.isEmpty && index == 0)
              div(
                cls := "mp-row-wrap",
                span(OrderCard.formatAddress(address)),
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
      Card(_.section, _.title(i18n.t("account-billing-address")))(edit.billing.view("billing")),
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
    Card(
      _.section,
      _.title(s"#${index + 1}"),
      _.active := isDefault,
      _.actions(
        UI.fragment(
          if isDefault then defaultBadge
          else Button(i18n.t("account-set-default"))(_.ghost, _.small, onClick.run(makeDefault(index))),
          Button(i18n.t("account-remove-address"))(
            _.danger,
            _.small,
            _.spoken <-- i18n.t("account-remove-address").map(label => s"$label #${index + 1}"),
            onClick.run(removeDelivery(index))
          )
        )
      )
    )(fields.view("shipping"))

  private def defaultBadge(using i18n: AppI18n[Language]): UI =
    Badge(i18n.t("account-default-badge"))(_.tone := Tone.Info)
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
