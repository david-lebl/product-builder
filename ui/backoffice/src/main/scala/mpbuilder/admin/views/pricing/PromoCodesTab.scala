package mpbuilder.admin.views.pricing

import com.raquo.laminar.api.L.{Button as _, *}
import mpbuilder.admin.state.BackofficeState
import mpbuilder.pricing.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.{ActionMenu, Button, ConfirmDialog, DataTable}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.shared.components.CommonComponents.*
import zio.*

import java.time.Instant

/** Table of promo codes with their detail and the form creating one. */
private[views] object PromoCodesTab:

  private def benefitLabel(p: PromoCode, lang: Language): String = p.benefit match
    case PromoBenefit.PercentageOff(pct) => s"${pct.value}% OFF"
    case PromoBenefit.FixedAmountOff(pr) => s"−${formatMoney(pr.amount, pr.currency, lang)}"
    case PromoBenefit.FreeDelivery       => if lang == Language.Cs then "Doprava zdarma" else "Free Delivery"

  private def promoStatusBadge(st: PromoLifecycleStatus, isCs: Boolean): Node = st match
    case PromoLifecycleStatus.Active    => badge(if isCs then "Aktivní" else "Active", BadgeTone.Emerald)
    case PromoLifecycleStatus.Expired   => badge(if isCs then "Expirovaný" else "Expired", BadgeTone.Rose)
    case PromoLifecycleStatus.Exhausted => badge(if isCs then "Vyčerpaný" else "Exhausted", BadgeTone.Amber)
    case PromoLifecycleStatus.Inactive  => badge(if isCs then "Neaktivní" else "Inactive", BadgeTone.Neutral)

  def render(state: BackofficeState, dialog: ConfirmDialog.Handle, actionMenu: ActionMenu.Handle): HtmlElement =
    given i18n: AppI18n[Language] = state.i18n
    val canManage                 = state.auth.mapDistinct(state.canManage)

    def columns(lang: Language): List[DataTable.Column[PromoCode]] =
      val isCs = lang == Language.Cs
      val now  = Instant.now()
      List(
        DataTable.Column[PromoCode](
          id = "code",
          header = if isCs then "Kód" else "Code",
          sortKey = Some(_.code.value),
          cell = p => span(fontWeight := "800", color := ink, p.code.value)
        ),
        DataTable.Column[PromoCode](
          id = "benefit",
          header = if isCs then "Sleva" else "Benefit",
          sortKey = Some(benefitLabel(_, lang)),
          cell = p => badge(benefitLabel(p, lang), BadgeTone.Brand)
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

    def filters(lang: Language): List[DataTable.FilterGroup[PromoCode]] =
      val isCs = lang == Language.Cs
      val now  = Instant.now()
      List(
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
      title = Some(state.i18n.t("adm-pri-promo-title")),
      rows = state.promoCodes,
      rowKey = _.id,
      columns = i18n.language.map(columns),
      state = DataTable.makeState(defaultSort = None, pageSize = 10),
      searchPlaceholder = state.i18n.t("adm-pri-promo-search"),
      matchesSearch = (p, q) =>
        p.code.value.toLowerCase.contains(q) || p.id.value.toLowerCase.contains(q) ||
          Language.values.exists(benefitLabel(p, _).toLowerCase.contains(q)),
      filterGroups = i18n.language.map(filters),
      detailTitle = Some(_.code.value),
      createConfig = Some(
        DataTable.CreateConfig(
          buttonLabel = i18n.t("adm-pri-promo-create").map(text => s"+ $text"),
          title = i18n.t("adm-pri-promo-create"),
          renderForm = close => PromoCodeForm(state, close).ui,
          available = canManage
        )
      ),
      renderDetail = Some((_, row) =>
        div(
          display.contents,
          child <-- row.distinct.combineWithFn(canManage, i18n.language)(detail(state, dialog, actionMenu)(_, _, _))
        )
      ),
      emptyMessage = state.i18n.t("adm-pri-promo-empty")
    )

  private def detail(state: BackofficeState, dialog: ConfirmDialog.Handle, actionMenu: ActionMenu.Handle)(
      p: PromoCode,
      canManage: Boolean,
      lang: Language
  ): HtmlElement =
    val isCs           = lang == Language.Cs
    val now            = Instant.now()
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
              tone = ConfirmDialog.DialogTone.Danger,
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
          badge(benefitLabel(p, lang), BadgeTone.Brand),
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
