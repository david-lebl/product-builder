package mpbuilder.admin.views

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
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

  private def promoStatusBadge(st: PromoLifecycleStatus, isCs: Boolean): UI = st match
    case PromoLifecycleStatus.Active    => badge(if isCs then "Aktivní" else "Active", BadgeTone.Emerald)
    case PromoLifecycleStatus.Expired   => badge(if isCs then "Expirovaný" else "Expired", BadgeTone.Rose)
    case PromoLifecycleStatus.Exhausted => badge(if isCs then "Vyčerpaný" else "Exhausted", BadgeTone.Amber)
    case PromoLifecycleStatus.Inactive  => badge(if isCs then "Neaktivní" else "Inactive", BadgeTone.Neutral)

  private def agreementKey(a: CustomerPriceAgreement): String = AgreementDraft.keyOf(a)

  def render(state: BackofficeState): IO[UI] =
    for
      dialog          <- ConfirmDialog.Handle.make
      actionMenu      <- ActionMenu.Handle.make
      promoTableState <- DataTable.makeState[DiscountCodeId](defaultSort = None, pageSize = 10)
      agrTableState   <- DataTable.makeState[String](defaultSort = None, pageSize = 10)
      plTableState    <- DataTable
        .makeState[String](defaultSort = Some(DataTable.SortSpec("id", ascending = true)), pageSize = 25)
      // Margin Simulator refs
      simCatRef    <- Ref.init("")
      simPresetRef <- Ref.init("")
      simQtyRef    <- Ref.init("500")
      simCurRef    <- Ref.init[Currency](Currency.CZK)
      simSpeedRef  <- Ref.init[ManufacturingSpeed](ManufacturingSpeed.Standard)
      simTierRef   <- Ref.init("None")
      simPromoRef  <- Ref.init("")
      simResultRef <- Ref.init[Option[MarginSimulationResult]](None)
      // Promo form refs
      promoCodeRef    <- Ref.init("")
      promoKindRef    <- Ref.init("percent")
      promoValRef     <- Ref.init("15")
      promoMaxRef     <- Ref.init("")
      promoExpiresRef <- Ref.init("")
      // B2B agreement editor sessions (create panel / detail panel) + key of the agreement being edited
      agrCreate     <- AgreementEditorView.Session.make(AgreementDraft())
      agrEdit       <- AgreementEditorView.Session.make(AgreementDraft())
      agrEditKeyRef <- Ref.init[Option[String]](None)
      // Cost sheet overhead edit ref
      overheadRef <- Ref.init("1.15")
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

            div(
              cls   := "mp-stack-md",
              width := "100%",
              div(
                cls := "mp-stack-xs",
                h1(
                  margin     := "0px",
                  fontSize   := "24px",
                  fontWeight := ("800"),
                  color      := ink,
                  state.i18n.t("adm-pri-title")
                ),
                p(cls := "mp-muted", margin := "0px", state.i18n.t("adm-pri-subtitle"))
              ),
              if !canManage && activeTab != "simulator" then
                alertBanner(
                  BadgeTone.Amber,
                  span(if isCs then "Pouze čtení" else "Read-Only"),
                  List(if isCs then "Úpravy cen a slev vyžadují roli Manager nebo Admin."
                  else "Pricing & promo mutations require Manager or Admin role.")
                )
              else UI.empty, // Underline TabBar (distinct from rounded filter chips)
              TabBar.render[String](
                items = tabs,
                active = activeTab,
                onSelect = t => state.pricingFocusTab.set(t)
              ),
              (activeTab match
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
            )
        },
        dialog.render
      )

  // Every `<select>` below marks its current `<option>` as `selected`: a re-rendered region builds fresh
  // `<select>`s, which start on their first option unless one is marked (e.g. right after picking a value).
  private[admin] def renderSimulator(
      state: BackofficeState,
      catOpt: Option[mpbuilder.catalog.ProductCatalog],
      simCatRef: Ref[String],
      simPresetRef: Ref[String],
      simQtyRef: Ref[String],
      simCurRef: Ref[Currency],
      simSpeedRef: Ref[ManufacturingSpeed],
      simTierRef: Ref[String],
      simPromoRef: Ref[String],
      simResultRef: Ref[Option[MarginSimulationResult]],
      lang: Language
  ): UI =
    catOpt match
      case None      => div(cls := "mp-card", span(cls := "mp-muted", "Loading catalog..."))
      case Some(cat) =>
        val catsWithPresets = cat.categories.values.toList.filter(_.presets.nonEmpty).sortBy(_.id.value)

        def resolve(catRaw: String, presetRaw: String) =
          val c = catsWithPresets.find(_.id.value == catRaw).orElse(catsWithPresets.headOption)
          val p = c.flatMap(cc => cc.presets.find(_.id.value == presetRaw).orElse(cc.presets.headOption))
          (c, p)

        // Reads every input at run time (not values captured by the last render), so the simulation
        // always reflects what is currently entered.
        val runSim: IO[Unit] =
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
                state.simulateMargin(cmd).map(simResultRef.set)
              case _ => IO.unit: IO[Unit]
          yield ()

        // Selection changes re-run the simulation immediately once a result is shown.
        def rerunIfShown: IO[Unit] =
          simResultRef.get.flatMap(r => if r.isDefined then runSim else IO.unit)

        val simSignal =
          simCatRef
            .combineLatest(simPresetRef)
            .combineLatest(simCurRef)
            .combineLatest(simSpeedRef)
            .combineLatest(simTierRef)
            .combineLatest(simResultRef)

        simSignal.render { case (((((selCatRaw, selPresetRaw), cur), speed), tierStr), resOpt) =>
          val (activeCat, activePre) = resolve(selCatRaw, selPresetRaw)
          val presets                = activeCat.map(_.presets).getOrElse(Nil)
          val activeCatId            = activeCat.map(_.id.value).getOrElse("")
          val activePreId            = activePre.map(_.id.value).getOrElse("")

          div(
            cls := "mp-stack-md",
            div(
              cls := "mp-card",
              h2(cls := "mp-section-title", margin := "0px", state.i18n.t("adm-pri-tab-simulator")),
              div(
                cls := "mp-field-row",
                div(
                  cls := "mp-field",
                  label(cls := "mp-label", if lang == Language.Cs then "Kategorie" else "Category"),
                  select(
                    cls := "mp-input",
                    bindValue(activeCatId),
                    onChange.mapToValue.runWith({ v =>
                      val firstPre = catsWithPresets
                        .find(_.id.value == v)
                        .flatMap(_.presets.headOption)
                        .map(_.id.value)
                        .getOrElse("")
                      simPresetRef.set(firstPre).flatMap(_ => simCatRef.set(v)).flatMap(_ => rerunIfShown)
                    }),
                    catsWithPresets
                      .map(c => option(bindValue(c.id.value), selected.bind(c.id.value == activeCatId), c.name(lang)))
                  )
                ),
                div(
                  cls := "mp-field",
                  label(cls := "mp-label", if lang == Language.Cs then "Šablona" else "Preset"),
                  select(
                    cls := "mp-input",
                    bindValue(activePreId),
                    onChange.mapToValue.runWith(v => simPresetRef.set(v).flatMap(_ => rerunIfShown)),
                    presets.map(p =>
                      option(bindValue(p.id.value), selected.bind(p.id.value == activePreId), p.name(lang))
                    )
                  )
                ),
                div(
                  cls := "mp-field",
                  label(
                    cls := "mp-label",
                    if lang == Language.Cs then "Množství (ks)" else "Quantity (pcs)"
                  ), // Text input + digit filter (not type="number"): number inputs lose the caret on re-render.
                  input(
                    cls := "mp-input",
                    inputFilter(InputFilter.Digits),
                    bindValue(simQtyRef),
                    onInput.mapToValue.runWith(v => simQtyRef.set(v)),
                    onChange.mapToValue.runWith(v => simQtyRef.set(v).flatMap(_ => rerunIfShown))
                  )
                )
              ),
              div(
                cls := "mp-field-row",
                div(
                  cls := "mp-field",
                  label(cls := "mp-label", if lang == Language.Cs then "Měna" else "Currency"),
                  select(
                    cls := "mp-input",
                    bindValue(cur.toString),
                    onChange.mapToValue.runWith(v =>
                      Currency.values
                        .find(_.toString == v)
                        .map(c => simCurRef.set(c).flatMap(_ => rerunIfShown))
                        .getOrElse(IO.unit)
                    ),
                    List(Currency.CZK, Currency.USD)
                      .map(c => option(bindValue(c.toString), selected.bind(c == cur), c.toString))
                  )
                ),
                div(
                  cls := "mp-field",
                  label(cls := "mp-label", if lang == Language.Cs then "Rychlost výroby" else "Speed"),
                  select(
                    cls := "mp-input",
                    bindValue(speed.toString),
                    onChange.mapToValue.runWith(v =>
                      ManufacturingSpeed.values
                        .find(_.toString == v)
                        .map(sp => simSpeedRef.set(sp).flatMap(_ => rerunIfShown))
                        .getOrElse(IO.unit)
                    ),
                    ManufacturingSpeed.values.toList
                      .map(s => option(bindValue(s.toString), selected.bind(s == speed), speedLabel(s, lang)))
                  )
                ),
                div(
                  cls := "mp-field",
                  label(cls := "mp-label", if lang == Language.Cs then "Cenová hladina" else "Customer Tier"),
                  select(
                    cls := "mp-input",
                    bindValue(tierStr),
                    onChange.mapToValue.runWith(v => simTierRef.set(v).flatMap(_ => rerunIfShown)),
                    (None :: CustomerTier.values.toList.map(Some(_))).map {
                      case None =>
                        option(
                          bindValue("None"),
                          selected.bind(tierStr == "None"),
                          if lang == Language.Cs then "Veřejná (Walk-in)"
                          else "Public (Walk-in)"
                        )
                      case Some(t) => option(bindValue(t.toString), selected.bind(tierStr == t.toString), t.toString)
                    }
                  )
                ),
                div(
                  cls := "mp-field",
                  label(
                    cls := "mp-label",
                    if lang == Language.Cs then "Slevový kód (volitelně)" else "Promo Code (optional)"
                  ),
                  input(
                    cls := "mp-input",
                    placeholder.bind("SAVE10"),
                    bindValue(simPromoRef),
                    onInput.mapToValue.runWith(v => simPromoRef.set(v)),
                    onChange.mapToValue.runWith(v => simPromoRef.set(v).flatMap(_ => rerunIfShown))
                  )
                )
              ),
              div(
                cls := "mp-row-sm",
                button(cls := "mp-btn mp-btn-primary", onClick.run(runSim), state.i18n.t("adm-pri-sim-run"))
              )
            ),
            (resOpt match
              case None      => UI.empty
              case Some(res) =>
                val marginTone =
                  if res.margin.isBelowCost then BadgeTone.Rose
                  else if res.margin.warnings.nonEmpty then BadgeTone.Amber
                  else BadgeTone.Emerald
                val marginPct = res.margin.marginPercent.setScale(1, BigDecimal.RoundingMode.HALF_UP)

                div(
                  cls := "mp-card",
                  div(
                    cls      := "mp-row-between",
                    flexWrap := "wrap",
                    h2(
                      cls    := "mp-section-title",
                      margin := "0px",
                      s"${activeCat.map(_.name(lang)).getOrElse("")} — ${res.quote.quantity.value} pcs"
                    ),
                    badge(s"Margin $marginPct%", marginTone)
                  ),
                  div(
                    cls := "mp-kpi-grid",
                    statBox(
                      state.i18n.t("adm-pri-sim-net"),
                      formatMoney(res.quote.netTotal, res.quote.currency, lang),
                      ink
                    ),
                    statBox(
                      state.i18n.t("adm-pri-sim-gross"),
                      formatMoney(res.quote.grossTotal, res.quote.currency, lang),
                      brand
                    ),
                    statBox(
                      state.i18n.t("adm-pri-sim-cost"),
                      formatMoney(res.margin.productionCostNet, res.quote.currency, lang),
                      inkSecondary
                    ),
                    statBox(
                      state.i18n.t("adm-pri-sim-margin"),
                      s"${formatMoney(res.margin.marginNet, res.quote.currency, lang)} ($marginPct%)",
                      if res.margin.isBelowCost then rose else emerald
                    ),
                    statBox(state.i18n.t("adm-pri-sim-sheets"), res.sheetsUsedTotal.toString, ink)
                  ),
                  if res.margin.warnings.isEmpty then
                    alertBanner(
                      BadgeTone.Emerald,
                      state.i18n.t("adm-pri-sim-warnings"),
                      List(if lang == Language.Cs then "Zdravá marže — nad výrobními náklady i prahem."
                      else "Healthy margin — above production cost and threshold.")
                    )
                  else
                    alertBanner(
                      if res.margin.isBelowCost then BadgeTone.Rose else BadgeTone.Amber,
                      state.i18n.t("adm-pri-sim-warnings"),
                      res.margin.warnings.map(_.toString)
                    )
                )
            )
          )
        }

  private def renderPromos(
      state: BackofficeState,
      promos: List[PromoCode],
      tableState: Ref[DataTable.State[DiscountCodeId]],
      dialog: ConfirmDialog.Handle,
      actionMenu: ActionMenu.Handle,
      canManage: Boolean,
      codeRef: Ref[String],
      kindRef: Ref[String],
      valRef: Ref[String],
      maxRef: Ref[String],
      expiresRef: Ref[String],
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
              buttonLabel = UI.fragment(span("+ "), state.i18n.t("adm-pri-promo-create")),
              title = span(state.i18n.t("adm-pri-promo-create")),
              renderForm = onClose =>
                div(
                  cls := "mp-stack-md",
                  div(
                    cls := "mp-field-row",
                    div(
                      cls := "mp-field",
                      label(cls := "mp-label", if isCs then "Kód" else "Code"),
                      input(
                        cls := "mp-input",
                        placeholder.bind("SPRING20"),
                        bindValue(codeRef),
                        onInput.mapToValue.runWith(v => codeRef.set(v))
                      )
                    ),
                    div(
                      cls := "mp-field",
                      label(cls := "mp-label", if isCs then "Typ slevy" else "Benefit"),
                      kindRef.render { k =>
                        select(
                          cls := "mp-input",
                          bindValue(k),
                          onChange.mapToValue.runWith(v => kindRef.set(v)),
                          option(
                            bindValue("percent"),
                            selected.bind(k == "percent"),
                            if isCs then "Procentuální sleva (%)"
                            else "Percentage Off (%)"
                          ),
                          option(
                            bindValue("fixed"),
                            selected.bind(k == "fixed"),
                            if isCs then "Pevná částka (CZK)" else "Fixed Amount (CZK)"
                          ),
                          option(
                            bindValue("freeDelivery"),
                            selected.bind(k == "freeDelivery"),
                            if isCs then "Doprava zdarma" else "Free Delivery"
                          )
                        )
                      }
                    )
                  ),
                  div(
                    cls := "mp-field-row",
                    div(
                      cls := "mp-field",
                      label(cls := "mp-label", if isCs then "Hodnota" else "Value"),
                      input(
                        tpe := "number",
                        cls := "mp-input",
                        bindValue(valRef),
                        onInput.mapToValue.runWith(v => valRef.set(v))
                      )
                    ),
                    div(
                      cls := "mp-field",
                      label(cls := "mp-label", if isCs then "Max. použití" else "Max Uses"),
                      input(
                        tpe := "number",
                        cls := "mp-input",
                        placeholder.bind(if isCs then "Neomezeno" else "Unlimited"),
                        bindValue(maxRef),
                        onInput.mapToValue.runWith(v => maxRef.set(v))
                      )
                    ),
                    div(
                      cls := "mp-field",
                      label(cls := "mp-label", if isCs then "Platnost do (YYYY-MM-DD)" else "Expires (YYYY-MM-DD)"),
                      input(
                        cls := "mp-input",
                        placeholder.bind("2026-12-31"),
                        bindValue(expiresRef),
                        onInput.mapToValue.runWith(v => expiresRef.set(v))
                      )
                    )
                  ),
                  div(
                    cls := "mp-row-sm",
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
                                state
                                  .savePromoCode(promo)
                                  .flatMap(_ => codeRef.set(""))
                                  .flatMap(_ => expiresRef.set(""))
                                  .flatMap(_ => onClose())
                        yield ()
                      }),
                      state.i18n.t("adm-pri-promo-create")
                    ),
                    button(
                      cls := "mp-btn mp-btn-ghost mp-btn-sm",
                      onClick.run(onClose()),
                      state.i18n.t("adm-cat-cancel")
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
                  tone = ConfirmDialog.DialogTone.Danger,
                  onConfirm = _ => state.deletePromoCode(p.id)
                )
              ),
            tone = ActionMenu.ItemTone.Danger,
            dividerBefore = true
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
                actionMenu.render(
                  key = s"promo-${p.id.value}",
                  buttonLabel = span(if isCs then "Akce" else "Actions"),
                  items = promoMenuItems
                )
              else UI.empty
            ),
            div(
              cls := "mp-detail-tags-row",
              badge(benefitLabel(p), BadgeTone.Brand),
              promoStatusBadge(p.lifecycleStatus(now), isCs),
              badge(p.id.value, BadgeTone.Neutral)
            )
          ),
          div(
            cls := "mp-stack-xs",
            span(cls := "mp-small", s"${if isCs then "Vytvořeno" else "Created"}: ${formatInstant(p.createdAt)}"),
            span(
              cls := "mp-small",
              s"${if isCs then "Využití" else "Usage"}: ${p.constraints.currentUses} / ${p.constraints.maxUses.map(_.toString).getOrElse("∞")}"
            ),
            p.constraints.validFrom
              .map(v =>
                span(cls := "mp-small", s"${if isCs then "Platnost od" else "Valid From"}: ${formatInstant(v)}")
              )
              .getOrElse(UI.empty),
            p.constraints.validUntil
              .map(v =>
                span(cls := "mp-small", s"${if isCs then "Platnost do" else "Valid Until"}: ${formatInstant(v)}")
              )
              .getOrElse(UI.empty)
          ),
          div(
            cls := "mp-row-wrap",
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
        if isCs then "Žádné slevové kódy neodpovídají filtru." else "No promo codes match the current filter.",
      locale = Languages.toLocale(lang)
    )

  private def renderAgreements(
      state: BackofficeState,
      agreements: List[CustomerPriceAgreement],
      customers: List[CustomerView],
      catalog: Option[ProductCatalog],
      focusCustOpt: Option[CustomerId],
      tableState: Ref[DataTable.State[String]],
      dialog: ConfirmDialog.Handle,
      actionMenu: ActionMenu.Handle,
      canManage: Boolean,
      createSession: AgreementEditorView.Session,
      editSession: AgreementEditorView.Session,
      editKeyRef: Ref[Option[String]],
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
              div(
                cls := "mp-row-xs",
                tierBadge(t),
                span(cls := "mp-small", if isCs then "Výchozí pro hladinu" else "Tier Default")
              )
            case AgreementTarget.SpecificCustomer(cid) =>
              div(
                cls := "mp-row-xs",
                badge(if isCs then "Zákazník" else "Customer", BadgeTone.Brand),
                span(fontWeight := ("700"), color := ink, targetDisplay(a.target))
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
          if total > 0 then badge(s"$total", BadgeTone.Brand) else span(cls := "mp-small", "0")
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
      cls := "mp-stack-md",
      ( // Focus customer banner (when deep-linked from CustomerManagerView)
        focusCustOpt match {
          case Some(cid) =>
            div(
              cls             := "mp-row-between",
              flexWrap        := "wrap",
              padding         := "10px 14px",
              borderRadius    := "12px",
              backgroundColor := brandSoft,
              border          := s"1px solid ${brandBorder}",
              span(
                fontSize   := "13px",
                fontWeight := ("700"),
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
          case None => UI.empty
        }
      ), // Agreements Universal DataTable (side-split detail & create-in-detail)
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
                buttonLabel = UI.fragment(span("+ "), state.i18n.t("adm-pri-agr-create")),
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
                    onDone = () => createSession.load(newDraft).flatMap(_ => onClose())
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
                      onClick = () => editSession.load(AgreementDraft.from(a)).flatMap(_ => editKeyRef.set(Some(key))),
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
                        .flatMap(_ => editSession.json.set(AgreementJson.encode(a)))
                        .flatMap(_ => editSession.mode.set(AgreementEditorView.Mode.Json))
                        .flatMap(_ => editKeyRef.set(Some(key)))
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
                          tone = ConfirmDialog.DialogTone.Danger,
                          onConfirm = _ => state.deleteAgreement(a.target, a.currency)
                        )
                      ),
                    tone = ActionMenu.ItemTone.Danger,
                    dividerBefore = true
                  )
                )
              ).flatten

            div(
              cls := "mp-stack-md",
              div(
                cls := "mp-detail-head",
                div(
                  cls := "mp-detail-head-row",
                  h3(margin := "0px", fontSize := "17px", fontWeight := ("800"), color := ink, targetDisplay(a.target)),
                  if canManage then
                    actionMenu.render(
                      key = s"agr-$key",
                      buttonLabel = span(if isCs then "Akce" else "Actions"),
                      items = agrMenuItems
                    )
                  else UI.empty
                ),
                div(
                  cls := "mp-detail-tags-row",
                  (a.target match
                    case AgreementTarget.TierDefault(t)      => tierBadge(t)
                    case AgreementTarget.SpecificCustomer(_) =>
                      badge(if isCs then "Zákazník" else "Customer", BadgeTone.Brand)
                  ),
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
                div(
                  cls := "mp-stack-sm",
                  span(cls := "mp-label", state.i18n.t("adm-pri-agr-rules")),
                  AgreementEditorView.renderSummary(a, catalog, lang),
                  if canManage then
                    div(
                      button(
                        cls := "mp-btn mp-btn-secondary mp-btn-sm",
                        onClick.run(editSession.load(AgreementDraft.from(a)).flatMap(_ => editKeyRef.set(Some(key)))),
                        state.i18n.t("adm-pri-agr-edit")
                      )
                    )
                  else UI.empty
                )
            )
          }
        },
        emptyMessage =
          if isCs then "Žádné B2B smlouvy neodpovídají filtru." else "No B2B agreements match the current filter.",
        locale = Languages.toLocale(lang)
      )
    )

  private def renderPricelists(
      state: BackofficeState,
      pricelists: List[Pricelist],
      tableState: Ref[DataTable.State[String]],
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
            badge(r.currency.toString, BadgeTone.Brand)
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
          val tone = if r.entry.phase == ChargePhase.OneTimeSetup then BadgeTone.Amber else BadgeTone.Neutral
          badge(r.entry.phase.toString, tone)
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

    div(
      cls := "mp-stack-md", // Pricelist metadata header cards
      div(
        cls := "mp-row-wrap",
        pricelists.sortBy(_.currency.toString).map { pl =>
          div(
            cls      := "mp-card",
            flexGrow := "1",
            minWidth := "280px",
            gap      := "8px",
            div(
              cls      := "mp-row-between",
              flexWrap := "wrap",
              div(
                cls := "mp-row-xs",
                span(fontWeight := ("800"), color := ink, s"${pl.id.value} (${pl.currency})"),
                badge(s"v${pl.version.value}", BadgeTone.Brand)
              ),
              if canManage then
                button(
                  cls := "mp-btn mp-btn-secondary mp-btn-sm",
                  onClick.run(state.savePricelist(pl.copy(version = bumpVersion(pl.version)))),
                  if isCs then "Navýšit verzi" else "Bump Version"
                )
              else UI.empty
            ),
            div(
              cls := "mp-row-wrap",
              badge(s"${pl.entries.size} ${if isCs then "sazeb" else "rates"}", BadgeTone.Neutral),
              badge(s"VAT ${pl.taxPolicy.defaultRate.value}%", BadgeTone.Neutral),
              badge(s"${pl.volumeCurves.size} ${if isCs then "obj. křivek" else "vol. curves"}", BadgeTone.Neutral),
              pl.minimumOrderNet
                .map(m => badge(s"Min: ${formatMoney(m, pl.currency, lang)}", BadgeTone.Amber))
                .getOrElse(UI.empty)
            )
          )
        }
      ), // Full Pricelist Rate Entries DataTable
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
            cls := "mp-stack-md",
            div(
              cls := "mp-detail-head",
              div(
                cls := "mp-detail-head-row",
                h3(margin := "0px", fontSize := "17px", fontWeight := ("800"), color := ink, r.entry.id.value)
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
              cls := "mp-stack-xs",
              span(fontSize := "13px", color := ink, s"${if isCs then "Cíl" else "Target"}: ${r.entry.target}"),
              span(cls      := "mp-small", s"${if isCs then "Rozsah (Scope)" else "Scope"}: ${r.entry.scope}"),
              span(
                fontSize   := "13px",
                fontWeight := ("700"),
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
      overheadRef: Ref[String]
  ): UI =
    div(
      cls := "mp-stack-md",
      sheets.sortBy(_.currency.toString).map { cs =>
        div(
          cls := "mp-card",
          div(
            cls      := "mp-row-between",
            flexWrap := "wrap",
            div(
              cls := "mp-row-sm",
              h2(cls := "mp-section-title", margin := "0px", s"Production Cost Sheet (${cs.currency})"),
              badge(s"${cs.entries.size} cost rules", BadgeTone.Neutral),
              badge(s"Overhead ×${cs.overheadFactor}", BadgeTone.Brand)
            ),
            if canManage then
              div(
                cls := "mp-row-xs",
                input(
                  cls   := "mp-input",
                  width := "100px",
                  bindValue(overheadRef),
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
                  state.i18n.t("adm-pri-cost-save")
                )
              )
            else UI.empty
          ),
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

  private def statBox(lbl: UI, valueText: String, accent: String): UI =
    div(
      cls := "mp-kpi-card",
      span(cls      := "mp-small", fontWeight := ("600"), lbl),
      span(fontSize := "20px", fontWeight     := ("800"), color := accent, valueText)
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
