package mpbuilder.admin.views.customers

import com.raquo.laminar.api.L.{Button as _, Span as _, *, given}
import zio.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.admin.state.BackofficeState
import mpbuilder.admin.views.customers.CustomerDrafts.*
import mpbuilder.admin.views.customers.CustomerUi.*
import mpbuilder.customers.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{
  Avatar,
  Badge,
  Button,
  ButtonTone,
  Card,
  ConfirmDialog,
  Fact,
  Facts,
  IconButton,
  Icons,
  Tone
}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Profile tab: Company, Contacts, Addresses and Tags cards, each with its own Edit button and inline editor.
  *
  * Only one section is edited at a time, with the forms of the page's [[ProfileEditor]].
  */
private[views] object CustomerProfileTab:

  def render(
      state: BackofficeState,
      c: CustomerView,
      editing: Option[Section],
      editor: ProfileEditor,
      dialog: ConfirmDialog.Handle,
      canManage: Boolean,
      lang: Language
  ): UI =
    val isCs    = lang == Language.Cs
    val b2b     = c.segment.isB2b
    val canEdit = canManage && c.status != CustomerStatus.Deactivated
    val t       = state.i18n.t(_: String)

    def save(cmd: UpdateCustomerProfileCmd): UIO[Unit] = state.updateCustomerProfile(cmd).unit

    def confirmSave(title: String, message: String, confirmLabel: String, cmd: UpdateCustomerProfileCmd): UIO[Unit] =
      dialog.open(
        ConfirmDialog.Config(
          title = title,
          message = message,
          confirmLabel = confirmLabel,
          cancelLabel = if isCs then "Zrušit" else "Cancel",
          tone = ButtonTone.Danger,
          onConfirm = _ => save(cmd)
        )
      )

    def smallButton(icon: Icon, key: String)(onPress: => UIO[Unit]): UI =
      Button(state.i18n.t(key))(_.ghost, _.extraSmall, _.icon := icon, onClick.run(onPress))

    /** Edit button in a card header — hidden while any section is being edited. */
    def editButton(sec: Section): UI =
      if canEdit && editing.isEmpty then smallButton(Icon.Pencil, "adm-cust-edit")(editor.open(c, sec))
      else UI.empty

    // ── Company ──────────────────────────────────────────────────────────────
    val companyCard: UI =
      if !b2b then UI.empty
      else
        val isEditing = editing.contains(Section.Company)
        Card(
          _.section,
          _.icon := Icon.Building,
          _.title(t("adm-cust-sec-company")),
          _.actions(editButton(Section.Company)),
          _.active := isEditing
        )(
          if isEditing then editor.ui(Section.Company)
          else
            c.company match
              case Some(comp) =>
                Facts(_.columns := 3)(
                  Fact(t("adm-cust-f-company"))(comp.legalName.value),
                  Fact(t("adm-cust-f-regno"))(comp.registrationNumber.value),
                  Fact(t("adm-cust-f-vat"))(comp.vatId.map(_.value).getOrElse("—"))
                )
              case None => emptyHint(if isCs then "Firemní údaje chybí." else "Company details missing.")
        )

    // ── Contacts ─────────────────────────────────────────────────────────────
    val contactsCard: UI =
      val isEditing   = editing.contains(Section.Contacts)
      val headActions =
        if isEditing || !canEdit || editing.nonEmpty then UI.empty
        else
          UI.fragment(
            if b2b then
              smallButton(Icon.Plus, "adm-cust-add-contact-short")(
                editor.open(c, Section.Contacts) *> editor.addContact
              )
            else UI.empty,
            editButton(Section.Contacts)
          )

      def contactRow(cp: ContactPerson, primary: Boolean, actions: UI): UI =
        div(
          cls := (if primary then "mp-cust-contact mp-cust-contact-primary" else "mp-cust-contact"),
          Avatar(personName(cp))(_.small),
          div(
            flexDirection.column,
            gap      := "2px",
            minWidth := "0px",
            flex     := "1 1 180px",
            div(
              cls      := "mp-row-xs",
              flexWrap := "wrap",
              span(fontWeight := ("700"), color := ink, personName(cp)),
              if primary then Badge(if isCs then "Hlavní kontakt" else "Primary")(_.tone := Tone.Info) else UI.empty,
              cp.roleTitle.map(r => Badge(r.value)()).getOrElse(UI.empty)
            ),
            div(
              cls      := "mp-row-xs",
              flexWrap := "wrap",
              span(color := inkMuted, Icons(Icon.Mail, 12)),
              span(cls   := "mp-small", cp.email.value),
              cp.phone
                .map(ph =>
                  UI.fragment(
                    span(color := inkMuted, margin := "0px 0px 0px 6px", Icons(Icon.Phone, 12)),
                    span(cls   := "mp-small", ph.value)
                  )
                )
                .getOrElse(UI.empty)
            )
          ),
          div(cls := "mp-row-xs", flexShrink := "0", flexWrap := "wrap", actions)
        )

      Card(
        _.section,
        _.icon := Icon.Users,
        _.title(t("adm-cust-contacts-title")),
        _.actions(headActions),
        _.active := isEditing
      )(
        if isEditing then editor.ui(Section.Contacts)
        else
          div(
            cls := "mp-stack-sm",
            contactRow(c.contact, primary = true, UI.empty),
            UI.fragment(
              c.additionalContacts.zipWithIndex.map { case (cp, i) =>
                contactRow(
                  cp,
                  primary = false,
                  if canEdit && editing.isEmpty then
                    UI.fragment(
                      smallButton(Icon.Star, "adm-cust-make-primary")(
                        ZIO.foreachDiscard(promoteContactCmd(c, i))(save)
                      ),
                      IconButton(
                        Icon.Trash,
                        if isCs then s"Odebrat ${personName(cp)}" else s"Remove ${personName(cp)}"
                      )(
                        _.danger,
                        _.small,
                        onClick.run(
                          confirmSave(
                            if isCs then "Odebrat kontaktní osobu" else "Remove contact person",
                            if isCs then s"Odebrat „${personName(cp)}“ z kontaktů účtu?"
                            else s"Remove “${personName(cp)}” from this account's contacts?",
                            if isCs then "Odebrat" else "Remove",
                            removeContactCmd(c, i)
                          )
                        )
                      )
                    )
                  else UI.empty
                )
              }*
            ),
            if b2b && c.additionalContacts.isEmpty then
              emptyHint(if isCs then "Žádné další kontaktní osoby." else "No additional contact persons yet.")
            else UI.empty
          )
      )

    // ── Addresses ────────────────────────────────────────────────────────────
    val addressesCard: UI =
      val isEditing   = editing.contains(Section.Addresses)
      val headActions =
        if isEditing || !canEdit || editing.nonEmpty then UI.empty
        else
          UI.fragment(
            smallButton(Icon.Plus, "adm-cust-add-address")(
              editor.open(c, Section.Addresses) *> editor.addAddress
            ),
            editButton(Section.Addresses)
          )
      Card(
        _.section,
        _.icon := Icon.Truck,
        _.title(t("adm-cust-sec-addresses")),
        _.actions(headActions),
        _.active := isEditing
      )(
        if isEditing then editor.ui(Section.Addresses)
        else
          Facts()(
            Fact(t("adm-cust-billing"))(formatAddress(c.billingAddress)),
            Fact(t("adm-cust-shipping"))(
              (if c.shippingAddresses.isEmpty then
                 emptyHint(if isCs then "Žádné doručovací adresy — použije se fakturační adresa."
                 else "No delivery addresses — billing address is used.")
               else
                 UI.fragment(c.shippingAddresses.zipWithIndex.map { case (addr, i) =>
                   val isDef = c.defaultShippingIndex.getOrElse(0) == i
                   div(
                     cls := "mp-cust-address-row",
                     span(fontSize := "13px", color := ink, flexGrow := "1", minWidth := "0px", formatAddress(addr)),
                     div(
                       cls        := "mp-row-xs",
                       flexShrink := "0",
                       if isDef then Badge(if isCs then "Výchozí" else "Default")(_.tone := Tone.Success)
                       else if canEdit && editing.isEmpty then
                         Button(state.i18n.t("adm-cust-set-default"))(
                           _.ghost,
                           _.extraSmall,
                           onClick.run(save(setDefaultShippingCmd(c, i)))
                         )
                       else UI.empty,
                       if canEdit && editing.isEmpty then
                         IconButton(Icon.Trash, if isCs then "Odebrat adresu" else "Remove address")(
                           _.danger,
                           _.small,
                           onClick.run(
                             confirmSave(
                               if isCs then "Odebrat doručovací adresu" else "Remove delivery address",
                               if isCs then s"Odebrat adresu „${formatAddress(addr)}“?"
                               else s"Remove address “${formatAddress(addr)}”?",
                               if isCs then "Odebrat" else "Remove",
                               removeShippingCmd(c, i)
                             )
                           )
                         )
                       else UI.empty
                     )
                   )
                 }*)
              )
            )
          )
      )

    // ── Tags ─────────────────────────────────────────────────────────────────
    val tagsCard: UI =
      val isEditing = editing.contains(Section.Tags)
      Card(
        _.section,
        _.icon := Icon.Tag,
        _.title(t("adm-cust-sec-tags")),
        _.actions(editButton(Section.Tags)),
        _.active := isEditing
      )(
        if isEditing then editor.ui(Section.Tags)
        else if c.tags.isEmpty then emptyHint(if isCs then "Bez štítků." else "No tags.")
        else div(cls := "mp-row-wrap", c.tags.toList.sorted.map(tag => Badge(tag)()))
      )

    div(cls := "mp-stack-md", companyCard, contactsCard, addressesCard, tagsCard)

end CustomerProfileTab
