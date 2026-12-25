package mpbuilder.admin.views.pricing

import com.raquo.laminar.api.L.{Button as _, *}
import mpbuilder.admin.state.BackofficeState
import mpbuilder.admin.state.StaffIssue.refuse
import mpbuilder.pricing.ProductionCostSheet
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.{Button, FormLayout, NumberField}
import mpbuilder.ui.kit.form.{Field, Form, Rule}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import zio.*

/** The production cost sheet of each currency, with its overhead factor editable. */
private[views] object CostSheetsTab:

  def render(state: BackofficeState): HtmlElement =
    div(
      stackMd,
      children <-- state.costSheets
        .mapDistinct(_.sortBy(_.currency.toString))
        .split(_.currency)((currency, initial, sheet) => card(state, currency, initial, sheet))
    )

  private def card(
      state: BackofficeState,
      currency: Currency,
      initial: ProductionCostSheet,
      sheet: Signal[ProductionCostSheet]
  ): HtmlElement =
    given i18n: AppI18n[Language] = state.i18n
    val overhead                  = Field(
      s"cost-overhead-${currency.toString.toLowerCase}",
      initial.overheadFactor.toString,
      Rule.decimal.andThen(Rule.min(BigDecimal(1)))
    )
    val form = Form(overhead)
    val save = form.submit(overhead.result.map(factor => sheet.unsafeCurrent.copy(overheadFactor = factor)))(updated =>
      state.saveCostSheet(updated).foldZIO(form.refuse, _ => overhead.reset(updated.overheadFactor.toString))
    )

    div(
      cls := "mp-card",
      // Keeps `sheet` current for the submit.
      sheet --> Observer.empty,
      div(
        rowBetween,
        flexWrap := "wrap",
        div(
          rowSm,
          h2(
            sectionTitle,
            margin := "0",
            child.text <-- i18n.t("adm-pri-cost-title", Map("currency" -> currency.toString))
          ),
          child <-- sheet
            .mapDistinct(_.entries.size)
            .map(count => reactiveBadge(i18n.t("adm-pri-cost-rules", Map("count" -> count)))),
          child <-- sheet
            .mapDistinct(_.overheadFactor)
            .map(factor =>
              reactiveBadge(i18n.t("adm-pri-cost-overhead", Map("factor" -> factor.toString)), BadgeTone.Brand)
            )
        ),
        FormLayout
          .form(save)(
            div(
              rowXs,
              alignItems := "flex-start",
              div(
                width := "120px",
                NumberField(overhead).decimal
                  .step(BigDecimal("0.05"))
                  .prefix("×")
                  .small
                  .ariaLabel(i18n.t("adm-pri-cost-factor"))
                  .ui
              ),
              Button.submit(i18n.t("adm-pri-cost-save")).primary.small.loading(form.busy).ui
            ),
            FormLayout.issue(form.issue)
          )
          .amend(hidden <-- state.auth.mapDistinct(!state.canManage(_)))
      ),
      div(
        stackXs,
        children <-- sheet
          .mapDistinct(_.entries)
          .map(
            _.toList.map(entry =>
              div(
                rowBetween,
                fontSize        := "12px",
                padding         := "6px 10px",
                borderRadius    := "8px",
                backgroundColor := surfaceAlt,
                span(color      := inkSecondary, entry.target.toString),
                span(fontWeight := "600", color := ink, entry.rate.toString)
              )
            )
          )
      )
    )
