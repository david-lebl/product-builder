package mpbuilder.admin.views

import com.raquo.laminar.api.L.{Button as _, *}
import mpbuilder.admin.state.{BackofficeState, StaffIssue}
import mpbuilder.admin.state.StaffIssue.refuse
import mpbuilder.backoffice.{BackofficeError, StoreDeliverySettingsView}
import mpbuilder.identity.{CreateStaffCmd, EmployeeRole, IdentityError, StaffMemberView}
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.{Button, FormLayout, NumberField, SelectField, TabBar, TextField}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.{Field, FieldIssue, Form, Rule}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.shared.form.DomainRules
import zio.*

/** Staff directory, pickup & courier settings and the bank accounts behind QR payments. */
object StaffSettingsView:

  private enum Tab derives CanEqual:
    case Staff, Delivery, Bank

  def render(state: BackofficeState): HtmlElement =
    given i18n: AppI18n[Language] = state.i18n
    val tab                       = VarRef(Tab.Staff)
    val staff                     = staffPage(state)
    val delivery                  = deliveryPage(state)
    val bank                      = bankPage(state)
    val tabCounts                 = state.staffMembers
      .combineLatest(state.deliverySettings)
      .map((members, settings) =>
        (members.size, settings.map(_.pickupLocations.size), settings.map(_.bankAccounts.size))
      )

    div(
      stackMd,
      width := "100%",
      div(
        stackXs,
        h1(
          margin     := "0",
          fontSize   := "24px",
          fontWeight := "800",
          color      := ink,
          child.text <-- i18n.t("adm-set-title")
        ),
        p(mutedText, margin := "0", child.text <-- i18n.t("adm-set-subtitle"))
      ),
      child <-- tab.signal.combineWithFn(
        tabCounts,
        i18n.t("adm-set-tab-staff"),
        i18n.t("adm-set-tab-delivery"),
        i18n.t("adm-set-tab-bank")
      ) { case (active, (staffCount, pickupCount, bankCount), staffLabel, deliveryLabel, bankLabel) =>
        TabBar.render[Tab](
          items = List(
            TabBar.TabItem(Tab.Staff, staffLabel, Some(staffCount)),
            TabBar.TabItem(Tab.Delivery, deliveryLabel, pickupCount),
            TabBar.TabItem(Tab.Bank, bankLabel, bankCount)
          ),
          active = active,
          onSelect = tab.set
        )
      },
      child <-- tab.signal.map {
        case Tab.Staff    => staff
        case Tab.Delivery => delivery
        case Tab.Bank     => bank
      }
    )

  private def entryRow(mods: Mod[HtmlElement]*): HtmlElement =
    div(
      rowBetween,
      flexWrap        := "wrap",
      padding         := "12px",
      borderRadius    := "10px",
      backgroundColor := surfaceAlt,
      border          := s"1px solid ${Palette.edge}",
      mods
    )

  /** Same text in both languages where only the English one was entered. */
  private def localized(en: String, cs: String): LocalizedString = LocalizedString(en, if cs.nonEmpty then cs else en)

  private val optionId: Rule[String, DeliveryOptionId] =
    Rule.fromValidation(DeliveryOptionId(_), FieldIssue.Required)

  // ── Staff ──────────────────────────────────────────────────────────────────

  private def staffPage(state: BackofficeState): HtmlElement =
    val i18n    = state.i18n
    val isAdmin = state.auth.mapDistinct(state.isAdmin)
    val newForm = newStaffForm(state)
    div(
      stackMd,
      child <-- isAdmin.map {
        case true  => newForm
        case false =>
          div(
            display.contents,
            child <-- i18n
              .t("adm-set-admin-required")
              .combineWithFn(i18n.t("adm-set-admin-required-text"))((title, text) =>
                alertBanner(BadgeTone.Amber, span(title), List(text))
              )
          )
      },
      div(
        cls := "mp-card",
        span(
          mutedText,
          hidden <-- state.staffMembers.mapDistinct(_.nonEmpty),
          child.text <-- i18n.t("adm-set-staff-hidden")
        ),
        div(
          stackSm,
          children <-- state.staffMembers.signal
            .combineWithFn(isAdmin)((members, admin) =>
              members.sortBy(_.employeeId.value).map(staffRow(state, _, admin))
            )
        )
      )
    )

  private def newStaffForm(state: BackofficeState): HtmlElement =
    given i18n: AppI18n[Language] = state.i18n
    val name                      = Field("staff-new-name", "", DomainRules.nonEmpty)
    val email                     = Field("staff-new-email", "", DomainRules.email)
    val password                  = Field("staff-new-password", "staff1234", DomainRules.nonEmpty)
    val role                      = VarRef[EmployeeRole](EmployeeRole.Operator)
    val form                      = Form(name, email, password)

    def refused(error: BackofficeError): UIO[Unit] = error match
      case BackofficeError.IdentityFailure(IdentityError.CredentialAlreadyExists(_)) =>
        email.reject(StaffIssue.of(error))
      case _ => form.refuse(error)

    val submit = form.submit(
      for
        n <- name.result
        e <- email.result
        p <- password.result
      yield CreateStaffCmd(EmployeeId.unsafe(s"emp-${e.value.takeWhile(_ != '@')}"), n, e, Set(role.now()), p)
    )(state.createStaffMember(_).foldZIO(refused, _ => form.reset))

    div(
      cls := "mp-card",
      h2(sectionTitle, margin := "0", child.text <-- i18n.t("adm-set-staff-add")),
      FormLayout.form(submit)(
        FormLayout.grid(4)(
          TextField(name).label(i18n.t("adm-set-f-name")).required.placeholder("Lukáš Novotný").ui,
          TextField
            .email(email)
            .label(i18n.t("adm-login-email"))
            .required
            .placeholder("lukas@printshop.cz")
            .autoComplete("off")
            .ui,
          TextField(password).label(i18n.t("adm-set-f-password")).required.autoComplete("off").ui,
          SelectField
            .of(role, "staff-new-role", EmployeeRole.values.toSeq)(_.toString)
            .label(i18n.t("adm-set-f-role"))
            .ui
        ),
        FormLayout.issue(form.issue),
        FormLayout.actions(Button.submit(i18n.t("adm-set-staff-add")).primary.small.loading(form.busy).ui)
      )
    )

  private def staffRow(state: BackofficeState, member: StaffMemberView, isAdmin: Boolean): HtmlElement =
    val i18n = state.i18n
    entryRow(
      div(
        stackXs,
        div(
          rowSm,
          flexWrap := "wrap",
          span(fontWeight := "700", color := ink, member.displayName.value),
          badge(member.employeeId.value, BadgeTone.Neutral),
          child <-- i18n
            .t(if member.isActive then "adm-set-active" else "adm-set-inactive")
            .map(badge(_, if member.isActive then BadgeTone.Emerald else BadgeTone.Rose))
        ),
        span(smallText, member.email.value),
        div(
          rowWrap,
          EmployeeRole.values.toList.map { role =>
            val has = member.roles.contains(role)
            if isAdmin then
              Some(
                button(
                  typ          := "button",
                  cls          := (if has then "mp-pill-active" else "mp-pill"),
                  padding      := "3px 10px",
                  fontSize     := "11px",
                  aria.pressed := has.toString,
                  onClick.run(
                    state.updateStaffRoles(member.employeeId, if has then member.roles - role else member.roles + role)
                  ),
                  role.toString
                )
              )
            else Option.when(has)(badge(role.toString, BadgeTone.Brand))
          }
        )
      ),
      Option.when(isAdmin)(
        Button(
          i18n.t(if member.isActive then "adm-set-staff-deactivate" else "adm-set-staff-activate"),
          state.setStaffActive(member.employeeId, !member.isActive)
        ).small.variant(if member.isActive then Button.Variant.Danger else Button.Variant.Primary).ui
      )
    )

  // ── Pickup & couriers ──────────────────────────────────────────────────────

  /** A card with the entry form (for managers) above the saved entries. */
  private def settingsCard(state: BackofficeState, titleKey: String, form: HtmlElement)(
      entries: (StoreDeliverySettingsView, Boolean, Language) => List[HtmlElement]
  ): HtmlElement =
    val canManage = state.auth.mapDistinct(state.canManage)
    div(
      cls := "mp-card",
      h2(sectionTitle, margin := "0", child.text <-- state.i18n.t(titleKey)),
      form.amend(hidden <-- canManage.map(!_)),
      span(
        mutedText,
        hidden <-- state.deliverySettings.mapDistinct(_.isDefined),
        child.text <-- state.i18n.t("adm-set-loading")
      ),
      div(
        stackSm,
        children <-- state.deliverySettings.signal.combineWithFn(canManage, state.i18n.language)(
          (settings, manages, lang) => settings.toList.flatMap(entries(_, manages, lang))
        )
      )
    )

  private def deliveryPage(state: BackofficeState): HtmlElement =
    div(
      stackMd,
      settingsCard(state, "adm-set-pickup-title", pickupForm(state))((settings, manages, lang) =>
        settings.pickupLocations.map(pickupRow(state, _, manages, lang))
      ),
      settingsCard(state, "adm-set-courier-title", courierForm(state))((settings, manages, lang) =>
        settings.couriersByCurrency.toList
          .sortBy(_._1.toString)
          .flatMap((currency, options) => options.map(courierRow(state, currency, _, manages, lang)))
      )
    )

  private def pickupForm(state: BackofficeState): HtmlElement =
    given i18n: AppI18n[Language] = state.i18n
    val id                        = Field("pickup-id", "", optionId)
    val nameEn                    = Field("pickup-name-en", "", Rule.required)
    val nameCs                    = Field.text("pickup-name-cs")
    val address                   = Field("pickup-address", "", Rule.required)
    val form                      = Form(id, nameEn, nameCs, address)
    val submit                    = form.submit(
      for
        i  <- id.result
        en <- nameEn.result
        cs <- nameCs.result
        a  <- address.result
      yield ShopPickupLocation(
        id = i,
        name = localized(en, cs),
        address = LocalizedString(a, a),
        openingHours = Some(LocalizedString("Mon–Fri 8:00–17:00", "Po–Pá 8:00–17:00")),
        isActive = true
      )
    )(state.upsertPickupLocation(_).foldZIO(form.refuse, _ => form.reset))

    FormLayout.form(submit)(
      FormLayout.grid(4)(
        TextField(id).label(i18n.t("adm-set-f-pickup-id")).required.placeholder("shop-ostrava").ui,
        TextField(nameEn).label(i18n.t("adm-set-f-name-en")).required.placeholder("Ostrava Pick-Up Point").ui,
        TextField(nameCs).label(i18n.t("adm-set-f-name-cs")).placeholder("Výdejna Ostrava").ui,
        TextField(address).label(i18n.t("adm-set-f-address")).required.placeholder("Nádražní 15, Ostrava").ui
      ),
      FormLayout.issue(form.issue),
      FormLayout.actions(Button.submit(i18n.t("adm-set-pickup-add")).primary.small.loading(form.busy).ui)
    )

  private def deleteButton(state: BackofficeState, delete: => UIO[Unit]): HtmlElement =
    Button(state.i18n.t("adm-cat-delete"), delete).danger.small.ui

  private def pickupRow(
      state: BackofficeState,
      location: ShopPickupLocation,
      canManage: Boolean,
      lang: Language
  ): HtmlElement =
    entryRow(
      div(
        stackXs,
        div(
          rowSm,
          span(fontWeight := "700", color := ink, location.name(lang)),
          badge(location.id.value, BadgeTone.Neutral)
        ),
        span(smallText, location.address(lang))
      ),
      Option.when(canManage)(deleteButton(state, state.deletePickupLocation(location.id)))
    )

  private def courierForm(state: BackofficeState): HtmlElement =
    given i18n: AppI18n[Language] = state.i18n
    val id                        = Field("courier-id", "", optionId)
    val nameEn                    = Field("courier-name-en", "", Rule.required)
    val nameCs                    = Field.text("courier-name-cs")
    val currency                  = VarRef[Currency](Currency.CZK)
    val fee                       = Field("courier-fee", "149", DomainRules.money)
    val freeOver = Field("courier-free-over", "2500", DomainRules.money.optional.map(_.filter(_.value > 0)))
    val form     = Form(id, nameEn, nameCs, fee, freeOver)
    val submit   = form.submit(
      for
        i    <- id.result
        en   <- nameEn.result
        cs   <- nameCs.result
        net  <- fee.result
        free <- freeOver.result
      yield CourierServiceOption(
        id = i,
        name = localized(en, cs),
        estimatedDelivery = LocalizedString("1–2 business days", "1–2 pracovní dny"),
        feeNet = net,
        currency = currency.now(),
        taxRate = TaxRate.czStandard,
        freeShippingThresholdNet = free
      )
    )(state.upsertCourierOption(_).foldZIO(form.refuse, _ => form.reset))

    FormLayout.form(submit)(
      FormLayout.grid(3)(
        TextField(id).label(i18n.t("adm-set-f-courier-id")).required.placeholder("courier-ppl-czk").ui,
        TextField(nameEn).label(i18n.t("adm-set-f-name-en")).required.placeholder("PPL Parcel CZ").ui,
        TextField(nameCs).label(i18n.t("adm-set-f-name-cs")).placeholder("PPL Balík ČR").ui,
        SelectField
          .of(currency, "courier-currency", Seq(Currency.CZK, Currency.USD))(_.toString)
          .label(i18n.t("adm-cust-f-currency"))
          .ui,
        NumberField(fee)
          .label(i18n.t("adm-set-f-fee"))
          .required
          .decimal
          .min(BigDecimal(0))
          .suffix(currency.map(_.toString))
          .ui,
        NumberField(freeOver)
          .label(i18n.t("adm-set-f-free-over"))
          .decimal
          .min(BigDecimal(0))
          .step(BigDecimal(100))
          .suffix(currency.map(_.toString))
          .helper(i18n.t("adm-set-f-free-over-hint"))
          .ui
      ),
      FormLayout.issue(form.issue),
      FormLayout.actions(Button.submit(i18n.t("adm-set-courier-add")).primary.small.loading(form.busy).ui)
    )

  private def courierRow(
      state: BackofficeState,
      currency: Currency,
      option: CourierServiceOption,
      canManage: Boolean,
      lang: Language
  ): HtmlElement =
    entryRow(
      div(
        stackXs,
        div(
          rowSm,
          flexWrap := "wrap",
          span(fontWeight := "700", color := ink, option.name(lang)),
          badge(currency.toString, BadgeTone.Brand),
          badge(formatMoney(option.feeNet, currency, lang), BadgeTone.Neutral),
          child.maybe <-- option.freeShippingThresholdNet.fold[Signal[Option[HtmlElement]]](Val(None))(threshold =>
            state.i18n
              .t("adm-set-free-over", Map("amount" -> formatMoney(threshold, currency, lang)))
              .map(text => Some(span(display.contents, badge(text, BadgeTone.Emerald))))
          )
        ),
        span(smallText, s"${option.id.value} · ${option.estimatedDelivery(lang)}")
      ),
      Option.when(canManage)(deleteButton(state, state.deleteCourierOption(currency, option.id)))
    )

  // ── Bank accounts ──────────────────────────────────────────────────────────

  private def bankPage(state: BackofficeState): HtmlElement =
    given i18n: AppI18n[Language] = state.i18n
    val currency                  = VarRef[Currency](Currency.CZK)
    val iban                      = Field("bank-iban", "", DomainRules.nonEmpty)
    val bic                       = Field("bank-bic", "", DomainRules.nonEmpty.optional)
    val holder                    = Field("bank-holder", "", DomainRules.nonEmpty)
    val form                      = Form(iban, bic, holder)
    val submit                    = form.submit(
      for
        i <- iban.result
        b <- bic.result
        h <- holder.result
      yield BankAccountConfig(iban = i, bic = b, accountHolder = h)
    )(state.upsertBankAccount(currency.now(), _).catchAll(form.refuse))

    def edit(of: Currency, account: BankAccountConfig): UIO[Unit] =
      form.reset *> currency.set(of) *> iban.set(account.iban.value) *> bic.set(account.bic.fold("")(_.value)) *>
        holder.set(account.accountHolder.value) *> iban.focus

    val entry = FormLayout.form(submit)(
      FormLayout.grid(4)(
        SelectField
          .of(currency, "bank-currency", Seq(Currency.CZK, Currency.USD, Currency.EUR))(_.toString)
          .label(i18n.t("adm-cust-f-currency"))
          .ui,
        TextField(iban).label(i18n.t("adm-set-f-iban")).required.placeholder("CZ6508000000192000145399").ui,
        TextField(bic).label(i18n.t("adm-set-f-bic")).placeholder("GIBACZPX").ui,
        TextField(holder).label(i18n.t("adm-set-f-holder")).required.placeholder("PrintCraft Studio s.r.o.").ui
      ),
      FormLayout.issue(form.issue),
      FormLayout.actions(Button.submit(i18n.t("adm-set-bank-save")).primary.small.loading(form.busy).ui)
    )

    settingsCard(state, "adm-set-tab-bank", entry)((settings, manages, _) =>
      settings.bankAccounts.toList.sortBy(_._1.toString).map { (of, account) =>
        entryRow(
          div(
            stackXs,
            div(
              rowSm,
              badge(of.toString, BadgeTone.Brand),
              span(fontWeight := "700", color := ink, account.accountHolder.value)
            ),
            span(smallText, s"IBAN: ${account.iban.value}${account.bic.fold("")(b => s" · BIC: ${b.value}")}")
          ),
          Option.when(manages)(
            Button(i18n.t("adm-cat-edit"), edit(of, account)).small.icon(Icon.Pencil).ui
          )
        )
      }
    )
