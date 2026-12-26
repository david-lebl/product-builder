package mpbuilder.admin.views.customers

import cats.syntax.all.*
import com.raquo.laminar.api.L.{Button as _, Span as _, *, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.admin.state.BackofficeState
import mpbuilder.admin.views.customers.CustomerUi.*
import mpbuilder.customers.*
import mpbuilder.pricing.{AgreementTarget, CustomerPriceAgreement}
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{Alert, Badge, Button, Card, Meter, RadioGroup, Tone}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.shared.components.CommonComponents.*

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
    val isCs                = lang == Language.Cs
    val canEdit             = canManage && c.status != CustomerStatus.Deactivated
    val t                   = state.i18n.t(_: String)
    given AppI18n[Language] = state.i18n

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
      val pending = pendingTier.mapDistinct(_.collect { case (id, tier) if id == c.id => tier }.filter(_ != c.tier))
      Card(_.section, _.icon := Icon.Star, _.title(t("adm-cust-tier-label")))(
        p(
          cls    := "mp-muted",
          margin := "0px",
          if isCs then "Hladina určuje, která výchozí cenová smlouva pro hladinu se na zákazníka uplatní."
          else "The tier decides which tier-default price agreement applies to this customer."
        ),
        if canEdit then
          RadioGroup(
            FieldPort.of("cust-tier", pending.map(_.getOrElse(c.tier)))(tier =>
              pendingTier.set(Option.when(tier != c.tier)(c.id -> tier))
            ),
            t("adm-cust-tier-label")
          )(CustomerTier.values.toSeq, _.toString)(
            _.segmented,
            _.hideLabel,
            _.compact,
            _.hideText,
            _.leading(tierBadge(_, compact = true))
          )
        else tierBadge(c.tier),
        pending.render { chosen =>
          val selected = chosen.getOrElse(c.tier)
          val preview  = tierAgreements(selected)
          div(
            cls := "mp-stack-sm",
            Alert(
              Tone.Neutral,
              if preview.isEmpty then
                if isCs then s"Hladina $selected nemá výchozí smlouvu — platí veřejný ceník."
                else s"$selected has no tier-default agreement — the public pricelist applies."
              else if isCs then s"Výchozí smlouva hladiny $selected:"
              else s"$selected tier default:"
            )(_.body(preview.map(agreementBadges)*)),
            chosen.map { next =>
              Alert(
                Tone.Warning,
                if isCs then s"Změnit hladinu z ${c.tier} na $next? Změna se zapíše do auditu."
                else s"Change tier from ${c.tier} to $next? This is recorded in the audit log."
              )(
                _.action(
                  Button(t("adm-cust-apply-tier"))(
                    _.primary,
                    _.small,
                    _.icon := Icon.Check,
                    onClick.run(state.changeCustomerTier(c.id, next).flatMap(pendingTier.set(None).whenA(_)))
                  ),
                  Button(t("adm-cat-cancel"))(_.ghost, _.small, onClick.run(pendingTier.set(None)))
                )
              )
            }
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
        val tone = if pct > 100 then Tone.Danger else if pct >= 80 then Tone.Warning else Tone.Success
        div(
          cls := "mp-stack-xs",
          Meter(used.toDouble, t("adm-cust-credit-usage"))(
            _.max  := lim.amount.value.toDouble,
            _.tone := tone,
            _.valueText := s"${formatMoney(Money(used), lim.currency, lang)} / ${formatMoney(lim.amount, lim.currency, lang)}"
          ),
          span(
            cls := "mp-small",
            if isCs then f"Neuhrazené objednávky čerpají $pct%.0f %% limitu."
            else f"Unpaid orders use $pct%.0f%% of the credit limit."
          )
        )
      case PaymentTerms.PrepaidOnly => UI.empty

    val termsCard: UI =
      Card(_.section, _.icon := Icon.Wallet, _.title(t("adm-cust-terms-label")))(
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
              Alert(Tone.Neutral, reason)(),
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
      Card(
        _.section,
        _.icon := Icon.Percent,
        _.title(t("adm-cust-agreements-title")),
        if canManage then
          _.actions(
            Button(t(if customAgreements.isEmpty then "adm-cust-create-agreement" else "adm-cust-manage-pricing"))(
              _.small,
              _.iconEnd := Icon.ArrowRight,
              onClick.run(state.openCustomerPricing(c.id))
            )
          )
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
