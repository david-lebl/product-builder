package mpbuilder.admin.views

import com.raquo.laminar.api.L.*
import mpbuilder.admin.state.BackofficeState
import mpbuilder.admin.views.pricing.*
import mpbuilder.shared.Language
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.{ActionMenu, ConfirmDialog, TabBar}
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Pricing workspace: margin simulator, promo codes, B2B price agreements, pricelists and production cost sheets. */
object PricingManagerView:

  def render(state: BackofficeState): HtmlElement =
    val dialog     = ConfirmDialog.Handle("pricing-dialog")
    val actionMenu = ActionMenu.Handle()
    val i18n       = state.i18n
    val tab        = state.pricingFocusTab

    val simulator  = MarginSimulator(state).ui
    val promos     = PromoCodesTab.render(state, dialog, actionMenu)
    val agreements = AgreementsTab.render(state, dialog, actionMenu)
    val pricelists = PricelistsTab.render(state)
    val costs      = CostSheetsTab.render(state)

    val counts = state.promoCodes.signal.combineWithFn(
      state.agreements.signal,
      state.pricelists.signal,
      state.costSheets.signal
    )((promos, agreements, pricelists, costs) =>
      (promos.size, agreements.size, pricelists.map(_.entries.size).sum, costs.size)
    )

    val readOnly = state.auth.signal
      .combineWithFn(tab.signal)((auth, active) => !state.canManage(auth) && active != "simulator")
      .distinct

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
          child.text <-- i18n.t("adm-pri-title")
        ),
        p(mutedText, margin := "0", child.text <-- i18n.t("adm-pri-subtitle"))
      ),
      child.maybe <-- readOnly.combineWithFn(i18n.t("adm-pri-readonly"), i18n.t("adm-pri-readonly-text"))(
        (locked, title, text) => Option.when(locked)(alertBanner(BadgeTone.Amber, span(title), List(text)))
      ),
      child <-- tab.signal.combineWithFn(counts, i18n.language) {
        case (active, (promoCount, agreementCount, entryCount, costCount), lang) =>
          val isCs = lang == Language.Cs
          TabBar.render[String](
            items = List(
              TabBar.TabItem("simulator", if isCs then "Simulátor marže" else "Margin Simulator", None),
              TabBar.TabItem("promos", if isCs then "Slevové kódy" else "Promo Codes", Some(promoCount)),
              TabBar.TabItem("agreements", if isCs then "B2B smlouvy" else "B2B Agreements", Some(agreementCount)),
              TabBar.TabItem("pricelists", if isCs then "Ceníky" else "Pricelists", Some(entryCount)),
              TabBar.TabItem("costs", if isCs then "Nákladové listy" else "Cost Sheets", Some(costCount))
            ),
            active = active,
            onSelect = tab.set
          )
      },
      child <-- tab.signal.map {
        case "promos"     => promos
        case "agreements" => agreements
        case "pricelists" => pricelists
        case "costs"      => costs
        case _            => simulator
      },
      dialog.render(using i18n)
    )
