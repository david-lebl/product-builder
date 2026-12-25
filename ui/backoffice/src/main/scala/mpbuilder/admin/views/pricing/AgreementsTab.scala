package mpbuilder.admin.views.pricing

import com.raquo.laminar.api.L.{Button as _, *}
import mpbuilder.admin.state.BackofficeState
import mpbuilder.admin.views.pricing.AgreementForm.{customerName, keyOf}
import mpbuilder.customers.CustomerView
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

/** Table of B2B price agreements, optionally narrowed to one customer, with their detail and editor. */
private[views] object AgreementsTab:

  /** An agreement with the customer it is for, if any. */
  private final case class AgreementRow(agreement: CustomerPriceAgreement, customer: Option[CustomerView]):
    def target(lang: Language): String = agreement.target match
      case AgreementTarget.TierDefault(tier)    => s"${if lang == Language.Cs then "Hladina" else "Tier"}: $tier"
      case AgreementTarget.SpecificCustomer(id) =>
        customer.fold(s"${if lang == Language.Cs then "Zákazník" else "Customer"}: ${id.value}")(displayName)

  private def displayName(customer: CustomerView): String = s"${customerName(customer)} (${customer.id.value})"

  private def scopedCount(a: CustomerPriceAgreement): Int =
    a.categoryDiscounts.size + a.materialDiscounts.size + a.finishDiscounts.size + a.fixedMaterialRates.size +
      a.customVolumeCurves.map(_.size).getOrElse(0)

  def render(state: BackofficeState, dialog: ConfirmDialog.Handle, actionMenu: ActionMenu.Handle): HtmlElement =
    given i18n: AppI18n[Language] = state.i18n
    val canManage                 = state.auth.mapDistinct(state.canManage)

    /** The agreement being edited, by its key. */
    val editing: VarRef[Option[(String, AgreementEditor)]] = VarRef(None)

    def edit(agreement: CustomerPriceAgreement, mode: AgreementEditor.Mode): UIO[Unit] =
      val editor = AgreementEditor(state, "agreement-edit", agreement, Some(agreement), editing.set(None))
      editor.switchTo(mode) *> editing.set(Some(keyOf(agreement) -> editor))

    /** What a new agreement starts from: the customer the table is narrowed to, or a tier. */
    def blank: CustomerPriceAgreement = CustomerPriceAgreement(
      target = state.pricingFocusCustomerId
        .now()
        .fold(AgreementTarget.TierDefault(CustomerTier.Gold))(AgreementTarget.SpecificCustomer(_)),
      currency = Currency.CZK
    )

    val rows = state.agreements.signal
      .combineWithFn(state.customers.signal, state.pricingFocusCustomerId.signal) { (agreements, customers, focus) =>
        val byId      = customers.map(c => c.id -> c).toMap
        val focusTier = focus.flatMap(byId.get).map(_.tier)
        agreements
          .filter(agreement =>
            focus.isEmpty || (agreement.target match
              case AgreementTarget.SpecificCustomer(id) => focus.contains(id)
              case AgreementTarget.TierDefault(tier)    => focusTier.contains(tier))
          )
          .map(agreement =>
            AgreementRow(
              agreement,
              agreement.target match
                case AgreementTarget.SpecificCustomer(id) => byId.get(id)
                case AgreementTarget.TierDefault(_)       => None
            )
          )
      }
      .distinct

    def columns(lang: Language): List[DataTable.Column[AgreementRow]] =
      val isCs = lang == Language.Cs
      List(
        DataTable.Column[AgreementRow](
          id = "target",
          header = if isCs then "Cíl smlouvy" else "Target",
          sortKey = Some(_.target(lang)),
          cell = row =>
            row.agreement.target match
              case AgreementTarget.TierDefault(t) =>
                div(rowXs, tierBadge(t), span(smallText, if isCs then "Výchozí pro hladinu" else "Tier Default"))
              case AgreementTarget.SpecificCustomer(cid) =>
                div(
                  rowXs,
                  badge(if isCs then "Zákazník" else "Customer", BadgeTone.Brand),
                  span(fontWeight := "700", color := ink, row.target(lang))
                )
        ),
        DataTable.Column[AgreementRow](
          id = "currency",
          header = if isCs then "Měna" else "Currency",
          sortKey = Some(_.agreement.currency.toString),
          cell = row => badge(row.agreement.currency.toString, BadgeTone.Neutral)
        ),
        DataTable.Column[AgreementRow](
          id = "global",
          header = if isCs then "Globální sleva" else "Global Discount",
          numericSortKey = Some(row => row.agreement.globalDiscount.map(_.value).getOrElse(BigDecimal(0))),
          cell = row =>
            row.agreement.globalDiscount match
              case Some(d) => badge(s"${d.value}%", BadgeTone.Emerald)
              case None    => span(smallText, "—")
        ),
        DataTable.Column[AgreementRow](
          id = "minOrder",
          header = if isCs then "Min. objednávka" else "Min Order Override",
          numericSortKey = Some(row => row.agreement.minimumOrderOverride.map(_.value).getOrElse(BigDecimal(0))),
          cell = row =>
            row.agreement.minimumOrderOverride match
              case Some(m) => span(fontWeight := "600", color := ink, formatMoney(m, row.agreement.currency, lang))
              case None    => span(smallText, "—")
        ),
        DataTable.Column[AgreementRow](
          id = "scoped",
          header = if isCs then "Položkové slevy" else "Scoped Discounts",
          numericSortKey = Some(row => BigDecimal(scopedCount(row.agreement))),
          alignRight = true,
          cell = row =>
            val total = scopedCount(row.agreement)
            if total > 0 then badge(s"$total", BadgeTone.Brand) else span(smallText, "0")
        )
      )

    def filters(lang: Language): List[DataTable.FilterGroup[AgreementRow]] =
      val isCs = lang == Language.Cs
      List(
        DataTable.FilterGroup[AgreementRow](
          id = "targetType",
          label = if isCs then "Typ cíle" else "Target Type",
          options = List(
            DataTable.FilterOption(
              "Customer",
              if isCs then "Zákazník" else "Customer",
              _.agreement.target.isInstanceOf[AgreementTarget.SpecificCustomer]
            ),
            DataTable.FilterOption(
              "Tier",
              if isCs then "Hladina" else "Tier",
              _.agreement.target.isInstanceOf[AgreementTarget.TierDefault]
            )
          )
        ),
        DataTable.FilterGroup[AgreementRow](
          id = "currency",
          label = if isCs then "Měna" else "Currency",
          options = List(Currency.CZK, Currency.USD).map { c =>
            DataTable.FilterOption(c.toString, c.toString, _.agreement.currency == c)
          }
        )
      )

    div(
      stackMd,
      child.maybe <-- state.pricingFocusCustomerId.signal
        .combineWithFn(state.customers.signal)((focus, customers) =>
          focus.map(id => customers.find(_.id == id).fold(id.value)(displayName))
        )
        .distinct
        .map(_.map(name => focusBanner(state, name))),
      DataTable.render[AgreementRow, String](
        tableId = "pricing.agreements",
        title = Some(state.i18n.t("adm-pri-agr-title")),
        rows = rows,
        rowKey = row => keyOf(row.agreement),
        columns = i18n.language.map(columns),
        state = DataTable.makeState(defaultSort = None, pageSize = 10),
        searchPlaceholder = state.i18n.t("adm-pri-agr-search"),
        matchesSearch = (row, q) =>
          Language.values.exists(row.target(_).toLowerCase.contains(q)) ||
            row.agreement.currency.toString.toLowerCase.contains(q),
        filterGroups = i18n.language.map(filters),
        detailTitle = Some(row => i18n.language.map(lang => s"${row.target(lang)} (${row.agreement.currency})")),
        createConfig = Some(
          DataTable.CreateConfig(
            buttonLabel = i18n.t("adm-pri-agr-create").map(text => s"+ $text"),
            title = i18n.t("adm-pri-agr-create"),
            renderForm = close => AgreementEditor(state, "agreement-new", blank, None, close).ui,
            available = canManage
          )
        ),
        renderDetail = Some { (key, row) =>
          val editor = editing.signal
            .combineWithFn(canManage)((open, manages) => open.collect { case (`key`, e) if manages => e })
            .distinct
          div(
            stackMd,
            child <-- row.distinct.combineWithFn(editor, canManage, i18n.language)((current, open, manages, lang) =>
              header(state, dialog, actionMenu, edit)(current, open.isDefined, manages, lang)
            ),
            child <-- editor.flatMapSwitch {
              case Some(open) => Val(open.ui)
              case None       =>
                row.distinct.combineWithFn(canManage, state.catalog.signal, i18n.language)(
                  (current, manages, catalog, lang) =>
                    div(
                      stackSm,
                      span(labelStyle, child.text <-- i18n.t("adm-pri-agr-rules")),
                      AgreementEditor.renderSummary(current.agreement, catalog, lang),
                      Option.when(manages)(
                        div(
                          Button(
                            i18n.t("adm-pri-agr-edit"),
                            edit(current.agreement, AgreementEditor.Mode.Form)
                          ).small.ui
                        )
                      )
                    )
                )
            }
          )
        },
        emptyMessage = state.i18n.t("adm-pri-agr-empty")
      )
    )

  private def focusBanner(state: BackofficeState, name: String): HtmlElement =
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
        child.text <-- state.i18n.t("adm-pri-agr-focus", Map("name" -> name))
      ),
      Button(state.i18n.t("adm-pri-agr-show-all"), state.pricingFocusCustomerId.set(None)).small.ui
    )

  private def header(
      state: BackofficeState,
      dialog: ConfirmDialog.Handle,
      actionMenu: ActionMenu.Handle,
      edit: (CustomerPriceAgreement, AgreementEditor.Mode) => UIO[Unit]
  )(row: AgreementRow, editing: Boolean, canManage: Boolean, lang: Language): HtmlElement =
    val isCs = lang == Language.Cs
    val a    = row.agreement
    val name = row.target(lang)

    val confirmDeletion = dialog.open(
      ConfirmDialog.Config(
        title = if isCs then "Smazat cenovou smlouvu" else "Delete Price Agreement",
        message = if isCs then s"Smazat smlouvu pro $name (${a.currency})?"
        else s"Delete agreement for $name (${a.currency})?",
        confirmLabel = if isCs then "Smazat" else "Delete",
        cancelLabel = if isCs then "Zrušit" else "Cancel",
        tone = ConfirmDialog.DialogTone.Danger,
        onConfirm = _ => state.deleteAgreement(a.target, a.currency)
      )
    )

    val items = List(
      Option.when(!editing)(
        ActionMenu.Item(
          label = span(child.text <-- state.i18n.t("adm-pri-agr-edit")),
          onClick = () => edit(a, AgreementEditor.Mode.Form),
          tone = ActionMenu.ItemTone.Primary
        )
      ),
      Some(
        ActionMenu.Item(
          label = span(child.text <-- state.i18n.t("adm-pri-agr-edit-json")),
          onClick = () => edit(a, AgreementEditor.Mode.Json)
        )
      ),
      Some(
        ActionMenu.Item(
          label = span(child.text <-- state.i18n.t("adm-cat-delete")),
          onClick = () => confirmDeletion,
          tone = ActionMenu.ItemTone.Danger,
          dividerBefore = true
        )
      )
    ).flatten

    div(
      cls := "mp-detail-head",
      div(
        cls := "mp-detail-head-row",
        h3(margin := "0", fontSize := "17px", fontWeight := "800", color := ink, name),
        if canManage then
          actionMenu.render(
            key = s"agr-${keyOf(a)}",
            buttonLabel = span(if isCs then "Akce" else "Actions"),
            items = items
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
    )
