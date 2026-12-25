package mpbuilder.admin.views.customers

import kyo.*
import kyo.UI.*
import kyo.Style.*
import mpbuilder.ui.kit.components.ButtonTone
import mpbuilder.admin.state.BackofficeState
import mpbuilder.admin.views.customers.CustomerDrafts.*
import mpbuilder.admin.views.customers.CustomerUi.*
import mpbuilder.customers.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.{Button, ConfirmDialog, Controls, FormLayout, IconButton, Icons, TextField}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Profile tab: Company, Contacts, Addresses and Tags cards, each with its own Edit button and inline editor.
  *
  * Only one section is edited at a time, on the fields of the page's [[ProfileEditor]].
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
    given AppI18n[Language] = state.i18n
    val isCs                = lang == Language.Cs
    val b2b                 = c.segment.isB2b
    val canEdit             = canManage && c.status != CustomerStatus.Deactivated
    val t                   = state.i18n.t(_: String)

    def save(cmd: UpdateCustomerProfileCmd): Unit < Async = state.updateCustomerProfile(cmd).unit

    def confirmSave(title: String, message: String, confirmLabel: String, cmd: UpdateCustomerProfileCmd): Unit < Async =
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

    def smallButton(icon: Icon, key: String): Button = Button(t(key)).ghost.extraSmall.icon(icon)

    /** Edit button in a card header — hidden while any section is being edited. */
    def editButton(sec: Section): UI =
      if canEdit && editing.isEmpty then smallButton(Icon.Pencil, "adm-cust-edit").onClick(editor.open(c, sec)).ui
      else UI.empty

    def sectionForm(sec: Section)(fields: UI*): UI =
      FormLayout.form(editor.submit(c, sec))(
        UI.fragment(fields*),
        FormLayout.actions(
          Button(t("adm-cust-save")).primary.small.submit.icon(Icon.Check).busy(editor.form(sec).busy).ui,
          Button(t("adm-cat-cancel")).ghost.small.onClick(editor.close).ui
        )
      )

    /** One entry of an editable list, with its Remove button. */
    def entry(title: UI, onRemove: => Unit < Async)(fields: UI): UI =
      div.cssClass("mp-cust-subform")(
        div.style(rowBetween.flexWrap(FlexWrap.wrap))(
          title,
          Button(t("adm-cust-remove")).danger.extraSmall.icon(Icon.Trash).onClick(onRemove).ui
        ),
        fields
      )

    // ── Company ──────────────────────────────────────────────────────────────
    val companyCard: UI =
      if !b2b then UI.empty
      else
        val isEditing = editing.contains(Section.Company)
        sectionCard(
          Icon.Building,
          span(t("adm-cust-sec-company")),
          if isEditing then UI.empty else editButton(Section.Company),
          isEditing
        )(
          if isEditing then sectionForm(Section.Company)(editor.company.ui)
          else
            c.company match
              case Some(comp) =>
                div.cssClass("mp-cust-kv")(
                  kv(span(t("adm-cust-f-company")), comp.legalName.value),
                  kv(span(t("adm-cust-f-regno")), comp.registrationNumber.value),
                  kv(span(t("adm-cust-f-vat")), comp.vatId.map(_.value).getOrElse("—"))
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
              smallButton(Icon.Plus, "adm-cust-add-contact-short")
                .onClick(editor.open(c, Section.Contacts).andThen(editor.addContact))
                .ui
            else UI.empty,
            editButton(Section.Contacts)
          )

      def contactRow(cp: ContactPerson, primary: Boolean, actions: UI): UI =
        div.cssClass(if primary then "mp-cust-contact mp-cust-contact-primary" else "mp-cust-contact")(
          Controls.avatar(personName(cp), "sm"),
          div.style(Style.column.gap(2.px).minWidth(0.px).flexGrow(1.0))(
            div.style(rowXs.flexWrap(FlexWrap.wrap))(
              span(personName(cp)).style(Style.fontWeight(FontWeight.w700).color(ink)),
              if primary then badge(if isCs then "Hlavní kontakt" else "Primary", BadgeTone.Brand) else UI.empty,
              cp.roleTitle.map(r => badge(r.value, BadgeTone.Neutral)).getOrElse(UI.empty)
            ),
            div.style(rowXs.flexWrap(FlexWrap.wrap))(
              span(Icons(Icon.Mail, 12)).style(Style.color(inkMuted)),
              span(cp.email.value).style(smallText),
              cp.phone
                .map(ph =>
                  UI.fragment(
                    span(Icons(Icon.Phone, 12)).style(Style.color(inkMuted).margin(0.px, 0.px, 0.px, 6.px)),
                    span(ph.value).style(smallText)
                  )
                )
                .getOrElse(UI.empty)
            )
          ),
          div.style(rowXs.flexShrink(0.0).flexWrap(FlexWrap.wrap))(actions)
        )

      sectionCard(Icon.Users, span(t("adm-cust-contacts-title")), headActions, isEditing)(
        if isEditing then
          sectionForm(Section.Contacts)(
            span(t("adm-cust-main-contact")).style(labelStyle),
            editor.primary.ui(withRole = Signal.initConst(true)),
            if b2b then
              UI.fragment(
                editor.extras.render(rows =>
                  UI.fragment(rows.zipWithIndex.map { (row, i) =>
                    entry(
                      span(s"${if isCs then "Další kontakt" else "Contact"} #${i + 2}").style(labelStyle),
                      editor.removeContact(row.key)
                    )(row.fields.ui(withRole = Signal.initConst(true)))
                  }*)
                ),
                div.style(rowSm)(
                  Button(t("adm-cust-add-contact-short")).extraSmall.icon(Icon.Plus).onClick(editor.addContact).ui
                )
              )
            else
              emptyHint(if isCs then "Účet jednotlivce má jedinou kontaktní osobu."
              else "Individual accounts have a single contact person.")
          )
        else
          div.style(stackSm)(
            contactRow(c.contact, primary = true, UI.empty),
            UI.fragment(
              c.additionalContacts.zipWithIndex.map { case (cp, i) =>
                contactRow(
                  cp,
                  primary = false,
                  if canEdit && editing.isEmpty then
                    UI.fragment(
                      Button(state.i18n.t("adm-cust-make-primary")).ghost.extraSmall
                        .icon(Icon.Star)
                        .onClick(promoteContactCmd(c, i).map(save).getOrElse(Kyo.unit))
                        .ui,
                      IconButton(
                        Icon.Trash,
                        if isCs then s"Odebrat ${personName(cp)}" else s"Remove ${personName(cp)}"
                      ).danger.small
                        .onClick(
                          confirmSave(
                            if isCs then "Odebrat kontaktní osobu" else "Remove contact person",
                            if isCs then s"Odebrat „${personName(cp)}“ z kontaktů účtu?"
                            else s"Remove “${personName(cp)}” from this account's contacts?",
                            if isCs then "Odebrat" else "Remove",
                            removeContactCmd(c, i)
                          )
                        )
                        .ui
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
            smallButton(Icon.Plus, "adm-cust-add-address")
              .onClick(editor.open(c, Section.Addresses).andThen(editor.addAddress))
              .ui,
            editButton(Section.Addresses)
          )
      sectionCard(Icon.Truck, span(t("adm-cust-sec-addresses")), headActions, isEditing)(
        if isEditing then
          sectionForm(Section.Addresses)(
            span(t("adm-cust-billing")).style(labelStyle),
            editor.billing.ui,
            span(t("adm-cust-shipping")).style(labelStyle),
            editor.shipping.render(rows =>
              UI.fragment(
                UI.fragment(rows.zipWithIndex.map { (row, i) =>
                  entry(
                    div.style(rowXs)(
                      span(s"#${i + 1}").style(labelStyle),
                      editor.defaultShipping.render { default =>
                        if default.contains(row.key) then
                          badge(if isCs then "Výchozí" else "Default", BadgeTone.Emerald)
                        else
                          Button(t("adm-cust-set-default")).ghost.extraSmall
                            .onClick(editor.defaultShipping.set(Some(row.key)))
                            .ui: UI
                      }
                    ),
                    editor.removeAddress(row.key)
                  )(row.fields.ui)
                }*),
                if rows.isEmpty then
                  span(if isCs then "Bez doručovací adresy se použije fakturační."
                  else "Without a delivery address, the billing address is used.").style(smallText)
                else UI.empty
              )
            ),
            div.style(rowSm)(
              Button(t("adm-cust-add-address")).extraSmall.icon(Icon.Plus).onClick(editor.addAddress).ui
            )
          )
        else
          div.style(stackSm)(
            div.cssClass("mp-cust-address")(
              span(t("adm-cust-billing")).style(labelStyle),
              span(formatAddress(c.billingAddress)).style(Style.fontSize(13.px).color(ink))
            ),
            div.style(stackXs)(
              span(t("adm-cust-shipping")).style(labelStyle),
              (if c.shippingAddresses.isEmpty then
                 emptyHint(if isCs then "Žádné doručovací adresy — použije se fakturační adresa."
                 else "No delivery addresses — billing address is used.")
               else
                 UI.fragment(c.shippingAddresses.zipWithIndex.map { case (addr, i) =>
                   val isDef = c.defaultShippingIndex.getOrElse(0) == i
                   div.cssClass("mp-cust-address-row")(
                     span(formatAddress(addr)).style(Style.fontSize(13.px).color(ink).flexGrow(1.0).minWidth(0.px)),
                     div.style(rowXs.flexShrink(0.0))(
                       if isDef then badge(if isCs then "Výchozí" else "Default", BadgeTone.Emerald)
                       else if canEdit && editing.isEmpty then
                         Button(state.i18n.t("adm-cust-set-default")).ghost.extraSmall
                           .onClick(save(setDefaultShippingCmd(c, i)))
                           .ui
                       else UI.empty,
                       if canEdit && editing.isEmpty then
                         IconButton(Icon.Trash, if isCs then "Odebrat adresu" else "Remove address").danger.small
                           .onClick(
                             confirmSave(
                               if isCs then "Odebrat doručovací adresu" else "Remove delivery address",
                               if isCs then s"Odebrat adresu „${formatAddress(addr)}“?"
                               else s"Remove address “${formatAddress(addr)}”?",
                               if isCs then "Odebrat" else "Remove",
                               removeShippingCmd(c, i)
                             )
                           )
                           .ui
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
      sectionCard(
        Icon.Tag,
        span(t("adm-cust-sec-tags")),
        if isEditing then UI.empty else editButton(Section.Tags),
        isEditing
      )(
        if isEditing then
          sectionForm(Section.Tags)(
            TextField(editor.tags, t("adm-cust-f-tags"))
              .placeholder(if isCs then "vip, pravidelný, agentura" else "vip, recurring, reseller")
              .help(t("adm-cust-f-tags-help"))
              .ui
          )
        else if c.tags.isEmpty then emptyHint(if isCs then "Bez štítků." else "No tags.")
        else div.style(rowWrap)(c.tags.toList.sorted.map(tag => badge(tag, BadgeTone.Neutral))*)
      )

    div.style(stackMd)(companyCard, contactsCard, addressesCard, tagsCard)

  private def kv(k: UI, v: String): UI =
    div.cssClass("mp-cust-kv-item")(
      span(k).style(smallText),
      span(v).style(Style.fontSize(13.px).fontWeight(FontWeight.w600).color(ink))
    )

end CustomerProfileTab
