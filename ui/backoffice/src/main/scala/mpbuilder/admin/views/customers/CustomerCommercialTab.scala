package mpbuilder.admin.views.customers

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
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
      pendingTier: Ref[Option[(CustomerId, CustomerTier)]],
      terms: Ref[Option[TermsDraft]]
  )

  def render(
      state: BackofficeState,
      c: CustomerView,
      agreements: List[CustomerPriceAgreement],
      stats: OrderStats,
      refs: Refs,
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
        badge(a.currency.toString, BadgeTone.Neutral),
        a.globalDiscount
          .map(d => badge(s"−${d.value}% ${if isCs then "globálně" else "global"}", BadgeTone.Emerald))
          .getOrElse(badge(if isCs then "Bez globální slevy" else "No global discount", BadgeTone.Neutral)),
        a.minimumOrderOverride
          .map(m => badge(s"Min ${formatMoney(m, a.currency, lang)}", BadgeTone.Amber))
          .getOrElse(UI.empty),
        if overrideCount > 0 then
          badge(s"$overrideCount ${if isCs then "položkových slev" else "scoped overrides"}", BadgeTone.Neutral)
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
        refs.pendingTier.render { pendingOpt =>
          val pending  = pendingOpt.collect { case (id, tier) if id == c.id => tier }.filter(_ != c.tier)
          val selected = pending.getOrElse(c.tier)
          val preview  = tierAgreements(selected)
          div(
            cls := "mp-stack-sm",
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
                    button(
                      cls := "mp-btn mp-btn-primary mp-btn-sm",
                      onClick.run(
                        state
                          .changeCustomerTier(c.id, next)
                          .flatMap(ok => if ok then refs.pendingTier.set(None) else IO.unit)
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
              case None => UI.empty
            )
          )
        }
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
          badge(
            termsSummary(c.paymentTerms, lang),
            if c.paymentTerms == PaymentTerms.PrepaidOnly then BadgeTone.Neutral else BadgeTone.Emerald
          )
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
                    button(
                      cls := "mp-btn mp-btn-secondary mp-btn-sm",
                      onClick.run(state.grantCustomerPaymentTerms(c.id, PaymentTerms.PrepaidOnly)),
                      t("adm-cust-terms-prepaid")
                    )
                  )
                case _ => UI.empty
              )
            )
          case None if !canEdit => UI.empty
          case None             =>
            refs.terms.render { draftOpt =>
              val original                                   = TermsDraft.from(c)
              val d                                          = draftOpt.filter(_.customerId == c.id).getOrElse(original)
              val errs                                       = validateTerms(d, isCs)
              val shown                                      = if d.showErrors then errs else Map.empty[String, String]
              val dirty                                      = !d.sameAs(original)
              def upd(f: TermsDraft => TermsDraft): IO[Unit] = refs.terms.set(Some(f(d)))
              div(
                cls := "mp-stack-md",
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
                    cls := "mp-stack-sm",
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
                        label(
                          cls        := "mp-small",
                          fontWeight := ("600"),
                          color      := inkSecondary,
                          t("adm-cust-f-currency")
                        ),
                        select(
                          cls := "mp-input",
                          bindValue(d.currency.toString),
                          onChange.mapToValue.runWith(v =>
                            Currency.values
                              .find(_.toString == v)
                              .map(cur => upd(_.copy(currency = cur)))
                              .getOrElse(IO.unit)
                          ),
                          Currency.values.toList
                            .map(cur =>
                              option(bindValue(cur.toString), L.selected.bind(cur == d.currency), cur.toString)
                            )
                        )
                      )
                    ),
                    div(
                      cls := "mp-row-wrap",
                      span(cls := "mp-small", if isCs then "Rychlá volba splatnosti:" else "Quick due days:"),
                      UI.fragment(
                        List(7, 14, 30, 60).map { n =>
                          button(
                            cls := (if d.dueDays.trim == n.toString then "mp-pill-active" else "mp-pill"),
                            onClick.run(upd(_.copy(dueDays = n.toString))),
                            s"$n"
                          )
                        }*
                      )
                    )
                  )
                else
                  span(
                    cls := "mp-small",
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
                          .flatMap(ok => if ok then refs.terms.set(None) else IO.unit)),
                      Icons(Icon.Check, 14),
                      t("adm-cust-save-terms")
                    ),
                    button(
                      cls := "mp-btn mp-btn-ghost mp-btn-sm",
                      onClick.run(refs.terms.set(None)),
                      t("adm-cust-reset")
                    )
                  )
                else UI.empty
              )
            }
      )

    // ── Agreements ───────────────────────────────────────────────────────────
    val inherited          = tierAgreements(c.tier)
    val agreementsCard: UI =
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
                  badge(if isCs then "Individuální" else "Custom", BadgeTone.Brand),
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
