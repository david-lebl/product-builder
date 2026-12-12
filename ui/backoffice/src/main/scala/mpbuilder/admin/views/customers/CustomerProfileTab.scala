package mpbuilder.admin.views.customers

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.admin.state.BackofficeState
import mpbuilder.admin.views.customers.CustomerDrafts.*
import mpbuilder.admin.views.customers.CustomerUi.*
import mpbuilder.customers.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.{ConfirmDialog, Controls, Icons}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Profile tab: Company, Contacts, Addresses and Tags cards, each with its own Edit button and inline editor.
  *
  * Only one section is edited at a time. The editing section lives in `editingRef` (rarely changes, part of the
  * parent render) while the keystroke-level draft lives in `draftRef`, rendered locally so typing only re-renders
  * the open form.
  */
private[views] object CustomerProfileTab:

  final case class Refs(
      editing: Ref[Option[(CustomerId, Section)]],
      draft: Ref[Option[ProfileDraft]]
  )

  def render(
      state: BackofficeState,
      c: CustomerView,
      allCustomers: List[CustomerView],
      editing: Option[Section],
      refs: Refs,
      dialog: ConfirmDialog.Handle,
      canManage: Boolean,
      lang: Language
  ): UI =
    val isCs             = lang == Language.Cs
    val b2b              = c.segment.isB2b
    val owners           = emailOwners(allCustomers, except = Some(c.id))
    val canEdit          = canManage && c.status != CustomerStatus.Deactivated
    def t(k: String): UI = span(state.i18n.t(k))

    def startEdit(sec: Section, f: ProfileDraft => ProfileDraft = identity): IO[Unit] =
      refs.draft.set(Some(f(ProfileDraft.from(c, sec)))).flatMap(_ => refs.editing.set(Some(c.id -> sec)))

    val closeEdit: IO[Unit] = refs.draft.set(None).flatMap(_ => refs.editing.set(None))

    def save(cmd: UpdateCustomerProfileCmd): IO[Unit] =
      state.updateCustomerProfile(cmd).flatMap(ok => if ok then closeEdit else IO.unit)

    def confirmSave(title: String, message: String, confirmLabel: String, cmd: UpdateCustomerProfileCmd): IO[Unit] =
      dialog.open(
        ConfirmDialog.Config(
          title = title,
          message = message,
          confirmLabel = confirmLabel,
          cancelLabel = if isCs then "Zrušit" else "Cancel",
          tone = ConfirmDialog.DialogTone.Danger,
          onConfirm = _ => state.updateCustomerProfile(cmd).void
        )
      )

    /** Re-reads the company from ARES by the typed IČO / DIČ: fills name and VAT id (the address lives in its own
      * section), the outcome is reported as a toast.
      */
    def fillFromRegistry(regNo: String, upd: (ProfileDraft => ProfileDraft) => IO[Unit]): IO[Unit] =
      state.lookupCompany(regNo).value.attempt.flatMap {
        case Right(Right(co)) =>
          for
            _ <- upd(
              _.copy(
                companyName = co.legalName.value,
                regNo = co.registrationNumber.value,
                vatId = co.vatId.map(_.value).getOrElse("")
              )
            )
            key = if co.active then "company-lookup-found" else "company-lookup-found-inactive"
            msg <- state.i18n.now(key, Map("name" -> co.legalName.value))
            _   <- state.showToast(msg)
          yield ()
        case Right(Left(err)) =>
          val msg = err match
            case CompanyLookupError.NotFound(ico) => state.i18n.now("company-lookup-not-found", Map("ico" -> ico))
            case _: CompanyLookupError.InvalidIdentifier   => state.i18n.now("company-lookup-invalid")
            case _: CompanyLookupError.NotResolvable       => state.i18n.now("company-lookup-person-dic")
            case _: CompanyLookupError.RegistryUnavailable => state.i18n.now("company-lookup-unavailable")
          msg.flatMap(state.showToast)
        case Left(ex) => state.showToast(Option(ex.getMessage).getOrElse("ARES lookup failed"))
      }

    /** Edit button in a card header — hidden while any section is being edited. */
    def editButton(sec: Section): UI =
      if canEdit && editing.isEmpty then iconAction(Icon.Pencil, t("adm-cust-edit"), startEdit(sec)) else UI.empty

    /** Locally-rendered editor for one section (re-renders on each keystroke without touching the rest of the page). */
    def editor(sec: Section)(body: (ProfileDraft, Errors, (ProfileDraft => ProfileDraft) => IO[Unit]) => UI): UI =
      refs.draft.render {
        case Some(d) if d.customerId == c.id && d.section == sec =>
          val errs                                           = validateProfile(d, c.segment, owners, isCs)
          val shown                                          = if d.showErrors then errs else Map.empty[String, String]
          def upd(f: ProfileDraft => ProfileDraft): IO[Unit] = refs.draft.set(Some(f(d)))
          div(
            cls := "mp-stack-md",
            if d.showErrors then errorSummary(errs.values, lang) else UI.empty,
            body(d, shown, upd),
            formActions(
              t("adm-cust-save"),
              t("adm-cat-cancel"),
              if errs.nonEmpty then upd(_.copy(showErrors = true)) else save(profileCmd(d, c)),
              closeEdit
            )
          )
        case _ => UI.empty
      }

    def contactFields(prefix: String, cd: ContactDraft, errs: Errors, set: ContactDraft => IO[Unit]): UI =
      div(
        cls := "mp-field-row",
        field(
          t("adm-cust-f-first"),
          cd.firstName,
          v => set(cd.copy(firstName = v)),
          errs.get(s"$prefix.firstName"),
          required = true
        ),
        field(
          t("adm-cust-f-last"),
          cd.lastName,
          v => set(cd.copy(lastName = v)),
          errs.get(s"$prefix.lastName"),
          required = true
        ),
        field(
          t("adm-cust-f-email"),
          cd.email,
          v => set(cd.copy(email = v)),
          errs.get(s"$prefix.email"),
          required = true,
          kind = FieldKind.Email
        ),
        field(
          t("adm-cust-f-phone"),
          cd.phone,
          v => set(cd.copy(phone = v)),
          kind = FieldKind.Phone,
          placeholder = "+420 601 234 567"
        ),
        field(
          t("adm-cust-f-role"),
          cd.roleTitle,
          v => set(cd.copy(roleTitle = v)),
          placeholder = if isCs then "Např. nákup" else "e.g. Purchasing"
        )
      )

    def addressFields(prefix: String, a: AddressDraft, errs: Errors, set: AddressDraft => IO[Unit]): UI =
      div(
        cls := "mp-field-row",
        field(
          t("adm-cust-f-street"),
          a.street,
          v => set(a.copy(street = v)),
          errs.get(s"$prefix.street"),
          required = true
        ),
        field(t("adm-cust-f-city"), a.city, v => set(a.copy(city = v)), errs.get(s"$prefix.city"), required = true),
        field(
          t("adm-cust-f-postal"),
          a.postalCode,
          v => set(a.copy(postalCode = v)),
          errs.get(s"$prefix.postalCode"),
          required = true
        ),
        field(
          t("adm-cust-f-country"),
          a.countryCode,
          v => set(a.copy(countryCode = v)),
          errs.get(s"$prefix.countryCode"),
          required = true,
          placeholder = "CZ"
        )
      )

    // ── Company ──────────────────────────────────────────────────────────────
    val companyCard: UI =
      if !b2b then UI.empty
      else
        val isEditing = editing.contains(Section.Company)
        sectionCard(
          Icon.Building,
          t("adm-cust-sec-company"),
          if isEditing then UI.empty else editButton(Section.Company),
          isEditing
        )(
          if isEditing then
            editor(Section.Company) { (d, errs, upd) =>
              div(
                cls := "mp-stack-sm",
                div(
                  cls := "mp-field-row",
                  field(
                    t("adm-cust-f-regno"),
                    d.regNo,
                    v => upd(_.copy(regNo = v)),
                    errs.get("regNo"),
                    required = true
                  ),
                  field(
                    t("adm-cust-f-company"),
                    d.companyName,
                    v => upd(_.copy(companyName = v)),
                    errs.get("companyName"),
                    required = true
                  ),
                  field(
                    t("adm-cust-f-vat"),
                    d.vatId,
                    v => upd(_.copy(vatId = v)),
                    errs.get("vatId"),
                    placeholder = "CZ12345601"
                  )
                ),
                div(
                  flexDirection.row,
                  alignItems := "center",
                  gap        := "8px",
                  button(
                    cls := "mp-btn mp-btn-ghost mp-btn-sm",
                    onClick.run(fillFromRegistry(d.regNo, upd)),
                    Icons(Icon.Search, 14),
                    t("company-lookup-button")
                  ),
                  span(cls := "mp-small", t("company-lookup-hint"))
                )
              )
            }
          else
            c.company match
              case Some(comp) =>
                div(
                  cls := "mp-cust-kv",
                  kv(t("adm-cust-f-company"), comp.legalName.value),
                  kv(t("adm-cust-f-regno"), comp.registrationNumber.value),
                  kv(t("adm-cust-f-vat"), comp.vatId.map(_.value).getOrElse("—"))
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
              iconAction(
                Icon.Plus,
                t("adm-cust-add-contact-short"),
                startEdit(Section.Contacts, d => d.copy(extras = d.extras :+ ContactDraft.empty))
              )
            else UI.empty,
            editButton(Section.Contacts)
          )

      def contactRow(cp: ContactPerson, primary: Boolean, actions: UI): UI =
        div(
          cls := (if primary then "mp-cust-contact mp-cust-contact-primary" else "mp-cust-contact"),
          Controls.avatar(personName(cp), "sm"),
          div(
            flexDirection.column,
            gap      := "2px",
            minWidth := "0px",
            flexGrow := "1",
            div(
              cls      := "mp-row-xs",
              flexWrap := "wrap",
              span(fontWeight := ("700"), color := ink, personName(cp)),
              if primary then badge(if isCs then "Hlavní kontakt" else "Primary", BadgeTone.Brand) else UI.empty,
              cp.roleTitle.map(r => badge(r.value, BadgeTone.Neutral)).getOrElse(UI.empty)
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

      sectionCard(Icon.Users, t("adm-cust-contacts-title"), headActions, isEditing)(
        if isEditing then
          editor(Section.Contacts) { (d, errs, upd) =>
            div(
              cls := "mp-stack-md",
              div(
                cls := "mp-stack-sm",
                span(cls := "mp-label", if isCs then "Hlavní kontaktní osoba" else "Primary contact"),
                contactFields("primary", d.primary, errs, cd => upd(_.copy(primary = cd)))
              ),
              if b2b then
                div(
                  cls := "mp-stack-sm",
                  UI.fragment(d.extras.zipWithIndex.map { case (cd, i) =>
                    div(
                      cls := "mp-cust-subform",
                      div(
                        cls := "mp-row-between",
                        span(cls := "mp-label", s"${if isCs then "Další kontakt" else "Contact"} #${i + 2}"),
                        iconAction(
                          Icon.Trash,
                          t("adm-cust-remove"),
                          upd(dd => dd.copy(extras = dd.extras.patch(i, Nil, 1))),
                          "mp-btn-ghost mp-cust-danger"
                        )
                      ),
                      contactFields(s"extras.$i", cd, errs, nc => upd(dd => dd.copy(extras = dd.extras.updated(i, nc))))
                    )
                  }*),
                  div(
                    cls := "mp-row-sm",
                    iconAction(
                      Icon.Plus,
                      t("adm-cust-add-contact-short"),
                      upd(dd => dd.copy(extras = dd.extras :+ ContactDraft.empty)),
                      "mp-btn-secondary"
                    )
                  )
                )
              else
                emptyHint(if isCs then "Účet jednotlivce má jedinou kontaktní osobu."
                else "Individual accounts have a single contact person.")
            )
          }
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
                      button(
                        cls := "mp-btn mp-btn-ghost mp-btn-sm mp-cust-card-btn",
                        onClick.run(promoteContactCmd(c, i).map(save).getOrElse(IO.unit)),
                        Icons(Icon.Star, 13),
                        t("adm-cust-make-primary")
                      ),
                      button(
                        cls        := "mp-icon-btn mp-icon-btn-sm mp-cust-danger",
                        aria.label := (if isCs then s"Odebrat ${personName(cp)}" else s"Remove ${personName(cp)}"),
                        onClick.run(
                          confirmSave(
                            if isCs then "Odebrat kontaktní osobu" else "Remove contact person",
                            if isCs then s"Odebrat „${personName(cp)}“ z kontaktů účtu?"
                            else s"Remove “${personName(cp)}” from this account's contacts?",
                            if isCs then "Odebrat" else "Remove",
                            removeContactCmd(c, i)
                          )
                        ),
                        Icons(Icon.Trash, 14)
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
            iconAction(
              Icon.Plus,
              t("adm-cust-add-address"),
              startEdit(Section.Addresses, d => d.copy(shipping = d.shipping :+ AddressDraft.empty))
            ),
            editButton(Section.Addresses)
          )
      sectionCard(Icon.Truck, t("adm-cust-sec-addresses"), headActions, isEditing)(
        if isEditing then
          editor(Section.Addresses) { (d, errs, upd) =>
            div(
              cls := "mp-stack-md",
              div(
                cls := "mp-stack-sm",
                span(cls := "mp-label", t("adm-cust-billing")),
                addressFields("billing", d.billing, errs, a => upd(_.copy(billing = a)))
              ),
              div(
                cls := "mp-stack-sm",
                span(cls := "mp-label", t("adm-cust-shipping")),
                UI.fragment(d.shipping.zipWithIndex.map { case (a, i) =>
                  val isDef = d.defaultShipping == i
                  div(
                    cls := "mp-cust-subform",
                    div(
                      cls      := "mp-row-between",
                      flexWrap := "wrap",
                      div(
                        cls := "mp-row-xs",
                        span(cls := "mp-label", s"#${i + 1}"),
                        if isDef then badge(if isCs then "Výchozí" else "Default", BadgeTone.Emerald)
                        else
                          button(
                            cls := "mp-btn mp-btn-ghost mp-btn-sm mp-cust-card-btn",
                            onClick.run(upd(_.copy(defaultShipping = i))),
                            t("adm-cust-set-default")
                          )
                      ),
                      iconAction(
                        Icon.Trash,
                        t("adm-cust-remove"),
                        upd(dd =>
                          dd.copy(
                            shipping = dd.shipping.patch(i, Nil, 1),
                            defaultShipping = if i < dd.defaultShipping then dd.defaultShipping - 1
                            else if i == dd.defaultShipping then 0
                            else dd.defaultShipping
                          )
                        ),
                        "mp-btn-ghost mp-cust-danger"
                      )
                    ),
                    addressFields(
                      s"shipping.$i",
                      a,
                      errs,
                      na => upd(dd => dd.copy(shipping = dd.shipping.updated(i, na)))
                    )
                  )
                }*),
                div(
                  cls := "mp-row-sm",
                  iconAction(
                    Icon.Plus,
                    t("adm-cust-add-address"),
                    upd(dd => dd.copy(shipping = dd.shipping :+ AddressDraft.empty)),
                    "mp-btn-secondary"
                  ),
                  if d.shipping.isEmpty then
                    span(
                      cls := "mp-small",
                      if isCs then "Bez doručovací adresy se použije fakturační."
                      else "Without a delivery address, the billing address is used."
                    )
                  else UI.empty
                )
              )
            )
          }
        else
          div(
            cls := "mp-stack-sm",
            div(
              cls := "mp-cust-address",
              span(cls      := "mp-label", t("adm-cust-billing")),
              span(fontSize := "13px", color := ink, formatAddress(c.billingAddress))
            ),
            div(
              cls := "mp-stack-xs",
              span(cls := "mp-label", t("adm-cust-shipping")),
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
                       if isDef then badge(if isCs then "Výchozí" else "Default", BadgeTone.Emerald)
                       else if canEdit && editing.isEmpty then
                         button(
                           cls := "mp-btn mp-btn-ghost mp-btn-sm mp-cust-card-btn",
                           onClick.run(save(setDefaultShippingCmd(c, i))),
                           t("adm-cust-set-default")
                         )
                       else UI.empty,
                       if canEdit && editing.isEmpty then
                         button(
                           cls        := "mp-icon-btn mp-icon-btn-sm mp-cust-danger",
                           aria.label := (if isCs then "Odebrat adresu" else "Remove address"),
                           onClick.run(
                             confirmSave(
                               if isCs then "Odebrat doručovací adresu" else "Remove delivery address",
                               if isCs then s"Odebrat adresu „${formatAddress(addr)}“?"
                               else s"Remove address “${formatAddress(addr)}”?",
                               if isCs then "Odebrat" else "Remove",
                               removeShippingCmd(c, i)
                             )
                           ),
                           Icons(Icon.Trash, 14)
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
      sectionCard(
        Icon.Tag,
        t("adm-cust-sec-tags"),
        if isEditing then UI.empty else editButton(Section.Tags),
        isEditing
      )(
        if isEditing then
          editor(Section.Tags) { (d, _, upd) =>
            field(
              t("adm-cust-f-tags"),
              d.tags,
              v => upd(_.copy(tags = v)),
              placeholder = if isCs then "vip, pravidelný, agentura" else "vip, recurring, reseller",
              hint = Some(if isCs then "Oddělte štítky čárkou." else "Separate tags with commas.")
            )
          }
        else if c.tags.isEmpty then emptyHint(if isCs then "Bez štítků." else "No tags.")
        else div(cls := "mp-row-wrap", c.tags.toList.sorted.map(tag => badge(tag, BadgeTone.Neutral)))
      )

    div(cls := "mp-stack-md", companyCard, contactsCard, addressesCard, tagsCard)

  private def kv(k: UI, v: String): UI =
    div(
      cls := "mp-cust-kv-item",
      span(cls      := "mp-small", k),
      span(fontSize := "13px", fontWeight := ("600"), color := ink, v)
    )

end CustomerProfileTab
