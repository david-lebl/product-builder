package mpbuilder.admin.views

import kyo.*
import kyo.UI.*
import kyo.Style.*
import mpbuilder.ui.kit.components.ButtonTone
import mpbuilder.admin.pricing.{AgreementDraft, AgreementJson}
import mpbuilder.admin.state.BackofficeState
import mpbuilder.catalog.ProductCatalog
import mpbuilder.backoffice.{MarginSimulationCmd, MarginSimulationResult}
import mpbuilder.customers.CustomerView
import mpbuilder.pricing.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.shared.i18n.Languages
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.components.{Button, ActionMenu, ConfirmDialog, DataTable, TabBar}
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import java.time.{Instant, LocalDate, ZoneOffset}

/** Pricing, Promo Codes, B2B Agreements, Pricelists, Cost Sheets & Interactive Live Margin Simulator.
  *
  * Uses refined `TabBar` with full-width bottom rule, Vaadin-style Master-Detail `DataTable` for
  * Promo Codes, B2B Agreements, and Pricelist entries, `ActionMenu` dropdowns in detail headers,
  * and `ConfirmDialog` for destructive actions.
  */
object PricingManagerView:

  private final case class PricelistEntryRow(
      rowId: String,
      pricelistId: PricelistId,
      currency: Currency,
      version: Version,
      entry: PriceEntry
  )

  private def promoStatusBadge(st: PromoLifecycleStatus, isCs: Boolean): UI = st match
    case PromoLifecycleStatus.Active    => badge(if isCs then "Aktivní" else "Active", BadgeTone.Emerald)
    case PromoLifecycleStatus.Expired   => badge(if isCs then "Expirovaný" else "Expired", BadgeTone.Rose)
    case PromoLifecycleStatus.Exhausted => badge(if isCs then "Vyčerpaný" else "Exhausted", BadgeTone.Amber)
    case PromoLifecycleStatus.Inactive  => badge(if isCs then "Neaktivní" else "Inactive", BadgeTone.Neutral)

  private def agreementKey(a: CustomerPriceAgreement): String = AgreementDraft.keyOf(a)

  def render(state: BackofficeState): UI < Sync =
    for
      dialog          <- ConfirmDialog.Handle.make
      actionMenu      <- ActionMenu.Handle.make
      promoTableState <- DataTable.makeState[DiscountCodeId](defaultSort = None, pageSize = 10)
      agrTableState   <- DataTable.makeState[String](defaultSort = None, pageSize = 10)
      plTableState    <- DataTable
        .makeState[String](defaultSort = Some(DataTable.SortSpec("id", ascending = true)), pageSize = 25)
      simulator <- MarginSimulator.init(state)
      promoForm <- PromoForm.init(state)
      overhead  <- Kyo.foreach(Currency.values.toSeq)(c => OverheadForm.init(state, c).map(c -> _)).map(_.toMap)
      // B2B agreement editor sessions (create panel / detail panel) + key of the agreement being edited
      agrCreate     <- AgreementEditorView.Session.make(AgreementDraft())
      agrEdit       <- AgreementEditorView.Session.make(AgreementDraft())
      agrEditKeyRef <- Signal.initRef[Option[String]](None)
    yield
      val combined =
        state.pricingFocusTab
          .combineLatest(state.pricingFocusCustomerId)
          .combineLatest(state.catalog)
          .combineLatest(state.pricelists)
          .combineLatest(state.agreements)
          .combineLatest(state.promoCodes)
          .combineLatest(state.costSheets)
          .combineLatest(state.customers)
          .combineLatest(state.auth)
          .combineLatest(state.i18n.language)

      UI.fragment(
        combined.render {
          case (((((((((activeTab, focusCustOpt), catOpt), pls), agrs), promos), costs), custs), authOpt), lang) =>
            val isCs           = lang == Language.Cs
            val canManage      = state.canManage(authOpt)
            val totalPlEntries = pls.map(_.entries.size).sum

            val tabs = List(
              TabBar.TabItem("simulator", if isCs then "Simulátor marže" else "Margin Simulator", None),
              TabBar.TabItem("promos", if isCs then "Slevové kódy" else "Promo Codes", Some(promos.size)),
              TabBar.TabItem("agreements", if isCs then "B2B smlouvy" else "B2B Agreements", Some(agrs.size)),
              TabBar.TabItem("pricelists", if isCs then "Ceníky" else "Pricelists", Some(totalPlEntries)),
              TabBar.TabItem("costs", if isCs then "Nákladové listy" else "Cost Sheets", Some(costs.size))
            )

            div.style(stackMd.width(100.pct))(
              div.style(stackXs)(
                h1(state.i18n.t("adm-pri-title"))
                  .style(Style.margin(0.px).fontSize(24.px).fontWeight(FontWeight.w800).color(ink)),
                p(state.i18n.t("adm-pri-subtitle")).style(mutedText.margin(0.px))
              ),

              if !canManage && activeTab != "simulator" then
                alertBanner(
                  BadgeTone.Amber,
                  span(if isCs then "Pouze čtení" else "Read-Only"),
                  List(if isCs then "Úpravy cen a slev vyžadují roli Manager nebo Admin."
                  else "Pricing & promo mutations require Manager or Admin role.")
                )
              else UI.empty,

              // Underline TabBar (distinct from rounded filter chips)
              TabBar.render[String](
                items = tabs,
                active = activeTab,
                onSelect = t => state.pricingFocusTab.set(t)
              ),

              activeTab match
                case "promos" =>
                  renderPromos(
                    state,
                    promos,
                    promoTableState,
                    dialog,
                    actionMenu,
                    canManage,
                    promoForm,
                    lang
                  )

                case "agreements" =>
                  renderAgreements(
                    state,
                    agrs,
                    custs,
                    catOpt,
                    focusCustOpt,
                    agrTableState,
                    dialog,
                    actionMenu,
                    canManage,
                    agrCreate,
                    agrEdit,
                    agrEditKeyRef,
                    lang
                  )

                case "pricelists" =>
                  renderPricelists(state, pls, plTableState, canManage, lang)

                case "costs" =>
                  renderCostSheets(state, costs, canManage, overhead)

                case _ =>
                  catOpt.fold(div.cssClass("mp-card")(span("Loading catalog...").style(mutedText)))(_ => simulator.ui)
            )
        },
        dialog.render(using state.i18n)
      )

  private def renderPromos(
      state: BackofficeState,
      promos: List[PromoCode],
      tableState: SignalRef[DataTable.State[DiscountCodeId]],
      dialog: ConfirmDialog.Handle,
      actionMenu: ActionMenu.Handle,
      canManage: Boolean,
      promoForm: PromoForm,
      lang: Language
  ): UI =
    val isCs = lang == Language.Cs
    val now  = Instant.now()

    def benefitLabel(p: PromoCode): String = p.benefit match
      case PromoBenefit.PercentageOff(pct) => s"${pct.value}% OFF"
      case PromoBenefit.FixedAmountOff(pr) => s"−${formatMoney(pr.amount, pr.currency, lang)}"
      case PromoBenefit.FreeDelivery       => if isCs then "Doprava zdarma" else "Free Delivery"

    val columns: List[DataTable.Column[PromoCode]] = List(
      DataTable.Column[PromoCode](
        id = "code",
        header = if isCs then "Kód" else "Code",
        sortKey = Some(_.code.value),
        cell = p => span(p.code.value).style(Style.fontWeight(FontWeight.w800).color(ink))
      ),
      DataTable.Column[PromoCode](
        id = "benefit",
        header = if isCs then "Sleva" else "Benefit",
        sortKey = Some(benefitLabel),
        cell = p => badge(benefitLabel(p), BadgeTone.Brand)
      ),
      DataTable.Column[PromoCode](
        id = "lifecycle",
        header = if isCs then "Stav" else "Status",
        sortKey = Some(_.lifecycleStatus(now).toString),
        cell = p => promoStatusBadge(p.lifecycleStatus(now), isCs)
      ),
      DataTable.Column[PromoCode](
        id = "uses",
        header = if isCs then "Využití" else "Uses",
        numericSortKey = Some(p => BigDecimal(p.constraints.currentUses)),
        cell = p =>
          span(s"${p.constraints.currentUses} / ${p.constraints.maxUses.map(_.toString).getOrElse("∞")}")
            .style(smallText)
      ),
      DataTable.Column[PromoCode](
        id = "createdAt",
        header = if isCs then "Vytvořeno" else "Created At",
        numericSortKey = Some(p => BigDecimal(p.createdAt.toEpochMilli)),
        cell = p => span(formatInstant(p.createdAt)).style(smallText)
      ),
      DataTable.Column[PromoCode](
        id = "expiresAt",
        header = if isCs then "Platnost do" else "Expires At",
        sortKey = Some(p => p.constraints.validUntil.map(formatInstant).getOrElse("9999")),
        cell = p =>
          span(p.constraints.validUntil.map(formatInstant).getOrElse(if isCs then "Bez omezení" else "No expiry"))
            .style(smallText)
      )
    )

    val filterGroups: List[DataTable.FilterGroup[PromoCode]] = List(
      DataTable.FilterGroup[PromoCode](
        id = "lifecycle",
        label = if isCs then "Stav kódu" else "Lifecycle",
        options = List(
          DataTable.FilterOption(
            "Active",
            if isCs then "Aktivní" else "Active",
            _.lifecycleStatus(now) == PromoLifecycleStatus.Active
          ),
          DataTable.FilterOption(
            "Expired",
            if isCs then "Expirované" else "Expired",
            _.lifecycleStatus(now) == PromoLifecycleStatus.Expired
          ),
          DataTable.FilterOption(
            "Exhausted",
            if isCs then "Vyčerpané" else "Exhausted",
            _.lifecycleStatus(now) == PromoLifecycleStatus.Exhausted
          ),
          DataTable.FilterOption(
            "Inactive",
            if isCs then "Neaktivní" else "Inactive",
            _.lifecycleStatus(now) == PromoLifecycleStatus.Inactive
          )
        )
      )
    )

    DataTable.render[PromoCode, DiscountCodeId](
      tableId = "pricing.promoCodes",
      title = Some(span(if isCs then "Slevové kódy" else "Promo Codes")),
      rows = promos,
      rowKey = _.id,
      columns = columns,
      state = tableState,
      searchPlaceholder = if isCs then "Hledat kód nebo typ slevy..." else "Search promo code or benefit...",
      matchesSearch = (p, q) =>
        p.code.value.toLowerCase.contains(q) || p.id.value.toLowerCase.contains(q) || benefitLabel(p).toLowerCase
          .contains(q),
      filterGroups = filterGroups,
      detailTitle = Some(p => p.code.value),
      createConfig =
        if canManage then
          Some(
            DataTable.CreateConfig(
              buttonLabel = state.i18n.t("adm-pri-promo-create"),
              title = span(state.i18n.t("adm-pri-promo-create")),
              renderForm = onClose => promoForm.ui(onClose())
            )
          )
        else None,
      renderDetail = Some { p =>
        val promoMenuItems = List(
          ActionMenu.Item(
            label =
              if p.isActive then state.i18n.t("adm-pri-promo-deactivate") else state.i18n.t("adm-pri-promo-activate"),
            onClick = () => state.togglePromoActive(p.id, !p.isActive),
            tone = if p.isActive then ActionMenu.ItemTone.Amber else ActionMenu.ItemTone.Primary
          ),
          ActionMenu.Item(
            label = state.i18n.t("adm-cat-delete"),
            onClick = () =>
              dialog.open(
                ConfirmDialog.Config(
                  title = if isCs then "Smazat slevový kód" else "Delete Promo Code",
                  message = if isCs then s"Opravdu chcete smazat slevový kód „${p.code.value}“?"
                  else s"Delete promo code “${p.code.value}”?",
                  confirmLabel = if isCs then "Smazat" else "Delete",
                  cancelLabel = if isCs then "Zrušit" else "Cancel",
                  tone = ButtonTone.Danger,
                  onConfirm = _ => state.deletePromoCode(p.id)
                )
              ),
            tone = ActionMenu.ItemTone.Danger,
            dividerBefore = true
          )
        )

        div.style(stackMd)(
          div.cssClass("mp-detail-head")(
            div.cssClass("mp-detail-head-row")(
              h3(p.code.value).style(Style.margin(0.px).fontSize(17.px).fontWeight(FontWeight.w800).color(ink)),
              if canManage then
                actionMenu.render(
                  key = s"promo-${p.id.value}",
                  buttonLabel = if isCs then "Akce" else "Actions",
                  items = promoMenuItems
                )
              else UI.empty
            ),
            div.cssClass("mp-detail-tags-row")(
              badge(benefitLabel(p), BadgeTone.Brand),
              promoStatusBadge(p.lifecycleStatus(now), isCs),
              badge(p.id.value, BadgeTone.Neutral)
            )
          ),
          div.style(stackXs)(
            span(s"${if isCs then "Vytvořeno" else "Created"}: ${formatInstant(p.createdAt)}").style(smallText),
            span(
              s"${if isCs then "Využití" else "Usage"}: ${p.constraints.currentUses} / ${p.constraints.maxUses.map(_.toString).getOrElse("∞")}"
            ).style(smallText),
            p.constraints.validFrom
              .map(v => span(s"${if isCs then "Platnost od" else "Valid From"}: ${formatInstant(v)}").style(smallText))
              .getOrElse(UI.empty),
            p.constraints.validUntil
              .map(v => span(s"${if isCs then "Platnost do" else "Valid Until"}: ${formatInstant(v)}").style(smallText))
              .getOrElse(UI.empty)
          ),
          div.style(rowWrap)(
            p.constraints.minimumOrderNet.map(m => badge(s"Min net: ${m.value}", BadgeTone.Amber)).getOrElse(UI.empty),
            if p.constraints.allowedSegments.nonEmpty then
              badge(s"Segments: ${p.constraints.allowedSegments.mkString(", ")}", BadgeTone.Neutral)
            else UI.empty,
            if p.constraints.allowedCategories.nonEmpty then
              badge(s"Categories: ${p.constraints.allowedCategories.map(_.value).mkString(", ")}", BadgeTone.Neutral)
            else UI.empty
          )
        )
      },
      emptyMessage =
        if isCs then "Žádné slevové kódy neodpovídají filtru." else "No promo codes match the current filter."
    )(using state.i18n)

  private def renderAgreements(
      state: BackofficeState,
      agreements: List[CustomerPriceAgreement],
      customers: List[CustomerView],
      catalog: Option[ProductCatalog],
      focusCustOpt: Option[CustomerId],
      tableState: SignalRef[DataTable.State[String]],
      dialog: ConfirmDialog.Handle,
      actionMenu: ActionMenu.Handle,
      canManage: Boolean,
      createSession: AgreementEditorView.Session,
      editSession: AgreementEditorView.Session,
      editKeyRef: SignalRef[Option[String]],
      lang: Language
  ): UI =
    val isCs         = lang == Language.Cs
    val customerById = customers.map(c => c.id -> c).toMap
    val newDraft     = AgreementDraft(
      targetKind =
        if focusCustOpt.isDefined then AgreementDraft.TargetKind.Customer else AgreementDraft.TargetKind.Tier,
      customerId = focusCustOpt.map(_.value).getOrElse("")
    )

    def targetDisplay(t: AgreementTarget): String = t match
      case AgreementTarget.TierDefault(tier)     => s"Tier: $tier"
      case AgreementTarget.SpecificCustomer(cid) =>
        customerById.get(cid) match
          case Some(c) =>
            val n =
              c.company.map(_.legalName.value).getOrElse(s"${c.contact.firstName.value} ${c.contact.lastName.value}")
            s"$n (${cid.value})"
          case None => s"Customer: ${cid.value}"

    def scopedCount(a: CustomerPriceAgreement): Int =
      a.categoryDiscounts.size + a.materialDiscounts.size + a.finishDiscounts.size + a.fixedMaterialRates.size +
        a.customVolumeCurves.map(_.size).getOrElse(0)

    val visibleAgreements = focusCustOpt match
      case None      => agreements
      case Some(cid) =>
        val custTier = customerById.get(cid).map(_.tier)
        agreements.filter { a =>
          a.target match
            case AgreementTarget.SpecificCustomer(id) => id == cid
            case AgreementTarget.TierDefault(t)       => custTier.contains(t)
        }

    val columns: List[DataTable.Column[CustomerPriceAgreement]] = List(
      DataTable.Column[CustomerPriceAgreement](
        id = "target",
        header = if isCs then "Cíl smlouvy" else "Target",
        sortKey = Some(a => targetDisplay(a.target)),
        cell = a =>
          a.target match
            case AgreementTarget.TierDefault(t) =>
              div.style(rowXs)(
                tierBadge(t),
                span(if isCs then "Výchozí pro hladinu" else "Tier Default").style(smallText)
              )
            case AgreementTarget.SpecificCustomer(cid) =>
              div.style(rowXs)(
                badge(if isCs then "Zákazník" else "Customer", BadgeTone.Brand),
                span(targetDisplay(a.target)).style(Style.fontWeight(FontWeight.w700).color(ink))
              )
      ),
      DataTable.Column[CustomerPriceAgreement](
        id = "currency",
        header = if isCs then "Měna" else "Currency",
        sortKey = Some(_.currency.toString),
        cell = a => badge(a.currency.toString, BadgeTone.Neutral)
      ),
      DataTable.Column[CustomerPriceAgreement](
        id = "global",
        header = if isCs then "Globální sleva" else "Global Discount",
        numericSortKey = Some(a => a.globalDiscount.map(_.value).getOrElse(BigDecimal(0))),
        cell = a =>
          a.globalDiscount match
            case Some(d) => badge(s"${d.value}%", BadgeTone.Emerald)
            case None    => span("—").style(smallText)
      ),
      DataTable.Column[CustomerPriceAgreement](
        id = "minOrder",
        header = if isCs then "Min. objednávka" else "Min Order Override",
        numericSortKey = Some(a => a.minimumOrderOverride.map(_.value).getOrElse(BigDecimal(0))),
        cell = a =>
          a.minimumOrderOverride match
            case Some(m) => span(formatMoney(m, a.currency, lang)).style(Style.fontWeight(FontWeight.w600).color(ink))
            case None    => span("—").style(smallText)
      ),
      DataTable.Column[CustomerPriceAgreement](
        id = "scoped",
        header = if isCs then "Položkové slevy" else "Scoped Discounts",
        numericSortKey = Some(a => BigDecimal(scopedCount(a))),
        alignRight = true,
        cell = a =>
          val total = scopedCount(a)
          if total > 0 then badge(s"$total", BadgeTone.Brand) else span("0").style(smallText)
      )
    )

    val filterGroups: List[DataTable.FilterGroup[CustomerPriceAgreement]] = List(
      DataTable.FilterGroup[CustomerPriceAgreement](
        id = "targetType",
        label = if isCs then "Typ cíle" else "Target Type",
        options = List(
          DataTable.FilterOption(
            "Customer",
            if isCs then "Zákazník" else "Customer",
            _.target.isInstanceOf[AgreementTarget.SpecificCustomer]
          ),
          DataTable.FilterOption(
            "Tier",
            if isCs then "Hladina" else "Tier",
            _.target.isInstanceOf[AgreementTarget.TierDefault]
          )
        )
      ),
      DataTable.FilterGroup[CustomerPriceAgreement](
        id = "currency",
        label = if isCs then "Měna" else "Currency",
        options = List(Currency.CZK, Currency.USD).map { c =>
          DataTable.FilterOption(c.toString, c.toString, _.currency == c)
        }
      )
    )

    div.style(stackMd)(
      // Focus customer banner (when deep-linked from CustomerManagerView)
      focusCustOpt match {
        case Some(cid) =>
          div.style(
            rowBetween
              .flexWrap(FlexWrap.wrap)
              .padding(10.px, 14.px)
              .rounded(12.px)
              .bg(brandSoft)
              .border(1.px, brandBorder)
          )(
            span(
              if isCs then s"Filtrováno pro zákazníka: ${targetDisplay(AgreementTarget.SpecificCustomer(cid))}"
              else s"Filtered for customer: ${targetDisplay(AgreementTarget.SpecificCustomer(cid))}"
            ).style(Style.fontSize(13.px).fontWeight(FontWeight.w700).color(brandDark)),
            Button(if isCs then "Zobrazit všechny smlouvy"
            else "Show All Agreements").small
              .onClick(state.pricingFocusCustomerId.set(None))
              .ui
          )
        case None => UI.empty
      },

      // Agreements Universal DataTable (side-split detail & create-in-detail)
      DataTable.render[CustomerPriceAgreement, String](
        tableId = "pricing.agreements",
        title = Some(span(if isCs then "B2B cenové smlouvy" else "B2B Price Agreements")),
        rows = visibleAgreements,
        rowKey = agreementKey,
        columns = columns,
        state = tableState,
        searchPlaceholder =
          if isCs then "Hledat zákazníka, hladinu nebo měnu..." else "Search customer, tier, or currency...",
        matchesSearch =
          (a, q) => targetDisplay(a.target).toLowerCase.contains(q) || a.currency.toString.toLowerCase.contains(q),
        filterGroups = filterGroups,
        detailTitle = Some(a => s"${targetDisplay(a.target)} (${a.currency})"),
        createConfig =
          if canManage then
            Some(
              DataTable.CreateConfig(
                buttonLabel = state.i18n.t("adm-pri-agr-create"),
                title = span(state.i18n.t("adm-pri-agr-create")),
                renderForm = onClose =>
                  AgreementEditorView.render(
                    state = state,
                    session = createSession,
                    catalog = catalog,
                    customers = customers,
                    existing = agreements,
                    original = None,
                    defaultCustomerId = focusCustOpt.map(_.value),
                    lang = lang,
                    onDone = () => createSession.load(newDraft).andThen(onClose())
                  )
              )
            )
          else None,
        renderDetail = Some { a =>
          val key = agreementKey(a)
          editKeyRef.render { ekOpt =>
            val isEditing                           = ekOpt.contains(key) && canManage
            val agrMenuItems: List[ActionMenu.Item] =
              List(
                if !isEditing then
                  Some(
                    ActionMenu.Item(
                      label = state.i18n.t("adm-pri-agr-edit"),
                      onClick = () => editSession.load(AgreementDraft.from(a)).andThen(editKeyRef.set(Some(key))),
                      tone = ActionMenu.ItemTone.Primary
                    )
                  )
                else None,
                Some(
                  ActionMenu.Item(
                    label = state.i18n.t("adm-pri-agr-edit-json"),
                    onClick = () =>
                      editSession
                        .load(AgreementDraft.from(a))
                        .andThen(editSession.json.set(AgreementJson.encode(a)))
                        .andThen(editSession.mode.set(AgreementEditorView.Mode.Json))
                        .andThen(editKeyRef.set(Some(key)))
                  )
                ),
                Some(
                  ActionMenu.Item(
                    label = state.i18n.t("adm-cat-delete"),
                    onClick = () =>
                      dialog.open(
                        ConfirmDialog.Config(
                          title = if isCs then "Smazat cenovou smlouvu" else "Delete Price Agreement",
                          message = if isCs then s"Smazat smlouvu pro ${targetDisplay(a.target)} (${a.currency})?"
                          else s"Delete agreement for ${targetDisplay(a.target)} (${a.currency})?",
                          confirmLabel = if isCs then "Smazat" else "Delete",
                          cancelLabel = if isCs then "Zrušit" else "Cancel",
                          tone = ButtonTone.Danger,
                          onConfirm = _ => state.deleteAgreement(a.target, a.currency)
                        )
                      ),
                    tone = ActionMenu.ItemTone.Danger,
                    dividerBefore = true
                  )
                )
              ).flatten

            div.style(stackMd)(
              div.cssClass("mp-detail-head")(
                div.cssClass("mp-detail-head-row")(
                  h3(targetDisplay(a.target))
                    .style(Style.margin(0.px).fontSize(17.px).fontWeight(FontWeight.w800).color(ink)),
                  if canManage then
                    actionMenu.render(
                      key = s"agr-$key",
                      buttonLabel = if isCs then "Akce" else "Actions",
                      items = agrMenuItems
                    )
                  else UI.empty
                ),
                div.cssClass("mp-detail-tags-row")(
                  a.target match
                    case AgreementTarget.TierDefault(t)      => tierBadge(t)
                    case AgreementTarget.SpecificCustomer(_) =>
                      badge(if isCs then "Zákazník" else "Customer", BadgeTone.Brand),
                  badge(a.currency.toString, BadgeTone.Neutral),
                  a.globalDiscount
                    .map(d => badge(s"${if isCs then "Globální" else "Global"} −${d.value}%", BadgeTone.Emerald))
                    .getOrElse(UI.empty),
                  a.minimumOrderOverride
                    .map(m => badge(s"Min: ${formatMoney(m, a.currency, lang)}", BadgeTone.Amber))
                    .getOrElse(UI.empty)
                )
              ),
              if isEditing then
                AgreementEditorView.render(
                  state = state,
                  session = editSession,
                  catalog = catalog,
                  customers = customers,
                  existing = agreements,
                  original = Some(a),
                  defaultCustomerId = None,
                  lang = lang,
                  onDone = () => editKeyRef.set(None)
                )
              else
                div.style(stackSm)(
                  span(state.i18n.t("adm-pri-agr-rules")).style(labelStyle),
                  AgreementEditorView.renderSummary(a, catalog, lang),
                  if canManage then
                    div(
                      Button(state.i18n.t("adm-pri-agr-edit")).small
                        .onClick(editSession.load(AgreementDraft.from(a)).andThen(editKeyRef.set(Some(key))))
                        .ui
                    )
                  else UI.empty
                )
            )
          }
        },
        emptyMessage =
          if isCs then "Žádné B2B smlouvy neodpovídají filtru." else "No B2B agreements match the current filter."
      )(using state.i18n)
    )

  private def renderPricelists(
      state: BackofficeState,
      pricelists: List[Pricelist],
      tableState: SignalRef[DataTable.State[String]],
      canManage: Boolean,
      lang: Language
  ): UI =
    val isCs                             = lang == Language.Cs
    val allRows: List[PricelistEntryRow] = pricelists.sortBy(_.currency.toString).flatMap { pl =>
      pl.entries.map(e => PricelistEntryRow(s"${pl.id.value}:${e.id.value}", pl.id, pl.currency, pl.version, e))
    }

    val columns: List[DataTable.Column[PricelistEntryRow]] = List(
      DataTable.Column[PricelistEntryRow](
        id = "pricelist",
        header = if isCs then "Ceník" else "Pricelist",
        sortKey = Some(r => s"${r.pricelistId.value} ${r.currency}"),
        cell = r =>
          div.style(rowXs)(
            span(r.pricelistId.value).style(Style.fontWeight(FontWeight.w700).color(ink)),
            badge(r.currency.toString, BadgeTone.Brand)
          )
      ),
      DataTable.Column[PricelistEntryRow](
        id = "id",
        header = if isCs then "ID sazby" else "Rate ID",
        sortKey = Some(_.entry.id.value),
        cell = r => span(r.entry.id.value).style(Style.fontWeight(FontWeight.w600).color(inkSecondary))
      ),
      DataTable.Column[PricelistEntryRow](
        id = "target",
        header = if isCs then "Cíl" else "Target",
        sortKey = Some(_.entry.target.toString),
        cell = r => span(r.entry.target.toString).style(Style.fontSize(12.px).color(ink))
      ),
      DataTable.Column[PricelistEntryRow](
        id = "phase",
        header = if isCs then "Fáze" else "Phase",
        sortKey = Some(_.entry.phase.toString),
        cell = r =>
          val tone = if r.entry.phase == ChargePhase.OneTimeSetup then BadgeTone.Amber else BadgeTone.Neutral
          badge(r.entry.phase.toString, tone)
      ),
      DataTable.Column[PricelistEntryRow](
        id = "rate",
        header = if isCs then "Model sazby" else "Rate Model",
        sortKey = Some(_.entry.rate.toString),
        cell = r => span(r.entry.rate.toString).style(Style.fontSize(12.px).fontWeight(FontWeight.w700).color(ink))
      )
    )

    val filterGroups: List[DataTable.FilterGroup[PricelistEntryRow]] = List(
      DataTable.FilterGroup[PricelistEntryRow](
        id = "pricelist",
        label = if isCs then "Ceník" else "Pricelist",
        options = pricelists.sortBy(_.currency.toString).map { pl =>
          DataTable.FilterOption(pl.id.value, s"${pl.id.value} (${pl.currency})", _.pricelistId == pl.id)
        }
      ),
      DataTable.FilterGroup[PricelistEntryRow](
        id = "phase",
        label = if isCs then "Fáze" else "Phase",
        options = ChargePhase.values.toList.map { ph =>
          DataTable.FilterOption(ph.toString, ph.toString, _.entry.phase == ph)
        }
      )
    )

    div.style(stackMd)(
      // Pricelist metadata header cards
      div.style(rowWrap)(
        pricelists.sortBy(_.currency.toString).map { pl =>
          div
            .cssClass("mp-card")
            .style(Style.flexGrow(1.0).minWidth(280.px).gap(8.px))(
              div.style(rowBetween.flexWrap(FlexWrap.wrap))(
                div.style(rowXs)(
                  span(s"${pl.id.value} (${pl.currency})").style(Style.fontWeight(FontWeight.w800).color(ink)),
                  badge(s"v${pl.version.value}", BadgeTone.Brand)
                ),
                if canManage then
                  Button(if isCs then "Navýšit verzi" else "Bump Version").small
                    .onClick(state.savePricelist(pl.copy(version = bumpVersion(pl.version))))
                    .ui
                else UI.empty
              ),
              div.style(rowWrap)(
                badge(s"${pl.entries.size} ${if isCs then "sazeb" else "rates"}", BadgeTone.Neutral),
                badge(s"VAT ${pl.taxPolicy.defaultRate.value}%", BadgeTone.Neutral),
                badge(s"${pl.volumeCurves.size} ${if isCs then "obj. křivek" else "vol. curves"}", BadgeTone.Neutral),
                pl.minimumOrderNet
                  .map(m => badge(s"Min: ${formatMoney(m, pl.currency, lang)}", BadgeTone.Amber))
                  .getOrElse(UI.empty)
              )
            )
        }*
      ),

      // Full Pricelist Rate Entries DataTable
      DataTable.render[PricelistEntryRow, String](
        tableId = "pricing.pricelistEntries",
        title = Some(span(if isCs then "Položky ceníků" else "Pricelist Rate Entries")),
        rows = allRows,
        rowKey = _.rowId,
        columns = columns,
        state = tableState,
        searchPlaceholder = if isCs then "Hledat ID sazby, materiál, metodu, zušlechtění nebo sazbu..."
        else "Search rate ID, material, method, finish, or rate...",
        matchesSearch = (r, q) =>
          r.entry.id.value.toLowerCase.contains(q) ||
            r.entry.target.toString.toLowerCase.contains(q) ||
            r.entry.rate.toString.toLowerCase.contains(q) ||
            r.pricelistId.value.toLowerCase.contains(q),
        filterGroups = filterGroups,
        detailTitle = Some(r => s"${r.pricelistId.value} · ${r.entry.id.value}"),
        renderDetail = Some { r =>
          div.style(stackMd)(
            div.cssClass("mp-detail-head")(
              div.cssClass("mp-detail-head-row")(
                h3(r.entry.id.value).style(Style.margin(0.px).fontSize(17.px).fontWeight(FontWeight.w800).color(ink))
              ),
              div.cssClass("mp-detail-tags-row")(
                badge(s"${r.pricelistId.value} v${r.version.value}", BadgeTone.Brand),
                badge(r.currency.toString, BadgeTone.Neutral),
                badge(
                  r.entry.phase.toString,
                  if r.entry.phase == ChargePhase.OneTimeSetup then BadgeTone.Amber else BadgeTone.Neutral
                )
              )
            ),
            div.style(stackXs)(
              span(s"${if isCs then "Cíl" else "Target"}: ${r.entry.target}").style(Style.fontSize(13.px).color(ink)),
              span(s"${if isCs then "Rozsah (Scope)" else "Scope"}: ${r.entry.scope}").style(smallText),
              span(s"${if isCs then "Cenový model" else "Rate Model"}: ${r.entry.rate}")
                .style(Style.fontSize(13.px).fontWeight(FontWeight.w700).color(brand))
            )
          )
        },
        emptyMessage =
          if isCs then "Žádné sazby neodpovídají filtru." else "No pricelist entries match the current filter."
      )(using state.i18n)
    )

  private def renderCostSheets(
      state: BackofficeState,
      sheets: List[ProductionCostSheet],
      canManage: Boolean,
      overhead: Map[Currency, OverheadForm]
  ): UI =
    div.style(stackMd)(
      sheets.sortBy(_.currency.toString).map { cs =>
        div.cssClass("mp-card")(
          div.style(rowBetween.flexWrap(FlexWrap.wrap))(
            div.style(rowSm)(
              h2(s"Production Cost Sheet (${cs.currency})").style(sectionTitle.margin(0.px)),
              badge(s"${cs.entries.size} cost rules", BadgeTone.Neutral),
              badge(s"Overhead ×${cs.overheadFactor}", BadgeTone.Brand)
            ),
            if canManage then overhead.get(cs.currency).fold(UI.empty)(_.ui(cs)) else UI.empty
          ),
          div.style(stackXs)(
            cs.entries.map { e =>
              div.style(rowBetween.fontSize(12.px).padding(6.px, 10.px).rounded(8.px).bg(surfaceAlt))(
                span(e.target.toString).style(Style.color(inkSecondary)),
                span(e.rate.toString).style(Style.fontWeight(FontWeight.w600).color(ink))
              )
            }*
          )
        )
      }*
    )

  private def bumpVersion(v: Version): Version =
    val raw    = v.value
    val dot    = raw.lastIndexOf('.')
    val bumped =
      if dot >= 0 then
        raw.substring(dot + 1).toIntOption match
          case Some(n) => s"${raw.substring(0, dot)}.${n + 1}"
          case None    => s"$raw.1"
      else
        raw.toIntOption match
          case Some(n) => (n + 1).toString
          case None    => s"$raw.1"
    Version.unsafe(bumped)
