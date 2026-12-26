package mpbuilder.admin.views

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.dsl.{combineLatest, mapDistinct}
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.components.InputFilter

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
import mpbuilder.ui.kit.components.{ActionMenu, ConfirmDialog, DataTable, TabBar}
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

  private def promoStatusBadge(st: PromoLifecycleStatus, isCs: Boolean): Node = st match
    case PromoLifecycleStatus.Active    => badge(if isCs then "Aktivní" else "Active", BadgeTone.Emerald)
    case PromoLifecycleStatus.Expired   => badge(if isCs then "Expirovaný" else "Expired", BadgeTone.Rose)
    case PromoLifecycleStatus.Exhausted => badge(if isCs then "Vyčerpaný" else "Exhausted", BadgeTone.Amber)
    case PromoLifecycleStatus.Inactive  => badge(if isCs then "Neaktivní" else "Inactive", BadgeTone.Neutral)

  private def agreementKey(a: CustomerPriceAgreement): String = AgreementDraft.keyOf(a)

  def render(state: BackofficeState): Node =
    val dialog          = ConfirmDialog.Handle()
    val actionMenu      = ActionMenu.Handle()
    val promoTableState = DataTable.makeState[DiscountCodeId](defaultSort = None, pageSize = 10)
    val agrTableState   = DataTable.makeState[String](defaultSort = None, pageSize = 10)
    val plTableState    = DataTable
      .makeState[String](defaultSort = Some(DataTable.SortSpec("id", ascending = true)), pageSize = 25)
    // Margin Simulator refs
    val simCatRef    = VarRef("")
    val simPresetRef = VarRef("")
    val simQtyRef    = VarRef("500")
    val simCurRef    = VarRef[Currency](Currency.CZK)
    val simSpeedRef  = VarRef[ManufacturingSpeed](ManufacturingSpeed.Standard)
    val simTierRef   = VarRef("None")
    val simPromoRef  = VarRef("")
    val simResultRef = VarRef[Option[MarginSimulationResult]](None)
    // Promo form refs
    val promoCodeRef    = VarRef("")
    val promoKindRef    = VarRef("percent")
    val promoValRef     = VarRef("15")
    val promoMaxRef     = VarRef("")
    val promoExpiresRef = VarRef("")
    // B2B agreement editor sessions (create panel / detail panel) + key of the agreement being edited
    val agrCreate     = AgreementEditorView.Session.of(AgreementDraft())
    val agrEdit       = AgreementEditorView.Session.of(AgreementDraft())
    val agrEditKeyRef = VarRef[Option[String]](None)
    // Cost sheet overhead edit ref
    val overheadRef = VarRef("1.15")
    val combined    =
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

    div(
      display.contents,
      child <-- combined.map({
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
                child.text <-- state.i18n.t("adm-pri-title")
              ),
              p(mutedText, margin := "0", child.text <-- state.i18n.t("adm-pri-subtitle"))
            ),

            if !canManage && activeTab != "simulator" then
              alertBanner(
                BadgeTone.Amber,
                span(if isCs then "Pouze čtení" else "Read-Only"),
                List(if isCs then "Úpravy cen a slev vyžadují roli Manager nebo Admin."
                else "Pricing & promo mutations require Manager or Admin role.")
              )
            else emptyNode,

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
                  promoCodeRef,
                  promoKindRef,
                  promoValRef,
                  promoMaxRef,
                  promoExpiresRef,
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
                renderCostSheets(state, costs, canManage, overheadRef)

              case _ =>
                renderSimulator(
                  state,
                  catOpt,
                  simCatRef,
                  simPresetRef,
                  simQtyRef,
                  simCurRef,
                  simSpeedRef,
                  simTierRef,
                  simPromoRef,
                  simResultRef,
                  lang
                )
          )
      }),
      dialog.render(using state.i18n)
    )

  // Every `<select>` below marks its current `<option>` as `selected`: when a reactive region re-renders a
  // `<select>`, browsers ignore a `value` attribute on `<select>`, so without `selected` the control
  // snaps back to its first option on each re-render (e.g. right after picking a value).
  private[admin] def renderSimulator(
      state: BackofficeState,
      catOpt: Option[mpbuilder.catalog.ProductCatalog],
      simCatRef: VarRef[String],
      simPresetRef: VarRef[String],
      simQtyRef: VarRef[String],
      simCurRef: VarRef[Currency],
      simSpeedRef: VarRef[ManufacturingSpeed],
      simTierRef: VarRef[String],
      simPromoRef: VarRef[String],
      simResultRef: VarRef[Option[MarginSimulationResult]],
      lang: Language
  ): Node =
    catOpt match
      case None      => div(cls := "mp-card", span(mutedText, "Loading catalog..."))
      case Some(cat) =>
        val catsWithPresets = cat.categories.values.toList.filter(_.presets.nonEmpty).sortBy(_.id.value)

        def resolve(catRaw: String, presetRaw: String) =
          val c = catsWithPresets.find(_.id.value == catRaw).orElse(catsWithPresets.headOption)
          val p = c.flatMap(cc => cc.presets.find(_.id.value == presetRaw).orElse(cc.presets.headOption))
          (c, p)

        // Reads every input at run time (not values captured by the last render), so the simulation
        // always reflects what is currently entered.
        val runSim: UIO[Unit] =
          for
            catRaw    <- simCatRef.get
            presetRaw <- simPresetRef.get
            qtyS      <- simQtyRef.get.map(_.trim)
            cur       <- simCurRef.get
            speed     <- simSpeedRef.get
            tierStr   <- simTierRef.get
            promo     <- simPromoRef.get.map(_.trim)
            _         <- resolve(catRaw, presetRaw) match
              case (Some(c), Some(p)) =>
                val cmd = MarginSimulationCmd(
                  categoryId = c.id,
                  presetId = p.id,
                  quantity = Quantity.unsafe(qtyS.toIntOption.filter(_ > 0).getOrElse(500)),
                  currency = cur,
                  speed = speed,
                  customerTier = CustomerTier.values.find(_.toString == tierStr),
                  promoCode = if promo.nonEmpty then Some(promo) else None
                )
                state.simulateMargin(cmd).flatMap(simResultRef.set)
              case _ => ZIO.unit: UIO[Unit]
          yield ()

        // Selection changes re-run the simulation immediately once a result is shown.
        def rerunIfShown: UIO[Unit] =
          simResultRef.get.flatMap(r => if r.isDefined then runSim else ZIO.unit)

        val simSignal =
          simCatRef
            .combineLatest(simPresetRef)
            .combineLatest(simCurRef)
            .combineLatest(simSpeedRef)
            .combineLatest(simTierRef)
            .combineLatest(simResultRef)

        div(
          display.contents,
          child <-- simSignal.map({ case (((((selCatRaw, selPresetRaw), cur), speed), tierStr), resOpt) =>
            val (activeCat, activePre) = resolve(selCatRaw, selPresetRaw)
            val presets                = activeCat.map(_.presets).getOrElse(Nil)
            val activeCatId            = activeCat.map(_.id.value).getOrElse("")
            val activePreId            = activePre.map(_.id.value).getOrElse("")

            div(
              stackMd,
              div(
                cls := "mp-card",
                h2(sectionTitle, margin := "0", child.text <-- state.i18n.t("adm-pri-tab-simulator")),
                div(
                  cls := "mp-field-row",
                  div(
                    cls := "mp-field",
                    label(labelStyle, if lang == Language.Cs then "Kategorie" else "Category"),
                    select(
                      cls   := "mp-input",
                      value := activeCatId,
                      onChange.mapToValue.runWith({ v =>
                        val firstPre = catsWithPresets
                          .find(_.id.value == v)
                          .flatMap(_.presets.headOption)
                          .map(_.id.value)
                          .getOrElse("")
                        (simPresetRef.set(firstPre) *> simCatRef.set(v)) *> rerunIfShown
                      }),
                      catsWithPresets
                        .map(c => option(value := c.id.value, selected := (c.id.value == activeCatId), c.name(lang)))
                    )
                  ),
                  div(
                    cls := "mp-field",
                    label(labelStyle, if lang == Language.Cs then "Šablona" else "Preset"),
                    select(
                      cls   := "mp-input",
                      value := activePreId,
                      onChange.mapToValue.runWith(v => simPresetRef.set(v) *> rerunIfShown),
                      presets.map(p =>
                        option(value := p.id.value, selected := (p.id.value == activePreId), p.name(lang))
                      )
                    )
                  ),
                  div(
                    cls := "mp-field",
                    label(labelStyle, if lang == Language.Cs then "Množství (ks)" else "Quantity (pcs)"),
                    // Text input + digit filter (not type="number"): number inputs lose the caret on re-render.
                    input(
                      cls := "mp-input",
                      InputFilter.Digits.modifier,
                      value <-- simQtyRef.signal,
                      onInput.mapToValue.runWith(v => simQtyRef.set(v)),
                      onChange.mapToValue.runWith(v => simQtyRef.set(v) *> rerunIfShown)
                    )
                  )
                ),
                div(
                  cls := "mp-field-row",
                  div(
                    cls := "mp-field",
                    label(labelStyle, if lang == Language.Cs then "Měna" else "Currency"),
                    select(
                      cls   := "mp-input",
                      value := cur.toString,
                      onChange.mapToValue.runWith(v =>
                        Currency.values
                          .find(_.toString == v)
                          .map(c => simCurRef.set(c) *> rerunIfShown)
                          .getOrElse(ZIO.unit)
                      ),
                      List(Currency.CZK, Currency.USD)
                        .map(c => option(value := c.toString, selected := (c == cur), c.toString))
                    )
                  ),
                  div(
                    cls := "mp-field",
                    label(labelStyle, if lang == Language.Cs then "Rychlost výroby" else "Speed"),
                    select(
                      cls   := "mp-input",
                      value := speed.toString,
                      onChange.mapToValue.runWith(v =>
                        ManufacturingSpeed.values
                          .find(_.toString == v)
                          .map(sp => simSpeedRef.set(sp) *> rerunIfShown)
                          .getOrElse(ZIO.unit)
                      ),
                      ManufacturingSpeed.values.toList
                        .map(s => option(value := s.toString, selected := (s == speed), speedLabel(s, lang)))
                    )
                  ),
                  div(
                    cls := "mp-field",
                    label(labelStyle, if lang == Language.Cs then "Cenová hladina" else "Customer Tier"),
                    select(
                      cls   := "mp-input",
                      value := tierStr,
                      onChange.mapToValue.runWith(v => simTierRef.set(v) *> rerunIfShown),
                      (None :: CustomerTier.values.toList.map(Some(_))).map {
                        case None =>
                          option(
                            value    := "None",
                            selected := (tierStr == "None"),
                            if lang == Language.Cs then "Veřejná (Walk-in)"
                            else "Public (Walk-in)"
                          )
                        case Some(t) => option(value := t.toString, selected := (tierStr == t.toString), t.toString)
                      }
                    )
                  ),
                  div(
                    cls := "mp-field",
                    label(
                      labelStyle,
                      if lang == Language.Cs then "Slevový kód (volitelně)" else "Promo Code (optional)"
                    ),
                    input(
                      cls         := "mp-input",
                      placeholder := "SAVE10",
                      value <-- simPromoRef.signal,
                      onInput.mapToValue --> simPromoRef.writer,
                      onInput.mapToValue.runWith(v => simPromoRef.set(v)),
                      onChange.mapToValue.runWith(v => simPromoRef.set(v) *> rerunIfShown)
                    )
                  )
                ),
                div(
                  rowSm,
                  button(
                    cls := "mp-btn mp-btn-primary",
                    onClick.run(runSim),
                    child.text <-- state.i18n.t("adm-pri-sim-run")
                  )
                )
              ),

              resOpt match
                case None      => emptyNode
                case Some(res) =>
                  val marginTone =
                    if res.margin.isBelowCost then BadgeTone.Rose
                    else if res.margin.warnings.nonEmpty then BadgeTone.Amber
                    else BadgeTone.Emerald
                  val marginPct = res.margin.marginPercent.setScale(1, BigDecimal.RoundingMode.HALF_UP)

                  div(
                    cls := "mp-card",
                    div(
                      rowBetween,
                      flexWrap := "wrap",
                      h2(
                        sectionTitle,
                        margin := "0",
                        s"${activeCat.map(_.name(lang)).getOrElse("")} — ${res.quote.quantity.value} pcs"
                      ),
                      badge(s"Margin $marginPct%", marginTone)
                    ),
                    div(
                      cls := "mp-kpi-grid",
                      statBox(
                        span(child.text <-- state.i18n.t("adm-pri-sim-net")),
                        formatMoney(res.quote.netTotal, res.quote.currency, lang),
                        ink
                      ),
                      statBox(
                        span(child.text <-- state.i18n.t("adm-pri-sim-gross")),
                        formatMoney(res.quote.grossTotal, res.quote.currency, lang),
                        brand
                      ),
                      statBox(
                        span(child.text <-- state.i18n.t("adm-pri-sim-cost")),
                        formatMoney(res.margin.productionCostNet, res.quote.currency, lang),
                        inkSecondary
                      ),
                      statBox(
                        span(child.text <-- state.i18n.t("adm-pri-sim-margin")),
                        s"${formatMoney(res.margin.marginNet, res.quote.currency, lang)} ($marginPct%)",
                        if res.margin.isBelowCost then rose else emerald
                      ),
                      statBox(
                        span(child.text <-- state.i18n.t("adm-pri-sim-sheets")),
                        res.sheetsUsedTotal.toString,
                        ink
                      )
                    ),
                    if res.margin.warnings.isEmpty then
                      alertBanner(
                        BadgeTone.Emerald,
                        span(child.text <-- state.i18n.t("adm-pri-sim-warnings")),
                        List(if lang == Language.Cs then "Zdravá marže — nad výrobními náklady i prahem."
                        else "Healthy margin — above production cost and threshold.")
                      )
                    else
                      alertBanner(
                        if res.margin.isBelowCost then BadgeTone.Rose else BadgeTone.Amber,
                        span(child.text <-- state.i18n.t("adm-pri-sim-warnings")),
                        res.margin.warnings.map(_.toString)
                      )
                  )
            )
          })
        )

  private def renderPromos(
      state: BackofficeState,
      promos: List[PromoCode],
      tableState: VarRef[DataTable.State[DiscountCodeId]],
      dialog: ConfirmDialog.Handle,
      actionMenu: ActionMenu.Handle,
      canManage: Boolean,
      codeRef: VarRef[String],
      kindRef: VarRef[String],
      valRef: VarRef[String],
      maxRef: VarRef[String],
      expiresRef: VarRef[String],
      lang: Language
  ): Node =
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
        cell = p => span(fontWeight := "800", color := ink, p.code.value)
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
          span(smallText, s"${p.constraints.currentUses} / ${p.constraints.maxUses.map(_.toString).getOrElse("∞")}")
      ),
      DataTable.Column[PromoCode](
        id = "createdAt",
        header = if isCs then "Vytvořeno" else "Created At",
        numericSortKey = Some(p => BigDecimal(p.createdAt.toEpochMilli)),
        cell = p => span(smallText, formatInstant(p.createdAt))
      ),
      DataTable.Column[PromoCode](
        id = "expiresAt",
        header = if isCs then "Platnost do" else "Expires At",
        sortKey = Some(p => p.constraints.validUntil.map(formatInstant).getOrElse("9999")),
        cell = p =>
          span(
            smallText,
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
              buttonLabel = div(display.contents, span("+ "), child.text <-- state.i18n.t("adm-pri-promo-create")),
              title = span(child.text <-- state.i18n.t("adm-pri-promo-create")),
              renderForm = onClose =>
                div(
                  stackMd,
                  div(
                    cls := "mp-field-row",
                    div(
                      cls := "mp-field",
                      label(labelStyle, if isCs then "Kód" else "Code"),
                      input(
                        cls         := "mp-input",
                        placeholder := "SPRING20",
                        value <-- codeRef.signal,
                        onInput.mapToValue --> codeRef.writer,
                        onInput.mapToValue.runWith(v => codeRef.set(v))
                      )
                    ),
                    div(
                      cls := "mp-field",
                      label(labelStyle, if isCs then "Typ slevy" else "Benefit"),
                      child <-- kindRef.map({ k =>
                        select(
                          cls   := "mp-input",
                          value := k,
                          onChange.mapToValue.runWith(v => kindRef.set(v)),
                          option(
                            value    := "percent",
                            selected := (k == "percent"),
                            if isCs then "Procentuální sleva (%)"
                            else "Percentage Off (%)"
                          ),
                          option(
                            value    := "fixed",
                            selected := (k == "fixed"),
                            if isCs then "Pevná částka (CZK)" else "Fixed Amount (CZK)"
                          ),
                          option(
                            value    := "freeDelivery",
                            selected := (k == "freeDelivery"),
                            if isCs then "Doprava zdarma" else "Free Delivery"
                          )
                        )
                      })
                    )
                  ),
                  div(
                    cls := "mp-field-row",
                    div(
                      cls := "mp-field",
                      label(labelStyle, if isCs then "Hodnota" else "Value"),
                      input(
                        typ := "number",
                        cls := "mp-input",
                        value <-- valRef.signal,
                        onInput.mapToValue --> valRef.writer,
                        onInput.mapToValue.runWith(v => valRef.set(v))
                      )
                    ),
                    div(
                      cls := "mp-field",
                      label(labelStyle, if isCs then "Max. použití" else "Max Uses"),
                      input(
                        typ         := "number",
                        cls         := "mp-input",
                        placeholder := (if isCs then "Neomezeno" else "Unlimited"),
                        value <-- maxRef.signal,
                        onInput.mapToValue --> maxRef.writer,
                        onInput.mapToValue.runWith(v => maxRef.set(v))
                      )
                    ),
                    div(
                      cls := "mp-field",
                      label(labelStyle, if isCs then "Platnost do (YYYY-MM-DD)" else "Expires (YYYY-MM-DD)"),
                      input(
                        cls         := "mp-input",
                        placeholder := "2026-12-31",
                        value <-- expiresRef.signal,
                        onInput.mapToValue --> expiresRef.writer,
                        onInput.mapToValue.runWith(v => expiresRef.set(v))
                      )
                    )
                  ),
                  div(
                    rowSm,
                    button(
                      cls := "mp-btn mp-btn-primary mp-btn-sm",
                      onClick.run({
                        for
                          rawCode <- codeRef.get.map(_.trim.toUpperCase)
                          kind    <- kindRef.get
                          vStr    <- valRef.get.map(_.trim)
                          mStr    <- maxRef.get.map(_.trim)
                          expStr  <- expiresRef.get.map(_.trim)
                          _       <-
                            if rawCode.isEmpty then state.errorBanner.set(Some("Promo code must not be empty."))
                            else
                              val validUntilOpt: Option[Instant] =
                                if expStr.isEmpty then None
                                else
                                  scala.util
                                    .Try(LocalDate.parse(expStr).atTime(23, 59, 59).toInstant(ZoneOffset.UTC))
                                    .toOption
                              if expStr.nonEmpty && validUntilOpt.isEmpty then
                                state.errorBanner
                                  .set(Some("Expiration date must use YYYY-MM-DD format (e.g. 2026-12-31)."))
                              else
                                val num     = scala.util.Try(BigDecimal(vStr)).getOrElse(BigDecimal(10))
                                val benefit = kind match
                                  case "fixed"        => PromoBenefit.FixedAmountOff(Price(Money(num), Currency.CZK))
                                  case "freeDelivery" => PromoBenefit.FreeDelivery
                                  case _              =>
                                    PromoBenefit
                                      .PercentageOff(Percentage.unsafe(num.min(BigDecimal(90)).max(BigDecimal(1))))
                                val promo = PromoCode(
                                  id = DiscountCodeId.unsafe(s"promo-${rawCode.toLowerCase}"),
                                  code = NonEmptyString.unsafe(rawCode),
                                  benefit = benefit,
                                  constraints = PromoConstraints(
                                    validUntil = validUntilOpt,
                                    maxUses = mStr.toIntOption.filter(_ > 0)
                                  ),
                                  isActive = true
                                )
                                ((state
                                  .savePromoCode(promo) *> codeRef.set("")) *> expiresRef.set("")) *> onClose()
                        yield ()
                      }),
                      child.text <-- state.i18n.t("adm-pri-promo-create")
                    ),
                    button(
                      cls := "mp-btn mp-btn-ghost mp-btn-sm",
                      onClick.run(onClose()),
                      child.text <-- state.i18n.t("adm-cat-cancel")
                    )
                  )
                )
            )
          )
        else None,
      renderDetail = Some { p =>
        val promoMenuItems = List(
          ActionMenu.Item(
            label =
              if p.isActive then span(child.text <-- state.i18n.t("adm-pri-promo-deactivate"))
              else span(child.text <-- state.i18n.t("adm-pri-promo-activate")),
            onClick = () => state.togglePromoActive(p.id, !p.isActive),
            tone = if p.isActive then ActionMenu.ItemTone.Amber else ActionMenu.ItemTone.Primary
          ),
          ActionMenu.Item(
            label = span(child.text <-- state.i18n.t("adm-cat-delete")),
            onClick = () =>
              dialog.open(
                ConfirmDialog.Config(
                  title = if isCs then "Smazat slevový kód" else "Delete Promo Code",
                  message = if isCs then s"Opravdu chcete smazat slevový kód „${p.code.value}“?"
                  else s"Delete promo code “${p.code.value}”?",
                  confirmLabel = if isCs then "Smazat" else "Delete",
                  cancelLabel = if isCs then "Zrušit" else "Cancel",
                  tone = mpbuilder.ui.kit.components.ButtonTone.Danger,
                  onConfirm = _ => state.deletePromoCode(p.id)
                )
              ),
            tone = ActionMenu.ItemTone.Danger,
            dividerBefore = true
          )
        )

        div(
          stackMd,
          div(
            cls := "mp-detail-head",
            div(
              cls := "mp-detail-head-row",
              h3(margin := "0", fontSize := "17px", fontWeight := "800", color := ink, p.code.value),
              if canManage then
                actionMenu.render(
                  key = s"promo-${p.id.value}",
                  buttonLabel = span(if isCs then "Akce" else "Actions"),
                  items = promoMenuItems
                )
              else emptyNode
            ),
            div(
              cls := "mp-detail-tags-row",
              badge(benefitLabel(p), BadgeTone.Brand),
              promoStatusBadge(p.lifecycleStatus(now), isCs),
              badge(p.id.value, BadgeTone.Neutral)
            )
          ),
          div(
            stackXs,
            span(smallText, s"${if isCs then "Vytvořeno" else "Created"}: ${formatInstant(p.createdAt)}"),
            span(
              smallText,
              s"${if isCs then "Využití" else "Usage"}: ${p.constraints.currentUses} / ${p.constraints.maxUses.map(_.toString).getOrElse("∞")}"
            ),
            p.constraints.validFrom
              .map(v => span(smallText, s"${if isCs then "Platnost od" else "Valid From"}: ${formatInstant(v)}"))
              .getOrElse(emptyNode),
            p.constraints.validUntil
              .map(v => span(smallText, s"${if isCs then "Platnost do" else "Valid Until"}: ${formatInstant(v)}"))
              .getOrElse(emptyNode)
          ),
          div(
            rowWrap,
            p.constraints.minimumOrderNet.map(m => badge(s"Min net: ${m.value}", BadgeTone.Amber)).getOrElse(emptyNode),
            if p.constraints.allowedSegments.nonEmpty then
              badge(s"Segments: ${p.constraints.allowedSegments.mkString(", ")}", BadgeTone.Neutral)
            else emptyNode,
            if p.constraints.allowedCategories.nonEmpty then
              badge(s"Categories: ${p.constraints.allowedCategories.map(_.value).mkString(", ")}", BadgeTone.Neutral)
            else emptyNode
          )
        )
      },
      emptyMessage =
        if isCs then "Žádné slevové kódy neodpovídají filtru." else "No promo codes match the current filter.",
      locale = Languages.toLocale(lang)
    )

  private def renderAgreements(
      state: BackofficeState,
      agreements: List[CustomerPriceAgreement],
      customers: List[CustomerView],
      catalog: Option[ProductCatalog],
      focusCustOpt: Option[CustomerId],
      tableState: VarRef[DataTable.State[String]],
      dialog: ConfirmDialog.Handle,
      actionMenu: ActionMenu.Handle,
      canManage: Boolean,
      createSession: AgreementEditorView.Session,
      editSession: AgreementEditorView.Session,
      editKeyRef: VarRef[Option[String]],
      lang: Language
  ): Node =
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
              div(rowXs, tierBadge(t), span(smallText, if isCs then "Výchozí pro hladinu" else "Tier Default"))
            case AgreementTarget.SpecificCustomer(cid) =>
              div(
                rowXs,
                badge(if isCs then "Zákazník" else "Customer", BadgeTone.Brand),
                span(fontWeight := "700", color := ink, targetDisplay(a.target))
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
            case None    => span(smallText, "—")
      ),
      DataTable.Column[CustomerPriceAgreement](
        id = "minOrder",
        header = if isCs then "Min. objednávka" else "Min Order Override",
        numericSortKey = Some(a => a.minimumOrderOverride.map(_.value).getOrElse(BigDecimal(0))),
        cell = a =>
          a.minimumOrderOverride match
            case Some(m) => span(fontWeight := "600", color := ink, formatMoney(m, a.currency, lang))
            case None    => span(smallText, "—")
      ),
      DataTable.Column[CustomerPriceAgreement](
        id = "scoped",
        header = if isCs then "Položkové slevy" else "Scoped Discounts",
        numericSortKey = Some(a => BigDecimal(scopedCount(a))),
        alignRight = true,
        cell = a =>
          val total = scopedCount(a)
          if total > 0 then badge(s"$total", BadgeTone.Brand) else span(smallText, "0")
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

    div(
      stackMd, // Focus customer banner (when deep-linked from CustomerManagerView)
      focusCustOpt match {
        case Some(cid) =>
          div(
            rowBetween,
            flexWrap        := "wrap",
            padding         := "10px 14px",
            borderRadius    := "12px",
            backgroundColor := brandSoft,
            border          := s"1px solid ${brandBorder}",
            span(
              fontSize   := "13px",
              fontWeight := "700",
              color      := brandDark,
              if isCs then s"Filtrováno pro zákazníka: ${targetDisplay(AgreementTarget.SpecificCustomer(cid))}"
              else s"Filtered for customer: ${targetDisplay(AgreementTarget.SpecificCustomer(cid))}"
            ),
            button(
              cls := "mp-btn mp-btn-secondary mp-btn-sm",
              onClick.run(state.pricingFocusCustomerId.set(None)),
              if isCs then "Zobrazit všechny smlouvy"
              else "Show All Agreements"
            )
          )
        case None => emptyNode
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
                buttonLabel = div(display.contents, span("+ "), child.text <-- state.i18n.t("adm-pri-agr-create")),
                title = span(child.text <-- state.i18n.t("adm-pri-agr-create")),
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
                    onDone = () => createSession.load(newDraft) *> onClose()
                  )
              )
            )
          else None,
        renderDetail = Some { a =>
          val key = agreementKey(a)
          div(
            display.contents,
            child <-- editKeyRef.map({ ekOpt =>
              val isEditing                           = ekOpt.contains(key) && canManage
              val agrMenuItems: List[ActionMenu.Item] =
                List(
                  if !isEditing then
                    Some(
                      ActionMenu.Item(
                        label = span(child.text <-- state.i18n.t("adm-pri-agr-edit")),
                        onClick = () => editSession.load(AgreementDraft.from(a)) *> editKeyRef.set(Some(key)),
                        tone = ActionMenu.ItemTone.Primary
                      )
                    )
                  else None,
                  Some(
                    ActionMenu.Item(
                      label = span(child.text <-- state.i18n.t("adm-pri-agr-edit-json")),
                      onClick = () =>
                        ((editSession
                          .load(AgreementDraft.from(a)) *> editSession.json.set(
                          AgreementJson.encode(a)
                        )) *> editSession.mode.set(AgreementEditorView.Mode.Json)) *> editKeyRef.set(Some(key))
                    )
                  ),
                  Some(
                    ActionMenu.Item(
                      label = span(child.text <-- state.i18n.t("adm-cat-delete")),
                      onClick = () =>
                        dialog.open(
                          ConfirmDialog.Config(
                            title = if isCs then "Smazat cenovou smlouvu" else "Delete Price Agreement",
                            message = if isCs then s"Smazat smlouvu pro ${targetDisplay(a.target)} (${a.currency})?"
                            else s"Delete agreement for ${targetDisplay(a.target)} (${a.currency})?",
                            confirmLabel = if isCs then "Smazat" else "Delete",
                            cancelLabel = if isCs then "Zrušit" else "Cancel",
                            tone = mpbuilder.ui.kit.components.ButtonTone.Danger,
                            onConfirm = _ => state.deleteAgreement(a.target, a.currency)
                          )
                        ),
                      tone = ActionMenu.ItemTone.Danger,
                      dividerBefore = true
                    )
                  )
                ).flatten

              div(
                stackMd,
                div(
                  cls := "mp-detail-head",
                  div(
                    cls := "mp-detail-head-row",
                    h3(margin := "0", fontSize := "17px", fontWeight := "800", color := ink, targetDisplay(a.target)),
                    if canManage then
                      actionMenu.render(
                        key = s"agr-$key",
                        buttonLabel = span(if isCs then "Akce" else "Actions"),
                        items = agrMenuItems
                      )
                    else emptyNode
                  ),
                  div(
                    cls := "mp-detail-tags-row",
                    a.target match
                      case AgreementTarget.TierDefault(t)      => tierBadge(t)
                      case AgreementTarget.SpecificCustomer(_) =>
                        badge(if isCs then "Zákazník" else "Customer", BadgeTone.Brand),
                    badge(a.currency.toString, BadgeTone.Neutral),
                    a.globalDiscount
                      .map(d => badge(s"${if isCs then "Globální" else "Global"} −${d.value}%", BadgeTone.Emerald))
                      .getOrElse(emptyNode),
                    a.minimumOrderOverride
                      .map(m => badge(s"Min: ${formatMoney(m, a.currency, lang)}", BadgeTone.Amber))
                      .getOrElse(emptyNode)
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
                  div(
                    stackSm,
                    span(labelStyle, child.text <-- state.i18n.t("adm-pri-agr-rules")),
                    AgreementEditorView.renderSummary(a, catalog, lang),
                    if canManage then
                      div(
                        button(
                          cls := "mp-btn mp-btn-secondary mp-btn-sm",
                          onClick.run(editSession.load(AgreementDraft.from(a)) *> editKeyRef.set(Some(key))),
                          child.text <-- state.i18n.t("adm-pri-agr-edit")
                        )
                      )
                    else emptyNode
                  )
              )
            })
          )
        },
        emptyMessage =
          if isCs then "Žádné B2B smlouvy neodpovídají filtru." else "No B2B agreements match the current filter.",
        locale = Languages.toLocale(lang)
      )
    )

  private def renderPricelists(
      state: BackofficeState,
      pricelists: List[Pricelist],
      tableState: VarRef[DataTable.State[String]],
      canManage: Boolean,
      lang: Language
  ): Node =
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
            rowXs,
            span(fontWeight := "700", color := ink, r.pricelistId.value),
            badge(r.currency.toString, BadgeTone.Brand)
          )
      ),
      DataTable.Column[PricelistEntryRow](
        id = "id",
        header = if isCs then "ID sazby" else "Rate ID",
        sortKey = Some(_.entry.id.value),
        cell = r => span(fontWeight := "600", color := inkSecondary, r.entry.id.value)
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
          val tone = if r.entry.phase == ChargePhase.OneTimeSetup then BadgeTone.Amber else BadgeTone.Neutral
          badge(r.entry.phase.toString, tone)
      ),
      DataTable.Column[PricelistEntryRow](
        id = "rate",
        header = if isCs then "Model sazby" else "Rate Model",
        sortKey = Some(_.entry.rate.toString),
        cell = r => span(fontSize := "12px", fontWeight := "700", color := ink, r.entry.rate.toString)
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

    div(
      stackMd, // Pricelist metadata header cards
      div(
        rowWrap,
        pricelists.sortBy(_.currency.toString).map { pl =>
          div(
            cls      := "mp-card",
            flexGrow := 1.0,
            minWidth := "280px",
            gap      := "8px",
            div(
              rowBetween,
              flexWrap := "wrap",
              div(
                rowXs,
                span(fontWeight := "800", color := ink, s"${pl.id.value} (${pl.currency})"),
                badge(s"v${pl.version.value}", BadgeTone.Brand)
              ),
              if canManage then
                button(
                  cls := "mp-btn mp-btn-secondary mp-btn-sm",
                  onClick.run(state.savePricelist(pl.copy(version = bumpVersion(pl.version)))),
                  if isCs then "Navýšit verzi" else "Bump Version"
                )
              else emptyNode
            ),
            div(
              rowWrap,
              badge(s"${pl.entries.size} ${if isCs then "sazeb" else "rates"}", BadgeTone.Neutral),
              badge(s"VAT ${pl.taxPolicy.defaultRate.value}%", BadgeTone.Neutral),
              badge(s"${pl.volumeCurves.size} ${if isCs then "obj. křivek" else "vol. curves"}", BadgeTone.Neutral),
              pl.minimumOrderNet
                .map(m => badge(s"Min: ${formatMoney(m, pl.currency, lang)}", BadgeTone.Amber))
                .getOrElse(emptyNode)
            )
          )
        }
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
          div(
            stackMd,
            div(
              cls := "mp-detail-head",
              div(
                cls := "mp-detail-head-row",
                h3(margin := "0", fontSize := "17px", fontWeight := "800", color := ink, r.entry.id.value)
              ),
              div(
                cls := "mp-detail-tags-row",
                badge(s"${r.pricelistId.value} v${r.version.value}", BadgeTone.Brand),
                badge(r.currency.toString, BadgeTone.Neutral),
                badge(
                  r.entry.phase.toString,
                  if r.entry.phase == ChargePhase.OneTimeSetup then BadgeTone.Amber else BadgeTone.Neutral
                )
              )
            ),
            div(
              stackXs,
              span(fontSize := "13px", color := ink, s"${if isCs then "Cíl" else "Target"}: ${r.entry.target}"),
              span(smallText, s"${if isCs then "Rozsah (Scope)" else "Scope"}: ${r.entry.scope}"),
              span(
                fontSize   := "13px",
                fontWeight := "700",
                color      := brand,
                s"${if isCs then "Cenový model" else "Rate Model"}: ${r.entry.rate}"
              )
            )
          )
        },
        emptyMessage =
          if isCs then "Žádné sazby neodpovídají filtru." else "No pricelist entries match the current filter.",
        locale = Languages.toLocale(lang)
      )
    )

  private def renderCostSheets(
      state: BackofficeState,
      sheets: List[ProductionCostSheet],
      canManage: Boolean,
      overheadRef: VarRef[String]
  ): Node =
    div(
      stackMd,
      sheets.sortBy(_.currency.toString).map { cs =>
        div(
          cls := "mp-card",
          div(
            rowBetween,
            flexWrap := "wrap",
            div(
              rowSm,
              h2(sectionTitle, margin := "0", s"Production Cost Sheet (${cs.currency})"),
              badge(s"${cs.entries.size} cost rules", BadgeTone.Neutral),
              badge(s"Overhead ×${cs.overheadFactor}", BadgeTone.Brand)
            ),
            if canManage then
              div(
                rowXs,
                input(
                  cls   := "mp-input",
                  width := "100px",
                  value <-- overheadRef.signal,
                  onInput.mapToValue --> overheadRef.writer,
                  onInput.mapToValue.runWith(v => overheadRef.set(v))
                ),
                button(
                  cls := "mp-btn mp-btn-primary mp-btn-sm",
                  onClick.run({
                    overheadRef.get.flatMap { s =>
                      val factor =
                        scala.util.Try(BigDecimal(s.trim)).getOrElse(cs.overheadFactor).max(BigDecimal("1.0"))
                      state.saveCostSheet(cs.copy(overheadFactor = factor))
                    }
                  }),
                  child.text <-- state.i18n.t("adm-pri-cost-save")
                )
              )
            else emptyNode
          ),
          div(
            stackXs,
            cs.entries.map { e =>
              div(
                rowBetween,
                fontSize        := "12px",
                padding         := "6px 10px",
                borderRadius    := "8px",
                backgroundColor := surfaceAlt,
                span(color      := inkSecondary, e.target.toString),
                span(fontWeight := "600", color := ink, e.rate.toString)
              )
            }
          )
        )
      }
    )

  private def statBox(lbl: Node, valueText: String, accent: String): Node =
    div(
      cls := "mp-kpi-card",
      span(smallText, fontWeight := "600", lbl),
      span(fontSize              := "20px", fontWeight := "800", color := accent, valueText)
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
