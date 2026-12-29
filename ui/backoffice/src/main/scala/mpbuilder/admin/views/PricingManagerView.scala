package mpbuilder.admin.views

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Button as _, Span as _, *, given}
import zio.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.admin.pricing.AgreementForm
import mpbuilder.admin.state.BackofficeState
import mpbuilder.catalog.ProductCatalog
import mpbuilder.customers.CustomerView
import mpbuilder.pricing.*
import mpbuilder.shared.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.components.{
  Alert,
  Badge,
  Button,
  ButtonTone,
  Card,
  ConfirmDialog,
  DataTable,
  Fact,
  Facts,
  Menu,
  MenuDivider,
  MenuItem,
  TableSort,
  TableState,
  Tabs,
  Tone
}
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import java.time.Instant

/** Pricing, Promo Codes, B2B Agreements, Pricelists, Cost Sheets & Interactive Live Margin Simulator.
  *
  * `Tabs` of the page, master-detail `DataTable`s for promo codes, B2B agreements and pricelist entries, a `Menu` in the
  * head of a detail and a `ConfirmDialog` for destructive actions.
  */
object PricingManagerView:

  private val tabsId = "adm-pri-tab"
  private val tabs   = Seq("simulator", "promos", "agreements", "pricelists", "costs")

  private final case class PricelistEntryRow(
      rowId: String,
      pricelistId: PricelistId,
      currency: Currency,
      version: Version,
      entry: PriceEntry
  )

  private def promoStatusBadge(st: PromoLifecycleStatus, isCs: Boolean): UI = st match
    case PromoLifecycleStatus.Active    => Badge(if isCs then "Aktivní" else "Active")(_.tone := Tone.Success)
    case PromoLifecycleStatus.Expired   => Badge(if isCs then "Expirovaný" else "Expired")(_.tone := Tone.Danger)
    case PromoLifecycleStatus.Exhausted => Badge(if isCs then "Vyčerpaný" else "Exhausted")(_.tone := Tone.Warning)
    case PromoLifecycleStatus.Inactive  => Badge(if isCs then "Neaktivní" else "Inactive")()

  private def agreementKey(a: CustomerPriceAgreement): String = AgreementForm.keyOf(a)

  def render(state: BackofficeState): UIO[UI] =
    for
      dialog          <- ConfirmDialog.Handle.make
      promoTableState <- TableState.init[DiscountCodeId](sort = None, pageSize = 10)
      agrTableState   <- TableState.init[String](sort = None, pageSize = 10)
      plTableState    <- TableState.init[String](sort = Some(TableSort("id", ascending = true)), pageSize = 25)
      agrEditing      <- VarRef.make[Option[CustomerPriceAgreement]](None)
    yield
      val promoFull = FullView(state, "adm-promo", promoTableState)
      val agrFull   = FullView(state, "adm-agr", agrTableState)
      val plFull    = FullView(state, "adm-pricelist", plTableState)
      val simulator = MarginSimulator(state)
      val promoForm = PromoForm(state, onClose = promoTableState.update(_.copy(isCreating = false)))
      val overhead  = Currency.values.map(c => c -> OverheadForm(state, c)).toMap

      val agrCreate    = AgreementForm(state, "agr-new", suggested = state.pricingFocusCustomerId)
      val createEditor = AgreementEditor(
        state,
        agrCreate,
        original = ZIO.succeed(None),
        submitLabel = state.i18n.t("adm-pri-agr-create"),
        // While the page shows one customer, a new agreement is for them
        onClose = state.pricingFocusCustomerId.get.flatMap(focus =>
          agrCreate.load(
            focus.fold(AgreementForm.blank)(id =>
              AgreementForm.blank.copy(target = AgreementTarget.SpecificCustomer(id))
            )
          )
        ) *> agrTableState.update(_.copy(isCreating = false))
      )
      val agrEdit    = AgreementForm(state, "agr-edit")
      val editEditor = AgreementEditor(
        state,
        agrEdit,
        original = agrEditing.get,
        submitLabel = state.i18n.t("adm-pri-agr-save"),
        onClose = agrEditing.set(None)
      )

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

      val content: UI =
        combined.render {
          case (((((((((activeTab, focusCustOpt), catOpt), pls), agrs), promos), costs), custs), authOpt), lang) =>
            val canManage = state.canManage(authOpt)

            activeTab match
              case "promos" =>
                renderPromos(
                  state,
                  promos,
                  promoTableState,
                  promoFull,
                  dialog,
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
                  agrFull,
                  dialog,
                  canManage,
                  createEditor,
                  agrEdit,
                  editEditor,
                  agrEditing,
                  lang
                )

              case "pricelists" =>
                renderPricelists(state, pls, plTableState, plFull, canManage, lang)

              case "costs" =>
                renderCostSheets(state, costs, canManage, overhead)

              case _ =>
                catOpt.fold[UI](LoadingViews.form(state.i18n.t("adm-loading-catalog")))(_ => simulator.ui)
        }

      val t         = state.i18n.t(_: String)
      val canManage = state.auth.mapDistinct(state.canManage)

      def count(tab: String): Signal[Option[Int]] = tab match
        case "promos"     => state.promoCodes.mapDistinct(all => Some(all.size))
        case "agreements" => state.agreements.mapDistinct(all => Some(all.size))
        case "pricelists" => state.pricelists.mapDistinct(all => Some(all.map(_.entries.size).sum))
        case "costs"      => state.costSheets.mapDistinct(all => Some(all.size))
        case _            => Val(None)

      UI.fragment(
        div(
          cls   := "mp-stack-md",
          width := "100%",
          div(
            cls := "mp-stack-xs",
            h1(margin := "0px", fontSize    := "24px", fontWeight := "800", color := ink, t("adm-pri-title")),
            p(cls     := "mp-muted", margin := "0px", t("adm-pri-subtitle"))
          ),
          state.pricingFocusTab.combineLatest(canManage).combineLatest(state.i18n.language).render {
            case ((tab, false), lang) if tab != "simulator" =>
              val isCs = lang == Language.Cs
              Alert(Tone.Warning, if isCs then "Pouze čtení" else "Read-Only")(
                _.text := (if isCs then "Úpravy cen a slev vyžadují roli Manager nebo Admin."
                           else "Pricing & promo mutations require Manager or Admin role.")
              )(using state.i18n)
            case _ => UI.empty
          },
          Tabs(FieldPort.over(tabsId, state.pricingFocusTab), t("adm-pri-title"))(tabs, key => t(s"$tabsId-$key"))(
            _.count(count)
          ),
          div(Tabs.panel(tabsId), content)
        ),
        dialog.render(using state.i18n)
      )

  private def renderPromos(
      state: BackofficeState,
      promos: List[PromoCode],
      tableState: VarRef[TableState[DiscountCodeId]],
      full: FullView[DiscountCodeId],
      dialog: ConfirmDialog.Handle,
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
        cell = p => span(fontWeight := ("800"), color := ink, p.code.value)
      ),
      DataTable.Column[PromoCode](
        id = "benefit",
        header = if isCs then "Sleva" else "Benefit",
        sortKey = Some(benefitLabel),
        cell = p => Badge(benefitLabel(p))(_.tone := Tone.Info)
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
          span(
            cls := "mp-small",
            s"${p.constraints.currentUses} / ${p.constraints.maxUses.map(_.toString).getOrElse("∞")}"
          )
      ),
      DataTable.Column[PromoCode](
        id = "createdAt",
        header = if isCs then "Vytvořeno" else "Created At",
        numericSortKey = Some(p => BigDecimal(p.createdAt.toEpochMilli)),
        cell = p => span(cls := "mp-small", formatInstant(p.createdAt))
      ),
      DataTable.Column[PromoCode](
        id = "expiresAt",
        header = if isCs then "Platnost do" else "Expires At",
        sortKey = Some(p => p.constraints.validUntil.map(formatInstant).getOrElse("9999")),
        cell = p =>
          span(
            cls := "mp-small",
            p.constraints.validUntil.map(formatInstant).getOrElse(if isCs then "Bez omezení" else "No expiry")
          )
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

    def promoDetail(p: PromoCode): UI =
      def confirmDelete: UIO[Unit] =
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
        )

      div(
        cls := "mp-stack-md",
        div(
          cls := "mp-detail-head",
          div(
            cls := "mp-detail-head-row",
            h3(margin := "0px", fontSize := "17px", fontWeight := ("800"), color := ink, p.code.value),
            if canManage then
              Menu(if isCs then "Akce" else "Actions")(
                _.alignEnd,
                MenuItem(state.i18n.t(if p.isActive then "adm-pri-promo-deactivate" else "adm-pri-promo-activate"))(
                  _.tone := (if p.isActive then Tone.Warning else Tone.Info),
                  onClick.run(state.togglePromoActive(p.id, !p.isActive))
                ),
                MenuDivider,
                MenuItem(state.i18n.t("adm-cat-delete"))(_.danger, onClick.run(confirmDelete))
              )
            else UI.empty
          ),
          div(
            cls := "mp-detail-tags-row",
            Badge(benefitLabel(p))(_.tone := Tone.Info),
            promoStatusBadge(p.lifecycleStatus(now), isCs),
            Badge(p.id.value)()
          )
        ),
        Facts(_.columns := 2)(
          Fact(if isCs then "Vytvořeno" else "Created")(formatInstant(p.createdAt)),
          Fact(if isCs then "Využití" else "Usage")(
            s"${p.constraints.currentUses} / ${p.constraints.maxUses.map(_.toString).getOrElse("∞")}"
          ),
          p.constraints.validFrom.map(v => Fact(if isCs then "Platnost od" else "Valid From")(formatInstant(v))),
          p.constraints.validUntil.map(v => Fact(if isCs then "Platnost do" else "Valid Until")(formatInstant(v)))
        ),
        div(
          cls := "mp-row-wrap",
          p.constraints.minimumOrderNet
            .map(m => Badge(s"Min net: ${m.value}")(_.tone := Tone.Warning))
            .getOrElse(UI.empty),
          if p.constraints.allowedSegments.nonEmpty then
            Badge(s"Segments: ${p.constraints.allowedSegments.mkString(", ")}")()
          else UI.empty,
          if p.constraints.allowedCategories.nonEmpty then
            Badge(s"Categories: ${p.constraints.allowedCategories.map(_.value).mkString(", ")}")()
          else UI.empty
        )
      )

    full.over(promos, _.id)(promoDetail)(
      DataTable("pricing.promoCodes", promos)(_.id, columns, tableState)(
        _.title(if isCs then "Slevové kódy" else "Promo Codes"),
        _.search(if isCs then "Hledat kód nebo typ slevy..." else "Search promo code or benefit...")((p, q) =>
          p.code.value.toLowerCase.contains(q) || p.id.value.toLowerCase.contains(q) || benefitLabel(p).toLowerCase
            .contains(q)
        ),
        _.filters(filterGroups*),
        _.detailTitle(p => p.code.value),
        if canManage then
          _.create(
            DataTable.CreateConfig(
              buttonLabel = state.i18n.t("adm-pri-promo-create"),
              title = state.i18n.t("adm-pri-promo-create"),
              renderForm = _ => promoForm.ui
            )
          )
        else UI.empty,
        _.detail(promoDetail),
        _.fullView(row => full.open(row.id)),
        _.emptyText(if isCs then "Žádné slevové kódy neodpovídají filtru."
        else "No promo codes match the current filter.")
      )(using state.i18n)
    )

  private def renderAgreements(
      state: BackofficeState,
      agreements: List[CustomerPriceAgreement],
      customers: List[CustomerView],
      catalog: Option[ProductCatalog],
      focusCustOpt: Option[CustomerId],
      tableState: VarRef[TableState[String]],
      full: FullView[String],
      dialog: ConfirmDialog.Handle,
      canManage: Boolean,
      createEditor: AgreementEditor,
      editForm: AgreementForm,
      editEditor: AgreementEditor,
      editing: VarRef[Option[CustomerPriceAgreement]],
      lang: Language
  ): UI =
    val isCs         = lang == Language.Cs
    val customerById = customers.map(c => c.id -> c).toMap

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
              div(
                cls := "mp-row-xs",
                tierBadge(t),
                span(cls := "mp-small", if isCs then "Výchozí pro hladinu" else "Tier Default")
              )
            case AgreementTarget.SpecificCustomer(cid) =>
              div(
                cls := "mp-row-xs",
                Badge(if isCs then "Zákazník" else "Customer")(_.tone := Tone.Info),
                span(fontWeight := ("700"), color := ink, targetDisplay(a.target))
              )
      ),
      DataTable.Column[CustomerPriceAgreement](
        id = "currency",
        header = if isCs then "Měna" else "Currency",
        sortKey = Some(_.currency.toString),
        cell = a => Badge(a.currency.toString)()
      ),
      DataTable.Column[CustomerPriceAgreement](
        id = "global",
        header = if isCs then "Globální sleva" else "Global Discount",
        numericSortKey = Some(a => a.globalDiscount.map(_.value).getOrElse(BigDecimal(0))),
        cell = a =>
          a.globalDiscount match
            case Some(d) => Badge(s"${d.value}%")(_.tone := Tone.Success)
            case None    => span(cls := "mp-small", "—")
      ),
      DataTable.Column[CustomerPriceAgreement](
        id = "minOrder",
        header = if isCs then "Min. objednávka" else "Min Order Override",
        numericSortKey = Some(a => a.minimumOrderOverride.map(_.value).getOrElse(BigDecimal(0))),
        cell = a =>
          a.minimumOrderOverride match
            case Some(m) => span(fontWeight := ("600"), color := ink, formatMoney(m, a.currency, lang))
            case None    => span(cls := "mp-small", "—")
      ),
      DataTable.Column[CustomerPriceAgreement](
        id = "scoped",
        header = if isCs then "Položkové slevy" else "Scoped Discounts",
        numericSortKey = Some(a => BigDecimal(scopedCount(a))),
        alignRight = true,
        cell = a =>
          val total = scopedCount(a)
          if total > 0 then Badge(s"$total")(_.tone := Tone.Info) else span(cls := "mp-small", "0")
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

    def agreementDetail(a: CustomerPriceAgreement): UI =
      val key = agreementKey(a)
      editing.mapDistinct(_.exists(agreementKey(_) == key)).render { isOpen =>
        val isEditing = isOpen && canManage

        def confirmDelete: UIO[Unit] =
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
          )

        div(
          cls := "mp-stack-md",
          div(
            cls := "mp-detail-head",
            div(
              cls := "mp-detail-head-row",
              h3(margin := "0px", fontSize := "17px", fontWeight := ("800"), color := ink, targetDisplay(a.target)),
              if canManage then
                Menu(if isCs then "Akce" else "Actions")(
                  _.alignEnd,
                  if isEditing then UI.empty
                  else
                    MenuItem(state.i18n.t("adm-pri-agr-edit"))(
                      _.tone := Tone.Info,
                      onClick.run(editForm.load(a) *> editing.set(Some(a)))
                    )
                  ,
                  MenuItem(state.i18n.t("adm-pri-agr-edit-json"))(
                    onClick.run(editForm.loadJson(a) *> editing.set(Some(a)))
                  ),
                  MenuDivider,
                  MenuItem(state.i18n.t("adm-cat-delete"))(_.danger, onClick.run(confirmDelete))
                )
              else UI.empty
            ),
            div(
              cls := "mp-detail-tags-row",
              (a.target match
                case AgreementTarget.TierDefault(t)      => tierBadge(t)
                case AgreementTarget.SpecificCustomer(_) =>
                  Badge(if isCs then "Zákazník" else "Customer")(_.tone := Tone.Info)
              ),
              Badge(a.currency.toString)(),
              a.globalDiscount
                .map(d => Badge(s"${if isCs then "Globální" else "Global"} −${d.value}%")(_.tone := Tone.Success))
                .getOrElse(UI.empty),
              a.minimumOrderOverride
                .map(m => Badge(s"Min: ${formatMoney(m, a.currency, lang)}")(_.tone := Tone.Warning))
                .getOrElse(UI.empty)
            )
          ),
          if isEditing then editEditor.ui
          else
            div(
              cls := "mp-stack-sm",
              span(cls := "mp-label", state.i18n.t("adm-pri-agr-rules")),
              AgreementEditor.renderSummary(a, catalog, lang),
              if canManage then
                div(
                  cls := "mp-row-wrap",
                  Button(state.i18n.t("adm-pri-agr-edit"))(
                    _.small,
                    onClick.run(editForm.load(a) *> editing.set(Some(a)))
                  )
                )
              else UI.empty
            )
        )
      }

    full.over(visibleAgreements, agreementKey)(agreementDetail)(
      div(
        cls := "mp-stack-md",
        // While the page shows one customer (deep link from CustomerManagerView)
        focusCustOpt.map { cid =>
          val name = targetDisplay(AgreementTarget.SpecificCustomer(cid))
          Alert(Tone.Info, if isCs then s"Filtrováno pro zákazníka: $name" else s"Filtered for customer: $name")(
            _.action(
              Button(if isCs then "Zobrazit všechny smlouvy" else "Show All Agreements")(
                _.small,
                onClick.run(state.pricingFocusCustomerId.set(None))
              )
            )
          )(using state.i18n)
        }, // Agreements Universal DataTable (side-split detail & create-in-detail)
        DataTable("pricing.agreements", visibleAgreements)(agreementKey, columns, tableState)(
          _.title(if isCs then "B2B cenové smlouvy" else "B2B Price Agreements"),
          _.search(if isCs then "Hledat zákazníka, hladinu nebo měnu..." else "Search customer, tier, or currency...")(
            (a, q) => targetDisplay(a.target).toLowerCase.contains(q) || a.currency.toString.toLowerCase.contains(q)
          ),
          _.filters(filterGroups*),
          _.detailTitle(a => s"${targetDisplay(a.target)} (${a.currency})"),
          if canManage then
            _.create(
              DataTable.CreateConfig(
                buttonLabel = state.i18n.t("adm-pri-agr-create"),
                title = state.i18n.t("adm-pri-agr-create"),
                renderForm = _ => createEditor.ui
              )
            )
          else UI.empty,
          _.detail(agreementDetail),
          _.fullView(row => full.open(agreementKey(row))),
          _.emptyText(if isCs then "Žádné B2B smlouvy neodpovídají filtru."
          else "No B2B agreements match the current filter.")
        )(using state.i18n)
      )
    )

  private def renderPricelists(
      state: BackofficeState,
      pricelists: List[Pricelist],
      tableState: VarRef[TableState[String]],
      full: FullView[String],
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
          div(
            cls := "mp-row-xs",
            span(fontWeight := ("700"), color := ink, r.pricelistId.value),
            Badge(r.currency.toString)(_.tone := Tone.Info)
          )
      ),
      DataTable.Column[PricelistEntryRow](
        id = "id",
        header = if isCs then "ID sazby" else "Rate ID",
        sortKey = Some(_.entry.id.value),
        cell = r => span(fontWeight := ("600"), color := inkSecondary, r.entry.id.value)
      ),
      DataTable.Column[PricelistEntryRow](
        id = "target",
        header = if isCs then "Cíl" else "Target",
        sortKey = Some(_.entry.target.toString),
        cell = r => span(fontSize := "12px", color := ink, r.entry.target.toString)
      ),
      DataTable.Column[PricelistEntryRow](
        id = "phase",
        header = if isCs then "Fáze" else "Phase",
        sortKey = Some(_.entry.phase.toString),
        cell = r =>
          val tone = if r.entry.phase == ChargePhase.OneTimeSetup then Tone.Warning else Tone.Neutral
          Badge(r.entry.phase.toString)(_.tone := tone)
      ),
      DataTable.Column[PricelistEntryRow](
        id = "rate",
        header = if isCs then "Model sazby" else "Rate Model",
        sortKey = Some(_.entry.rate.toString),
        cell = r => span(fontSize := "12px", fontWeight := ("700"), color := ink, r.entry.rate.toString)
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

    def entryDetail(r: PricelistEntryRow): UI =
      div(
        cls := "mp-stack-md",
        div(
          cls := "mp-detail-head",
          div(
            cls := "mp-detail-head-row",
            h3(margin := "0px", fontSize := "17px", fontWeight := ("800"), color := ink, r.entry.id.value)
          ),
          div(
            cls := "mp-detail-tags-row",
            Badge(s"${r.pricelistId.value} v${r.version.value}")(_.tone := Tone.Info),
            Badge(r.currency.toString)(),
            Badge(r.entry.phase.toString)(_.tone := (if r.entry.phase == ChargePhase.OneTimeSetup then Tone.Warning
                                                     else Tone.Neutral))
          )
        ),
        Facts()(
          Fact(if isCs then "Cíl" else "Target")(r.entry.target.toString),
          Fact(if isCs then "Rozsah (Scope)" else "Scope")(r.entry.scope.toString),
          Fact(if isCs then "Cenový model" else "Rate Model")(r.entry.rate.toString)
        )
      )

    full.over(allRows, _.rowId)(entryDetail)(
      div(
        cls := "mp-stack-md", // Pricelist metadata header cards
        div(
          cls := "mp-row-wrap",
          pricelists.sortBy(_.currency.toString).map { pl =>
            Card(
              _.title(s"${pl.id.value} (${pl.currency})"),
              _.actions(
                UI.fragment(
                  Badge(s"v${pl.version.value}")(_.tone := Tone.Info),
                  if canManage then
                    Button(if isCs then "Navýšit verzi" else "Bump Version")(
                      _.small,
                      onClick.run(state.savePricelist(pl.copy(version = bumpVersion(pl.version))))
                    )
                  else UI.empty
                )
              ),
              flexGrow := "1",
              minWidth := "280px"
            )(
              div(
                cls := "mp-row-wrap",
                Badge(s"${pl.entries.size} ${if isCs then "sazeb" else "rates"}")(),
                Badge(s"VAT ${pl.taxPolicy.defaultRate.value}%")(),
                Badge(s"${pl.volumeCurves.size} ${if isCs then "obj. křivek" else "vol. curves"}")(),
                pl.minimumOrderNet
                  .map(m => Badge(s"Min: ${formatMoney(m, pl.currency, lang)}")(_.tone := Tone.Warning))
                  .getOrElse(UI.empty)
              )
            )
          }
        ), // Full Pricelist Rate Entries DataTable
        DataTable("pricing.pricelistEntries", allRows)(_.rowId, columns, tableState)(
          _.title(if isCs then "Položky ceníků" else "Pricelist Rate Entries"),
          _.search(if isCs then "Hledat ID sazby, materiál, metodu, zušlechtění nebo sazbu..."
          else "Search rate ID, material, method, finish, or rate...")((r, q) =>
            r.entry.id.value.toLowerCase.contains(q) ||
              r.entry.target.toString.toLowerCase.contains(q) ||
              r.entry.rate.toString.toLowerCase.contains(q) ||
              r.pricelistId.value.toLowerCase.contains(q)
          ),
          _.filters(filterGroups*),
          _.detailTitle(r => s"${r.pricelistId.value} · ${r.entry.id.value}"),
          _.detail(entryDetail),
          _.fullView(row => full.open(row.rowId)),
          _.emptyText(if isCs then "Žádné sazby neodpovídají filtru."
          else "No pricelist entries match the current filter.")
        )(using state.i18n)
      )
    )

  private def renderCostSheets(
      state: BackofficeState,
      sheets: List[ProductionCostSheet],
      canManage: Boolean,
      overhead: Map[Currency, OverheadForm]
  ): UI =
    div(
      cls := "mp-stack-md",
      sheets.sortBy(_.currency.toString).map { cs =>
        Card(
          _.title(s"Production Cost Sheet (${cs.currency})"),
          _.actions(
            UI.fragment(
              Badge(s"${cs.entries.size} cost rules")(),
              Badge(s"Overhead ×${cs.overheadFactor}")(_.tone := Tone.Info)
            )
          )
        )(
          if canManage then div(maxWidth := "300px", overhead(cs.currency).ui) else UI.empty,
          div(
            cls := "mp-stack-xs",
            cs.entries.map { e =>
              div(
                cls             := "mp-row-between",
                fontSize        := "12px",
                padding         := "6px 10px",
                borderRadius    := "8px",
                backgroundColor := surfaceAlt,
                span(color      := inkSecondary, e.target.toString),
                span(fontWeight := ("600"), color := ink, e.rate.toString)
              )
            }
          )
        )
      }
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
