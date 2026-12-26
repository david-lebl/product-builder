package mpbuilder.admin.views.customers

import cats.syntax.all.*
import com.raquo.laminar.api.L.{Span as _, *, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.admin.state.BackofficeState
import mpbuilder.admin.views.customers.CustomerUi.*
import mpbuilder.customers.*
import mpbuilder.pricing.{AgreementTarget, CustomerPriceAgreement}
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{Badge, Button, Controls, Icons, Tone}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Pricing & Terms tab: pricing tier (with confirm step + agreement preview), payment terms editor with eligibility
  * rules and credit usage, and the custom / tier-default price agreements that apply to the customer.
  */
private[views] object CustomerCommercialTab:

  def render(
      state: BackofficeState,
      c: CustomerView,
      agreements: List[CustomerPriceAgreement],
      stats: OrderStats,
      pendingTier: Ref[Option[(CustomerId, CustomerTier)]],
      terms: PaymentTermsForm,
      canManage: Boolean,
      lang: Language
  ): UI =
    val isCs             = lang == Language.Cs
    val canEdit          = canManage && c.status != CustomerStatus.Deactivated
    def t(k: String): UI = span(state.i18n.t(k))

    val customAgreements                   = agreements.filter(_.target == AgreementTarget.SpecificCustomer(c.id))
    def tierAgreements(tier: CustomerTier) = agreements.filter(_.target == AgreementTarget.TierDefault(tier))

    def agreementBadges(a: CustomerPriceAgreement): UI =
      val overrideCount = a.categoryDiscounts.size + a.materialDiscounts.size + a.finishDiscounts.size
      div(
        cls := "mp-row-wrap",
        Badge(a.currency.toString)(),
        a.globalDiscount
          .map(d => Badge(s"−${d.value}% ${if isCs then "globálně" else "global"}")(_.tone := Tone.Success))
          .getOrElse(Badge(if isCs then "Bez globální slevy" else "No global discount")()),
        a.minimumOrderOverride
          .map(m => Badge(s"Min ${formatMoney(m, a.currency, lang)}")(_.tone := Tone.Warning))
          .getOrElse(UI.empty),
        if overrideCount > 0 then Badge(s"$overrideCount ${if isCs then "položkových slev" else "scoped overrides"}")()
        else UI.empty
      )

    // ── Tier ─────────────────────────────────────────────────────────────────
    val tierCard: UI =
      sectionCard(Icon.Star, t("adm-cust-tier-label"))(
        p(
          cls    := "mp-muted",
          margin := "0px",
          if isCs then "Hladina určuje, která výchozí cenová smlouva pro hladinu se na zákazníka uplatní."
          else "The tier decides which tier-default price agreement applies to this customer."
        ),
        pendingTier.render { pendingOpt =>
          val pending  = pendingOpt.collect { case (id, tier) if id == c.id => tier }.filter(_ != c.tier)
          val selected = pending.getOrElse(c.tier)
          val preview  = tierAgreements(selected)
          div(
            cls := "mp-stack-sm",
            if canEdit then
              Controls.segmented[CustomerTier](
                options = CustomerTier.values.toList.map(tier => tier -> tierBadge(tier, compact = true)),
                current = selected,
                onSelect = tier => pendingTier.set(Option.when(tier != c.tier)(c.id -> tier)),
                ariaLabel = if isCs then "Cenová hladina" else "Pricing tier"
              )
            else tierBadge(c.tier),
            div(
              cls := "mp-cust-inline-note",
              Icons(Icon.Info, 14),
              span(if preview.isEmpty then
                if isCs then s"Hladina $selected nemá výchozí smlouvu — platí veřejný ceník."
                else s"$selected has no tier-default agreement — the public pricelist applies."
              else if isCs then s"Výchozí smlouva hladiny $selected:"
              else s"$selected tier default:"),
              UI.fragment(preview.map(agreementBadges)*)
            ),
            (pending match
              case Some(next) =>
                div(
                  cls := "mp-cust-confirm-row",
                  span(
                    fontSize   := "13px",
                    fontWeight := ("600"),
                    color      := ink,
                    flexGrow   := "1",
                    if isCs then s"Změnit hladinu z ${c.tier} na $next? Změna se zapíše do auditu."
                    else s"Change tier from ${c.tier} to $next? This is recorded in the audit log."
                  ),
                  div(
                    cls := "mp-row-xs",
                    Button(state.i18n.t("adm-cust-apply-tier"))(
                      _.primary,
                      _.small,
                      _.icon := Icon.Check,
                      onClick.run(state.changeCustomerTier(c.id, next).flatMap(pendingTier.set(None).whenA(_)))
                    ),
                    Button(state.i18n.t("adm-cat-cancel"))(_.ghost, _.small, onClick.run(pendingTier.set(None)))
                  )
                )
              case None => UI.empty
            )
          )
        }
      )

    // ── Payment terms ────────────────────────────────────────────────────────
    val ineligibleReason: Option[String] =
      if !c.segment.isB2b then
        Some(if isCs then "Faktura se splatností je dostupná jen pro firemní a agenturní účty."
        else "Invoice terms are only available to Business and Agency accounts.")
      else if c.status != CustomerStatus.Active then
        Some(
          if isCs then s"Fakturu se splatností lze povolit až aktivnímu účtu (nyní: ${statusLabel(c.status, lang)})."
          else s"Invoice terms can only be granted to active accounts (currently: ${statusLabel(c.status, lang)})."
        )
      else None

    val creditUsage: UI = c.paymentTerms match
      case PaymentTerms.NetInvoice(_, lim) =>
        val used =
          stats.unpaid.collectFirst { case (cur, m) if cur == lim.currency => m.value }.getOrElse(BigDecimal(0))
        val pct  = if lim.amount.value > 0 then (used / lim.amount.value * 100).toDouble else 0.0
        val tone =
          if pct > 100 then "mp-cust-meter-over" else if pct >= 80 then "mp-cust-meter-warn" else "mp-cust-meter-ok"
        div(
          cls := "mp-stack-xs",
          div(
            cls := "mp-row-between",
            span(cls := "mp-label", t("adm-cust-credit-usage")),
            span(
              cls        := "mp-num",
              fontSize   := "12px",
              fontWeight := ("700"),
              color      := ink,
              s"${formatMoney(Money(used), lim.currency, lang)} / ${formatMoney(lim.amount, lim.currency, lang)}"
            )
          ),
          div(
            cls                  := "mp-cust-meter",
            role                 := "meter",
            ariaAttr("valuenow") := f"$pct%.0f",
            ariaAttr("valuemin") := "0",
            ariaAttr("valuemax") := "100",
            div(cls := s"mp-cust-meter-fill $tone", width := s"${pct.min(100.0).max(0.0)}%")
          ),
          span(
            cls := "mp-small",
            if isCs then f"Neuhrazené objednávky čerpají $pct%.0f %% limitu."
            else f"Unpaid orders use $pct%.0f%% of the credit limit."
          )
        )
      case PaymentTerms.PrepaidOnly => UI.empty

    val termsCard: UI =
      sectionCard(Icon.Wallet, t("adm-cust-terms-label"))(
        div(
          cls := "mp-row-wrap",
          span(cls := "mp-small", if isCs then "Aktuálně:" else "Current:"),
          Badge(termsSummary(c.paymentTerms, lang))(_.tone := (if c.paymentTerms == PaymentTerms.PrepaidOnly then
                                                                 Tone.Neutral
                                                               else Tone.Success))
        ),
        creditUsage,
        ineligibleReason match
          case Some(reason) =>
            div(
              cls := "mp-stack-sm",
              div(cls := "mp-cust-inline-note", Icons(Icon.Info, 14), span(reason)),
              (c.paymentTerms match
                case PaymentTerms.NetInvoice(_, _) if canEdit =>
                  div(
                    cls := "mp-row-sm",
                    Button(state.i18n.t("adm-cust-terms-prepaid"))(
                      _.small,
                      onClick.run(state.grantCustomerPaymentTerms(c.id, PaymentTerms.PrepaidOnly))
                    )
                  )
                case _ => UI.empty
              )
            )
          case None if !canEdit => UI.empty
          case None             => terms.ui
      )

    // ── Agreements ───────────────────────────────────────────────────────────
    val inherited          = tierAgreements(c.tier)
    val agreementsCard: UI =
      sectionCard(
        Icon.Percent,
        t("adm-cust-agreements-title"),
        if canManage then
          Button(
            state.i18n.t(if customAgreements.isEmpty then "adm-cust-create-agreement" else "adm-cust-manage-pricing")
          )(_.small, _.iconEnd := Icon.ArrowRight, onClick.run(state.openCustomerPricing(c.id)))
        else UI.empty
      )(
        div(
          cls := "mp-stack-sm",
          span(cls := "mp-label", if isCs then "Individuální smlouvy" else "Customer-specific"),
          if customAgreements.isEmpty then
            emptyHint(if isCs then "Žádná individuální smlouva." else "No customer-specific agreement.")
          else
            div(
              cls := "mp-stack-xs",
              customAgreements.map(a =>
                div(
                  cls := "mp-cust-agreement",
                  Badge(if isCs then "Individuální" else "Custom")(_.tone := Tone.Info),
                  agreementBadges(a)
                )
              )
            )
        ),
        div(
          cls := "mp-stack-sm",
          span(cls := "mp-label", if isCs then s"Zděděno z hladiny ${c.tier}" else s"Inherited from ${c.tier} tier"),
          if inherited.isEmpty then
            emptyHint(if isCs then "Hladina nemá výchozí smlouvu — platí veřejný ceník."
            else "Tier has no default agreement — public pricelist applies.")
          else
            div(
              cls := "mp-stack-xs",
              inherited.map(a => div(cls := "mp-cust-agreement", tierBadge(c.tier, compact = true), agreementBadges(a)))
            )
        ),
        if customAgreements.nonEmpty then
          span(
            cls := "mp-small",
            if isCs then "Individuální smlouva má přednost před výchozí smlouvou hladiny ve stejné měně."
            else "A customer-specific agreement takes precedence over the tier default in the same currency."
          )
        else UI.empty
      )

    div(cls := "mp-stack-md", tierCard, termsCard, agreementsCard)

end CustomerCommercialTab
