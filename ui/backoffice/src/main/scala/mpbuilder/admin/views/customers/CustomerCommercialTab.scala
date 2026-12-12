package mpbuilder.admin.views.customers

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.admin.state.BackofficeState
import mpbuilder.admin.views.customers.CustomerDrafts.*
import mpbuilder.admin.views.customers.CustomerUi.*
import mpbuilder.customers.*
import mpbuilder.pricing.{AgreementTarget, CustomerPriceAgreement}
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.{Controls, Icons}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Pricing & Terms tab: pricing tier (with confirm step + agreement preview), payment terms editor with eligibility
  * rules and credit usage, and the custom / tier-default price agreements that apply to the customer.
  */
private[views] object CustomerCommercialTab:

  final case class Refs(
      pendingTier: VarRef[Option[(CustomerId, CustomerTier)]],
      terms: VarRef[Option[TermsDraft]]
  )

  def render(
      state: BackofficeState,
      c: CustomerView,
      agreements: List[CustomerPriceAgreement],
      stats: OrderStats,
      refs: Refs,
      canManage: Boolean,
      lang: Language
  ): Node =
    val isCs               = lang == Language.Cs
    val canEdit            = canManage && c.status != CustomerStatus.Deactivated
    def t(k: String): Node = span(child.text <-- state.i18n.t(k))

    val customAgreements                   = agreements.filter(_.target == AgreementTarget.SpecificCustomer(c.id))
    def tierAgreements(tier: CustomerTier) = agreements.filter(_.target == AgreementTarget.TierDefault(tier))

    def agreementBadges(a: CustomerPriceAgreement): Node =
      val overrideCount = a.categoryDiscounts.size + a.materialDiscounts.size + a.finishDiscounts.size
      div(
        rowWrap,
        badge(a.currency.toString, BadgeTone.Neutral),
        a.globalDiscount
          .map(d => badge(s"−${d.value}% ${if isCs then "globálně" else "global"}", BadgeTone.Emerald))
          .getOrElse(badge(if isCs then "Bez globální slevy" else "No global discount", BadgeTone.Neutral)),
        a.minimumOrderOverride
          .map(m => badge(s"Min ${formatMoney(m, a.currency, lang)}", BadgeTone.Amber))
          .getOrElse(emptyNode),
        if overrideCount > 0 then
          badge(s"$overrideCount ${if isCs then "položkových slev" else "scoped overrides"}", BadgeTone.Neutral)
        else emptyNode
      )

    // ── Tier ─────────────────────────────────────────────────────────────────
    val tierCard: Node =
      sectionCard(Icon.Star, t("adm-cust-tier-label"))(
        p(
          mutedText,
          margin := "0",
          if isCs then "Hladina určuje, která výchozí cenová smlouva pro hladinu se na zákazníka uplatní."
          else "The tier decides which tier-default price agreement applies to this customer."
        ),
        div(
          display.contents,
          child <-- refs.pendingTier.map({ pendingOpt =>
            val pending  = pendingOpt.collect { case (id, tier) if id == c.id => tier }.filter(_ != c.tier)
            val selected = pending.getOrElse(c.tier)
            val preview  = tierAgreements(selected)
            div(
              stackSm,
              if canEdit then
                Controls.segmented[CustomerTier](
                  options = CustomerTier.values.toList.map(tier => tier -> tierBadge(tier, compact = true)),
                  current = selected,
                  onSelect = tier => refs.pendingTier.set(Option.when(tier != c.tier)(c.id -> tier)),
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
                preview.map(agreementBadges)
              ),
              pending match
                case Some(next) =>
                  div(
                    cls := "mp-cust-confirm-row",
                    span(
                      fontSize   := "13px",
                      fontWeight := "600",
                      color      := ink,
                      flexGrow   := 1.0,
                      if isCs then s"Změnit hladinu z ${c.tier} na $next? Změna se zapíše do auditu."
                      else s"Change tier from ${c.tier} to $next? This is recorded in the audit log."
                    ),
                    div(
                      rowXs,
                      button(
                        cls := "mp-btn mp-btn-primary mp-btn-sm",
                        onClick.run(
                          state
                            .changeCustomerTier(c.id, next)
                            .flatMap(ok => if ok then refs.pendingTier.set(None) else ZIO.unit)
                        ),
                        Icons(Icon.Check, 14),
                        t("adm-cust-apply-tier")
                      ),
                      button(
                        cls := "mp-btn mp-btn-ghost mp-btn-sm",
                        onClick.run(refs.pendingTier.set(None)),
                        t("adm-cat-cancel")
                      )
                    )
                  )
                case None => emptyNode
            )
          })
        )
      )

    // ── Payment terms ────────────────────────────────────────────────────────
    val netEligible                      = c.isActiveB2b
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

    val creditUsage: Node = c.paymentTerms match
      case PaymentTerms.NetInvoice(_, lim) =>
        val used =
          stats.unpaid.collectFirst { case (cur, m) if cur == lim.currency => m.value }.getOrElse(BigDecimal(0))
        val pct  = if lim.amount.value > 0 then (used / lim.amount.value * 100).toDouble else 0.0
        val tone =
          if pct > 100 then "mp-cust-meter-over" else if pct >= 80 then "mp-cust-meter-warn" else "mp-cust-meter-ok"
        div(
          stackXs,
          div(
            rowBetween,
            span(labelStyle, t("adm-cust-credit-usage")),
            span(
              cls        := "mp-num",
              fontSize   := "12px",
              fontWeight := "700",
              color      := ink,
              s"${formatMoney(Money(used), lim.currency, lang)} / ${formatMoney(lim.amount, lim.currency, lang)}"
            )
          ),
          div(
            cls           := "mp-cust-meter",
            role          := "meter",
            aria.valueNow := f"$pct%.0f".toDouble,
            aria.valueMin := 0,
            aria.valueMax := 100,
            div(cls := s"mp-cust-meter-fill $tone", width := s"${pct.min(100.0).max(0.0)}%")
          ),
          span(
            smallText,
            if isCs then f"Neuhrazené objednávky čerpají $pct%.0f %% limitu."
            else f"Unpaid orders use $pct%.0f%% of the credit limit."
          )
        )
      case PaymentTerms.PrepaidOnly => emptyNode

    val termsCard: Node =
      sectionCard(Icon.Wallet, t("adm-cust-terms-label"))(
        div(
          rowWrap,
          span(smallText, if isCs then "Aktuálně:" else "Current:"),
          badge(
            termsSummary(c.paymentTerms, lang),
            if c.paymentTerms == PaymentTerms.PrepaidOnly then BadgeTone.Neutral else BadgeTone.Emerald
          )
        ),
        creditUsage,
        ineligibleReason match
          case Some(reason) =>
            div(
              stackSm,
              div(cls := "mp-cust-inline-note", Icons(Icon.Info, 14), span(reason)),
              c.paymentTerms match
                case PaymentTerms.NetInvoice(_, _) if canEdit =>
                  div(
                    rowSm,
                    button(
                      cls := "mp-btn mp-btn-secondary mp-btn-sm",
                      onClick.run(state.grantCustomerPaymentTerms(c.id, PaymentTerms.PrepaidOnly).unit),
                      t("adm-cust-terms-prepaid")
                    )
                  )
                case _ => emptyNode
            )
          case None if !canEdit => emptyNode
          case None             =>
            div(
              display.contents,
              child <-- refs.terms.map({ draftOpt =>
                val original = TermsDraft.from(c)
                val d        = draftOpt.filter(_.customerId == c.id).getOrElse(original)
                val errs     = validateTerms(d, isCs)
                val shown    = if d.showErrors then errs else Map.empty[String, String]
                val dirty    = !d.sameAs(original)
                def upd(f: TermsDraft => TermsDraft): UIO[Unit] = refs.terms.set(Some(f(d)))
                div(
                  stackMd,
                  Controls.segmented[TermsKind](
                    options = List(
                      TermsKind.Prepaid -> t("adm-cust-terms-prepaid"),
                      TermsKind.Net     -> t("adm-cust-terms-net")
                    ),
                    current = d.kind,
                    onSelect = k => upd(_.copy(kind = k)),
                    fullWidth = true,
                    ariaLabel = if isCs then "Typ platebních podmínek" else "Payment terms type"
                  ),
                  if d.kind == TermsKind.Net then
                    div(
                      stackSm,
                      div(
                        cls := "mp-field-row",
                        field(
                          t("adm-cust-f-due"),
                          d.dueDays,
                          v => upd(_.copy(dueDays = v)),
                          shown.get("dueDays"),
                          required = true,
                          kind = FieldKind.Number
                        ),
                        field(
                          t("adm-cust-f-limit"),
                          d.limit,
                          v => upd(_.copy(limit = v)),
                          shown.get("limit"),
                          required = true,
                          kind = FieldKind.Number
                        ),
                        div(
                          cls := "mp-field",
                          label(smallText, fontWeight := "600", color := inkSecondary, t("adm-cust-f-currency")),
                          select(
                            cls   := "mp-input",
                            value := d.currency.toString,
                            onChange.mapToValue.runWith(v =>
                              Currency.values
                                .find(_.toString == v)
                                .map(cur => upd(_.copy(currency = cur)))
                                .getOrElse(ZIO.unit)
                            ),
                            Currency.values.toList
                              .map(cur => option(value := cur.toString, selected := (cur == d.currency), cur.toString))
                          )
                        )
                      ),
                      div(
                        rowWrap,
                        span(smallText, if isCs then "Rychlá volba splatnosti:" else "Quick due days:"),
                        List(7, 14, 30, 60).map { n =>
                          button(
                            cls := (if d.dueDays.trim == n.toString then "mp-pill-active" else "mp-pill"),
                            onClick.run(upd(_.copy(dueDays = n.toString))),
                            s"$n"
                          )
                        }
                      )
                    )
                  else
                    span(
                      smallText,
                      if isCs then "Zákazník platí objednávky předem (karta, převod) — bez úvěru."
                      else "Customer pays every order upfront (card or bank transfer) — no credit."
                    )
                  ,
                  if dirty then
                    div(
                      cls := "mp-cust-form-actions",
                      button(
                        cls := "mp-btn mp-btn-primary mp-btn-sm",
                        onClick.run(if errs.nonEmpty then upd(_.copy(showErrors = true))
                        else
                          state
                            .grantCustomerPaymentTerms(c.id, termsValue(d))
                            .flatMap(ok => if ok then refs.terms.set(None) else ZIO.unit)),
                        Icons(Icon.Check, 14),
                        t("adm-cust-save-terms")
                      ),
                      button(
                        cls := "mp-btn mp-btn-ghost mp-btn-sm",
                        onClick.run(refs.terms.set(None)),
                        t("adm-cust-reset")
                      )
                    )
                  else emptyNode
                )
              })
            )
      )

    // ── Agreements ───────────────────────────────────────────────────────────
    val inherited            = tierAgreements(c.tier)
    val agreementsCard: Node =
      sectionCard(
        Icon.Percent,
        t("adm-cust-agreements-title"),
        if canManage then
          button(
            cls := "mp-btn mp-btn-secondary mp-btn-sm",
            onClick.run(state.openCustomerPricing(c.id)),
            t(if customAgreements.isEmpty then "adm-cust-create-agreement" else "adm-cust-manage-pricing"),
            Icons(Icon.ArrowRight, 14)
          )
        else emptyNode
      )(
        div(
          stackSm,
          span(labelStyle, if isCs then "Individuální smlouvy" else "Customer-specific"),
          if customAgreements.isEmpty then
            emptyHint(if isCs then "Žádná individuální smlouva." else "No customer-specific agreement.")
          else
            div(
              stackXs,
              customAgreements.map(a =>
                div(
                  cls := "mp-cust-agreement",
                  badge(if isCs then "Individuální" else "Custom", BadgeTone.Brand),
                  agreementBadges(a)
                )
              )
            )
        ),
        div(
          stackSm,
          span(labelStyle, if isCs then s"Zděděno z hladiny ${c.tier}" else s"Inherited from ${c.tier} tier"),
          if inherited.isEmpty then
            emptyHint(if isCs then "Hladina nemá výchozí smlouvu — platí veřejný ceník."
            else "Tier has no default agreement — public pricelist applies.")
          else
            div(
              stackXs,
              inherited.map(a => div(cls := "mp-cust-agreement", tierBadge(c.tier, compact = true), agreementBadges(a)))
            )
        ),
        if customAgreements.nonEmpty then
          span(
            smallText,
            if isCs then "Individuální smlouva má přednost před výchozí smlouvou hladiny ve stejné měně."
            else "A customer-specific agreement takes precedence over the tier default in the same currency."
          )
        else emptyNode
      )

    div(stackMd, tierCard, termsCard, agreementsCard)

end CustomerCommercialTab
