package mpbuilder.admin.views.pricing

import com.raquo.laminar.api.L.{Button as _, *}
import mpbuilder.admin.state.BackofficeState
import mpbuilder.pricing.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.{Button, DataTable}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.shared.components.CommonComponents.*
import zio.*

/** The pricelists and a table of all their rate entries. */
private[views] object PricelistsTab:

  private final case class PricelistEntryRow(
      rowId: String,
      pricelistId: PricelistId,
      currency: Currency,
      version: Version,
      entry: PriceEntry
  )

  def render(state: BackofficeState): HtmlElement =
    given i18n: AppI18n[Language] = state.i18n
    val canManage                 = state.auth.mapDistinct(state.canManage)
    val pricelists                = state.pricelists.mapDistinct(_.sortBy(_.currency.toString))
    val rows                      = pricelists.map(
      _.flatMap(pl =>
        pl.entries.map(e => PricelistEntryRow(s"${pl.id.value}:${e.id.value}", pl.id, pl.currency, pl.version, e))
      )
    )

    def columns(lang: Language): List[DataTable.Column[PricelistEntryRow]] =
      val isCs = lang == Language.Cs
      List(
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

    def filters(pricelists: List[Pricelist], lang: Language): List[DataTable.FilterGroup[PricelistEntryRow]] =
      val isCs = lang == Language.Cs
      List(
        DataTable.FilterGroup[PricelistEntryRow](
          id = "pricelist",
          label = if isCs then "Ceník" else "Pricelist",
          options = pricelists.map { pl =>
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
      stackMd,
      child <-- pricelists.combineWithFn(canManage, i18n.language)(cards(state)(_, _, _)),
      DataTable.render[PricelistEntryRow, String](
        tableId = "pricing.pricelistEntries",
        title = Some(state.i18n.t("adm-pri-list-title")),
        rows = rows,
        rowKey = _.rowId,
        columns = i18n.language.map(columns),
        state = DataTable.makeState(Some(DataTable.SortSpec("id", ascending = true)), pageSize = 25),
        searchPlaceholder = state.i18n.t("adm-pri-list-search"),
        matchesSearch = (r, q) =>
          r.entry.id.value.toLowerCase.contains(q) ||
            r.entry.target.toString.toLowerCase.contains(q) ||
            r.entry.rate.toString.toLowerCase.contains(q) ||
            r.pricelistId.value.toLowerCase.contains(q),
        filterGroups = pricelists.combineWithFn(i18n.language)(filters),
        detailTitle = Some(r => s"${r.pricelistId.value} · ${r.entry.id.value}"),
        renderDetail =
          Some((_, row) => div(display.contents, child <-- row.distinct.combineWithFn(i18n.language)(entryDetail))),
        emptyMessage = state.i18n.t("adm-pri-list-empty")
      )
    )

  private def cards(
      state: BackofficeState
  )(pricelists: List[Pricelist], canManage: Boolean, lang: Language): HtmlElement =
    val isCs = lang == Language.Cs
    div(
      rowWrap,
      pricelists.map { pl =>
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
              Button(
                if isCs then "Navýšit verzi" else "Bump Version",
                state.savePricelist(pl.copy(version = bumpVersion(pl.version)))
              ).small.ui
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
    )

  private def entryDetail(r: PricelistEntryRow, lang: Language): HtmlElement =
    val isCs = lang == Language.Cs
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
