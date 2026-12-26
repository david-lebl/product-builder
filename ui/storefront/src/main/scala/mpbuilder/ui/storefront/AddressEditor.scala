package mpbuilder.ui.storefront

import kyo.*
import kyo.UI.*
import kyo.Style.{Prop as _, *}
import mpbuilder.customers.CustomerView
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.SignalOps.prompt
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.shared.components.CommonComponents.*

/** The account's billing address and delivery addresses: shown, or edited together in one form. */
final class AddressEditor private (
    state: StorefrontState,
    /** The running edit; `None` shows the saved addresses. */
    val editing: SignalRef[Option[AddressEditor.Edit]],
    nextId: AtomicInt
):
  import AddressEditor.Edit

  def start(customer: CustomerView): Unit < Sync =
    for
      billing    <- fieldsOf(customer.billingAddress)
      deliveries <- Kyo.foreach(customer.shippingAddresses)(fieldsOf)
      _          <- show(customer.id, billing, deliveries.toList, customer.defaultShippingIndex)
    yield ()

  def cancel: Unit < Sync = editing.set(None)

  def addDelivery(edit: Edit): Unit < Sync =
    newFields.map(added =>
      show(edit.customerId, edit.billing, edit.deliveries :+ added, edit.defaultIndex.orElse(Some(0)))
    )

  def removeDelivery(edit: Edit, index: Int): Unit < Sync =
    val remaining = edit.deliveries.patch(index, Nil, 1)
    val default   = edit.defaultIndex match
      case Some(d) if d == index => Option.when(remaining.nonEmpty)(0)
      case Some(d) if d > index  => Some(d - 1)
      case other                 => other
    show(edit.customerId, edit.billing, remaining, default)

  def makeDefault(edit: Edit, index: Int): Unit < Sync = editing.set(Some(edit.copy(defaultIndex = Some(index))))

  /** Marks every invalid field, or saves in the background and closes the editor. */
  def save(edit: Edit): Unit < Async =
    val command =
      for
        billing    <- edit.billing.valid
        deliveries <- Kyo.foreach(edit.deliveries)(_.valid)
      yield (billing, deliveries.toList)
    edit.form.submit(command) { (billing, deliveries) =>
      val default = edit.defaultIndex.filter(deliveries.indices.contains).orElse(Option.when(deliveries.nonEmpty)(0))
      state.updateMyAddresses(billing, deliveries, default).map(saved => if saved then cancel else Kyo.unit)
    }

  /** A form's fields are fixed, so an added or removed address starts a new one over the same fields. */
  private def show(
      customerId: CustomerId,
      billing: AddressFields,
      deliveries: List[AddressFields],
      defaultIndex: Option[Int]
  ): Unit < Sync =
    Form
      .init(state.loaders)((billing.all ++ deliveries.flatMap(_.all))*)
      .map(form => editing.set(Some(Edit(customerId, billing, deliveries, defaultIndex, form))))

  private def newFields: AddressFields < Sync =
    nextId.incrementAndGet.map(n => AddressFields.init(s"account-address-$n"))

  private def fieldsOf(address: Address): AddressFields < Sync =
    newFields.map(fields => fields.load(address).andThen(fields))

  // ── View ───────────────────────────────────────────────────────────────────

  def render(customer: CustomerView)(using i18n: AppI18n[Language]): UI =
    editing.combineLatest(i18n.language).prompt.render { (current, lang) =>
      val isCs = lang == Language.Cs
      div.cssClass("mp-card")(
        current.filter(_.customerId == customer.id) match
          case Some(edit) =>
            UI.fragment(
              header(
                div.style(rowXs)(
                  Button(i18n.t("account-cancel-edit")).small.onClick(cancel).ui,
                  Button(i18n.t("account-save-addresses")).primary.small.busy(edit.form.busy).onClick(save(edit)).ui
                )
              ),
              editor(edit, isCs)
            )
          case None =>
            UI.fragment(
              header(Button(i18n.t("account-edit-addresses")).small.icon(Icon.Pencil).onClick(start(customer)).ui),
              saved(customer, isCs)
            )
      )
    }

  private def header(actions: UI)(using i18n: AppI18n[Language]): UI =
    div.style(rowBetween)(h2(i18n.t("account-addresses-title")).style(sectionTitle.margin(0.px)), actions)

  private def saved(customer: CustomerView, isCs: Boolean)(using i18n: AppI18n[Language]): UI =
    div.style(stackMd)(
      OrderCard.profileField(
        if isCs then "Fakturační adresa" else "Billing Address",
        OrderCard.formatAddress(customer.billingAddress)
      ),
      div.style(stackSm)(
        span(i18n.t("account-delivery-addresses")).style(smallText.fontWeight(FontWeight.w700)),
        if customer.shippingAddresses.isEmpty then
          span(if isCs then "Stejná jako fakturační adresa" else "Same as billing address").style(mutedText)
        else
          div.style(stackSm)(
            customer.shippingAddresses.zipWithIndex.map { case (address, index) =>
              val isDefault =
                customer.defaultShippingIndex.contains(index) || (customer.defaultShippingIndex.isEmpty && index == 0)
              div.style(
                Style.row
                  .justify(Justification.spaceBetween)
                  .align(Alignment.center)
                  .gap(8.px)
                  .padding(10.px, 12.px)
                  .rounded(10.px)
                  .bg(if isDefault then brandSoft else surfaceAlt)
                  .border(1.px, if isDefault then brandBorder else Palette.border)
              )(
                span(OrderCard.formatAddress(address))
                  .style(Style.fontSize(13.px).fontWeight(FontWeight.w600).color(ink)),
                if isDefault then reactiveBadge(i18n.t("account-default-badge"), BadgeTone.Brand) else UI.empty
              )
            }*
          )
      )
    )

  private def editor(edit: Edit, isCs: Boolean)(using i18n: AppI18n[Language]): UI =
    div.style(stackMd)(
      ErrorSummary(edit.form)(
        (edit.billing.labels(i18n.t("account-billing-address")) ++
          edit.deliveries.zipWithIndex.flatMap((fields, index) => fields.labels(s"#${index + 1}")))*
      ),
      div.style(stackSm.padding(12.px).rounded(10.px).bg(surfaceAlt).border(1.px, Palette.border))(
        span(i18n.t("account-billing-address")).style(labelStyle),
        edit.billing.ui("billing")
      ),
      div.style(stackSm)(
        div.style(rowBetween)(
          span(i18n.t("account-delivery-addresses")).style(labelStyle),
          Button(i18n.t("account-add-delivery")).small.onClick(addDelivery(edit)).ui
        ),
        if edit.deliveries.isEmpty then
          span(if isCs then "Žádné uložené doručovací adresy." else "No saved delivery addresses yet.").style(mutedText)
        else UI.fragment(edit.deliveries.zipWithIndex.map((fields, index) => delivery(edit, fields, index))*)
      )
    )

  private def delivery(edit: Edit, fields: AddressFields, index: Int)(using i18n: AppI18n[Language]): UI =
    val isDefault = edit.defaultIndex.contains(index)
    div.style(
      Style.column
        .gap(8.px)
        .padding(12.px)
        .rounded(10.px)
        .bg(if isDefault then brandSoft else surfaceAlt)
        .border(1.px, if isDefault then brandBorder else Palette.border)
    )(
      div.style(rowBetween)(
        div.style(rowXs)(
          span(s"#${index + 1}").style(Style.fontWeight(FontWeight.w700).fontSize(13.px)),
          if isDefault then reactiveBadge(i18n.t("account-default-badge"), BadgeTone.Brand)
          else Button(i18n.t("account-set-default")).ghost.small.onClick(makeDefault(edit, index)).ui
        ),
        Button(i18n.t("account-remove-address")).danger.small
          .spoken(i18n.t("account-remove-address").map(label => s"$label #${index + 1}"))
          .onClick(removeDelivery(edit, index))
          .ui
      ),
      fields.ui("shipping")
    )
end AddressEditor

object AddressEditor:

  /** @param customerId whose addresses these are: after a sign-out the next customer must not see them. */
  final case class Edit(
      customerId: CustomerId,
      billing: AddressFields,
      deliveries: List[AddressFields],
      defaultIndex: Option[Int],
      form: Form
  )

  def init(state: StorefrontState): AddressEditor < Sync =
    for
      editing <- Signal.initRef[Option[Edit]](None)
      ids     <- AtomicInt.init(0)
    yield new AddressEditor(state, editing, ids)
