package mpbuilder.admin.views.customers

import com.raquo.laminar.api.L.{Button as _, *}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.admin.state.{BackofficeState, StaffIssue}
import mpbuilder.admin.views.customers.CustomerUi.*
import mpbuilder.customers.*
import mpbuilder.pricing.{AgreementTarget, CustomerPriceAgreement}
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.{Button, Controls, FormLayout, Icons, NumberField, SelectField}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.shared.form.DomainRules
import mpbuilder.ui.kit.form.{Field, FieldIssue, Form, Rule}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Pricing & Terms tab: pricing tier (with confirm step + agreement preview), payment terms editor with eligibility
  * rules and credit usage, and the custom / tier-default price agreements that apply to the customer.
  */
private[views] final class CustomerCommercialTab(
    state: BackofficeState,
    id: CustomerId,
    customer: Signal[CustomerView],
    stats: Signal[OrderStats],
    canManage: Signal[Boolean]
):
  import CustomerCommercialTab.*

  private given i18n: AppI18n[Language] = state.i18n

  private val canEdit: Signal[Boolean] =
    customer.combineWithFn(canManage)((c, manages) => manages && c.status != CustomerStatus.Deactivated).distinct

  // ── Payment terms form ─────────────────────────────────────────────────────

  private val savedTerms: Signal[PaymentTerms] = customer.map(_.paymentTerms).distinct

  val termsKind: VarRef[TermsKind] = VarRef(TermsKind.Prepaid)
  val dueDays                      = Field("customer-due-days", DefaultDueDays, Rule.int.andThen(Rule.between(1, 90)))
  val creditLimit                  = Field(
    "customer-credit-limit",
    DefaultLimit,
    DomainRules.money.ensure(_.value > 0, FieldIssue.App("err-positive"))
  )
  val currency: VarRef[Currency] = VarRef(Currency.CZK)

  val termsForm: Form = Form.dynamic(if termsKind.now() == TermsKind.Net then Seq(dueDays, creditLimit) else Nil)

  /** The terms as entered. */
  private val terms: Signal[Either[FieldIssue, PaymentTerms]] =
    termsKind.signal.combineWithFn(dueDays.parsed, creditLimit.parsed, currency.signal) { (kind, days, limit, cur) =>
      kind match
        case TermsKind.Prepaid => Right(PaymentTerms.PrepaidOnly)
        case TermsKind.Net     =>
          for
            d <- days
            l <- limit
          yield PaymentTerms.NetInvoice(d, Price(l, cur))
    }

  val termsChanged: Signal[Boolean] =
    terms.combineWithFn(savedTerms)((entered, saved) => entered != Right(saved)).distinct

  private val loaded: VarRef[Option[PaymentTerms]] = VarRef(None)

  /** Starts over from the saved terms. */
  def loadTerms(saved: PaymentTerms): UIO[Unit] = loaded.set(Some(saved)) *> termsForm.reset *> (saved match
    case PaymentTerms.PrepaidOnly =>
      termsKind.set(TermsKind.Prepaid) *> dueDays.reset(DefaultDueDays) *> creditLimit.reset(DefaultLimit)
    case PaymentTerms.NetInvoice(days, limit) =>
      termsKind.set(TermsKind.Net) *> dueDays.reset(days.toString) *>
        creditLimit.reset(limit.amount.value.bigDecimal.stripTrailingZeros.toPlainString) *>
        currency.set(limit.currency))

  private val saveTerms: UIO[Unit] =
    termsForm.submit(terms.unsafeCurrent)(
      state.grantCustomerPaymentTerms(id, _).catchAll(err => termsForm.reject(StaffIssue.of(err)))
    )

  // ── Tier ───────────────────────────────────────────────────────────────────

  /** The tier picked but not applied yet. */
  val pendingTier: VarRef[Option[CustomerTier]] = VarRef(None)
  private val tierForm: Form                    = Form()

  private def applyTier(tier: CustomerTier): UIO[Unit] =
    tierForm.submit(Right(tier))(
      state
        .changeCustomerTier(id, _)
        .foldZIO(err => tierForm.reject(StaffIssue.of(err)), _ => pendingTier.set(None))
    )

  private val tierCard: HtmlElement =
    sectionCard(Icon.Star, i18n.t("adm-cust-tier-label"))(
      p(mutedText, margin := "0", child.text <-- i18n.t("adm-cust-tier-note")),
      child <-- pendingTier.signal.combineWithFn(customer, state.agreements.signal, canEdit, i18n.language) {
        (picked, c, agreements, editable, lang) =>
          val isCs     = lang == Language.Cs
          val pending  = picked.filter(_ != c.tier)
          val selected = pending.getOrElse(c.tier)
          val preview  = agreements.filter(_.target == AgreementTarget.TierDefault(selected))
          div(
            stackSm,
            if editable then
              Controls.segmented[CustomerTier](
                options = CustomerTier.values.toList.map(tier => tier -> tierBadge(tier, compact = true)),
                current = selected,
                onSelect = tier => pendingTier.set(Option.when(tier != c.tier)(tier)),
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
              preview.map(agreementBadges(_, lang))
            ),
            pending.map(next =>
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
                  Button(i18n.t("adm-cust-apply-tier"), applyTier(next)).primary.small
                    .icon(Icon.Check)
                    .loading(tierForm.busy)
                    .ui,
                  Button(i18n.t("adm-cat-cancel"), pendingTier.set(None)).ghost.small.ui
                )
              )
            )
          )
      },
      FormLayout.issue(tierForm.issue)
    )

  // ── Payment terms ──────────────────────────────────────────────────────────

  private val termsEditor: HtmlElement =
    FormLayout.form(saveTerms)(
      child <-- termsKind
        .combineLatest(i18n.t("adm-cust-terms-kind"))
        .map((kind, name) =>
          Controls.segmented[TermsKind](
            options = List(
              TermsKind.Prepaid -> span(child.text <-- i18n.t("adm-cust-terms-prepaid")),
              TermsKind.Net     -> span(child.text <-- i18n.t("adm-cust-terms-net"))
            ),
            current = kind,
            onSelect = termsKind.set,
            fullWidth = true,
            ariaLabel = name
          )
        ),
      span(
        smallText,
        hidden <-- termsKind.mapDistinct(_ != TermsKind.Prepaid),
        child.text <-- i18n.t("adm-cust-terms-prepaid-note")
      ),
      div(
        stackSm,
        hidden <-- termsKind.mapDistinct(_ != TermsKind.Net),
        FormLayout.grid(3)(
          NumberField(dueDays).label(i18n.t("adm-cust-f-due")).required.min(BigDecimal(1)).max(BigDecimal(90)).ui,
          NumberField(creditLimit)
            .label(i18n.t("adm-cust-f-limit"))
            .required
            .decimal
            .min(BigDecimal(0))
            .step(BigDecimal(1000))
            .ui,
          SelectField
            .of(currency, "customer-credit-currency", Currency.values.toSeq)(_.toString)
            .label(i18n.t("adm-cust-f-currency"))
            .ui
        ),
        div(
          rowWrap,
          span(smallText, child.text <-- i18n.t("adm-cust-quick-due")),
          List("7", "14", "30", "60").map { days =>
            val chosen = dueDays.raw.mapDistinct(_.trim == days)
            button(
              typ := "button",
              cls <-- chosen.map(if _ then "mp-pill-active" else "mp-pill"),
              aria.pressed <-- chosen.map(_.toString),
              onClick.run(dueDays.set(days)),
              days
            )
          }
        )
      ),
      FormLayout.issue(termsForm.issue),
      FormLayout
        .actions(
          Button.submit(i18n.t("adm-cust-save-terms")).primary.small.icon(Icon.Check).loading(termsForm.busy).ui,
          Button(i18n.t("adm-cust-reset"), savedTerms.current.flatMap(loadTerms)).ghost.small.ui
        )
        .amend(hidden <-- termsChanged.map(!_))
    )

  private val termsCard: HtmlElement =
    sectionCard(Icon.Wallet, i18n.t("adm-cust-terms-label"))(
      // Only terms saved in the meantime replace what is being entered, not showing the tab again.
      savedTerms --> (saved => UiRuntime.run(ZIO.unlessDiscard(loaded.now().contains(saved))(loadTerms(saved)))),
      child <-- customer.combineWithFn(stats, i18n.language)((c, orders, lang) =>
        div(
          stackSm,
          div(
            rowWrap,
            span(smallText, child.text <-- i18n.t("adm-cust-terms-current")),
            badge(
              termsSummary(c.paymentTerms, lang),
              if c.paymentTerms == PaymentTerms.PrepaidOnly then BadgeTone.Neutral else BadgeTone.Emerald
            )
          ),
          creditUsage(c, orders, lang),
          Option.when(!c.isActiveB2b)(
            div(
              cls := "mp-cust-inline-note",
              Icons(Icon.Info, 14),
              span(
                child.text <-- (
                  if c.segment.isB2b then
                    i18n.t("adm-cust-terms-inactive", Map("status" -> statusLabel(c.status, lang)))
                  else i18n.t("adm-cust-terms-b2b-only")
                )
              )
            )
          )
        )
      ),
      child.maybe <-- customer
        .combineWithFn(canEdit)((c, editable) =>
          if !editable then None
          else if c.isActiveB2b then Some(TermsAccess.Edit)
          else Option.when(c.paymentTerms != PaymentTerms.PrepaidOnly)(TermsAccess.Revoke)
        )
        .distinct
        .map(_.map {
          case TermsAccess.Edit   => termsEditor
          case TermsAccess.Revoke =>
            Button(
              i18n.t("adm-cust-terms-prepaid"),
              state.grantCustomerPaymentTerms(id, PaymentTerms.PrepaidOnly).catchAll(state.showError)
            ).small.ui
        })
    )

  // ── Agreements ─────────────────────────────────────────────────────────────

  private def agreementsCard(agreements: List[CustomerPriceAgreement], c: CustomerView, lang: Language): HtmlElement =
    val isCs             = lang == Language.Cs
    val customAgreements = agreements.filter(_.target == AgreementTarget.SpecificCustomer(id))
    val inherited        = agreements.filter(_.target == AgreementTarget.TierDefault(c.tier))
    sectionCard(
      Icon.Percent,
      i18n.t("adm-cust-agreements-title"),
      child.maybe <-- canManage.map(
        Option.when(_)(
          Button(
            i18n.t(if customAgreements.isEmpty then "adm-cust-create-agreement" else "adm-cust-manage-pricing"),
            state.openCustomerPricing(id)
          ).small.iconEnd(Icon.ArrowRight).ui
        )
      )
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
                agreementBadges(a, lang)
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
            inherited.map(a =>
              div(cls := "mp-cust-agreement", tierBadge(c.tier, compact = true), agreementBadges(a, lang))
            )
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

  val ui: HtmlElement =
    div(
      stackMd,
      tierCard,
      termsCard,
      child <-- state.agreements.signal.combineWithFn(customer, i18n.language)(agreementsCard)
    )

  private def creditUsage(c: CustomerView, stats: OrderStats, lang: Language): Mod[HtmlElement] =
    val isCs = lang == Language.Cs
    c.paymentTerms match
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
            span(labelStyle, child.text <-- i18n.t("adm-cust-credit-usage")),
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
      case PaymentTerms.PrepaidOnly => emptyMod

private[views] object CustomerCommercialTab:

  enum TermsKind derives CanEqual:
    case Prepaid, Net

  /** What the current customer allows: any terms, or only going back to prepaid. */
  private enum TermsAccess derives CanEqual:
    case Edit, Revoke

  /** What the invoice terms start from while the customer has none. */
  private val DefaultDueDays = "14"
  private val DefaultLimit   = "50000"

  private def agreementBadges(a: CustomerPriceAgreement, lang: Language): HtmlElement =
    val isCs          = lang == Language.Cs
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
