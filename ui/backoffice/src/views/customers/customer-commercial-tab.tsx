import { type CustomerView, PaymentTerms } from '@mpb/customers-core'
import { AgreementTarget, type CustomerPriceAgreement } from '@mpb/pricing-core'
import { Currency, CustomerSegment, CustomerTier, Decimals, dec, Money } from '@mpb/shared'
import {
  Badge,
  Icon,
  labelStyle,
  mutedText,
  Palette,
  type Ref,
  ref,
  rowBetween,
  rowSm,
  rowWrap,
  rowXs,
  run,
  Segmented,
  smallText,
  stackMd,
  stackSm,
  stackXs,
} from '@mpb/ui-kit'
import { formatMoney, TierBadge } from '@mpb/ui-shared'
import { createMemo, For, type JSX, Match, Show, Switch } from 'solid-js'
import type { BackofficeState } from '../../state/index.ts'
import { plainOptions, Select, type Texts, textsOf } from '../manager-parts.tsx'
import { TermsDraft, type TermsKind, termsValue, validateTerms } from './customer-drafts.ts'
import { type OrderStats, statusLabel, termsSummary } from './customer-format.ts'
import { EmptyHint, FormActions, FormField, InlineNote, SectionCard } from './customer-ui.tsx'

/** Unsaved choices of the tab: a tier waiting for its confirmation and edited payment terms. */
export const makeCommercialEdits = () => ({
  pendingTier: ref<CustomerTier | undefined>(undefined),
  terms: ref<TermsDraft | undefined>(undefined),
})
export type CommercialEdits = ReturnType<typeof makeCommercialEdits>

type TabProps = {
  state: BackofficeState
  customer: CustomerView
  stats: OrderStats
  edits: CommercialEdits
}

/** Pricing & Terms tab: pricing tier (with a confirmation step and a preview of its agreement), payment terms with
 * eligibility rules and credit usage, and the price agreements that apply to the customer.
 */
export function CustomerCommercialTab(props: TabProps): JSX.Element {
  const canEdit = () => props.state.canManage() && props.customer.status !== 'Deactivated'
  return (
    <div style={stackMd}>
      <TierCard {...props} canEdit={canEdit()} />
      <TermsCard {...props} canEdit={canEdit()} />
      <AgreementsCard {...props} />
    </div>
  )
}

const agreementsFor = (state: BackofficeState, target: AgreementTarget): CustomerPriceAgreement[] =>
  state.agreements().filter(a => AgreementTarget.equals(a.target, target))

function AgreementBadges(props: { agreement: CustomerPriceAgreement; t: Texts }): JSX.Element {
  const a = () => props.agreement
  const { t } = props
  const overrides = () =>
    [a().categoryDiscounts, a().materialDiscounts, a().finishDiscounts].reduce(
      (count, discounts) => count + Object.keys(discounts).length,
      0,
    )
  return (
    <div style={rowWrap}>
      <Badge>{a().currency}</Badge>
      <Show when={a().globalDiscount} fallback={<Badge>{t.pick('No global discount', 'Bez globální slevy')}</Badge>}>
        {discount => <Badge tone="Emerald">{`−${discount()}% ${t.pick('global', 'globálně')}`}</Badge>}
      </Show>
      <Show when={a().minimumOrderOverride}>
        {min => <Badge tone="Amber">{`Min ${formatMoney(min(), a().currency, t.lang())}`}</Badge>}
      </Show>
      <Show when={overrides() > 0}>
        <Badge>{`${overrides()} ${t.pick('scoped overrides', 'položkových slev')}`}</Badge>
      </Show>
    </div>
  )
}

// ── Tier ─────────────────────────────────────────────────────────────────────

function TierCard(props: TabProps & { canEdit: boolean }): JSX.Element {
  const { edits, state } = props
  const t = textsOf(state.i18n)
  const current = () => props.customer.tier
  const pending = () => (edits.pendingTier() === current() ? undefined : edits.pendingTier())
  const selected = () => pending() ?? current()
  const preview = createMemo(() => agreementsFor(state, AgreementTarget.tier(selected())))

  return (
    <SectionCard icon="Star" title={state.i18n.t('adm-cust-tier-label')}>
      <p style={{ ...mutedText, margin: '0' }}>
        {t.pick(
          'The tier decides which tier-default price agreement applies to this customer.',
          'Hladina určuje, která výchozí cenová smlouva pro hladinu se na zákazníka uplatní.',
        )}
      </p>
      <div style={stackSm}>
        <Show when={props.canEdit} fallback={<TierBadge tier={current()} />}>
          <Segmented
            options={CustomerTier.options.map(tier => ({ value: tier, label: <TierBadge tier={tier} compact /> }))}
            current={selected()}
            onSelect={edits.pendingTier.set}
            ariaLabel={t.pick('Pricing tier', 'Cenová hladina')}
          />
        </Show>
        <InlineNote>
          <span>
            {preview().length === 0
              ? t.pick(
                  `${selected()} has no tier-default agreement — the public pricelist applies.`,
                  `Hladina ${selected()} nemá výchozí smlouvu — platí veřejný ceník.`,
                )
              : t.pick(`${selected()} tier default:`, `Výchozí smlouva hladiny ${selected()}:`)}
          </span>
          <For each={preview()}>{agreement => <AgreementBadges agreement={agreement} t={t} />}</For>
        </InlineNote>
        <Show when={pending()}>
          {next => (
            <div class="mp-cust-confirm-row">
              <span style={{ 'font-size': '13px', 'font-weight': '600', color: Palette.ink, 'flex-grow': '1' }}>
                {t.pick(
                  `Change tier from ${current()} to ${next()}? This is recorded in the audit log.`,
                  `Změnit hladinu z ${current()} na ${next()}? Změna se zapíše do auditu.`,
                )}
              </span>
              <div style={rowXs}>
                <button
                  class="mp-btn mp-btn-primary mp-btn-sm"
                  onClick={() =>
                    run(async () => {
                      if (await state.changeCustomerTier(props.customer.id, next())) edits.pendingTier.set(undefined)
                    })
                  }
                >
                  <Icon name="Check" size={14} />
                  <span>{state.i18n.t('adm-cust-apply-tier')}</span>
                </button>
                <button class="mp-btn mp-btn-ghost mp-btn-sm" onClick={() => edits.pendingTier.set(undefined)}>
                  {state.i18n.t('adm-cat-cancel')}
                </button>
              </div>
            </div>
          )}
        </Show>
      </div>
    </SectionCard>
  )
}

// ── Payment terms ────────────────────────────────────────────────────────────

function TermsCard(props: TabProps & { canEdit: boolean }): JSX.Element {
  const { state } = props
  const t = textsOf(state.i18n)
  const c = () => props.customer
  const ineligible = (): string | undefined => {
    if (!CustomerSegment.isB2b(c().segment))
      return t.pick(
        'Invoice terms are only available to Business and Agency accounts.',
        'Faktura se splatností je dostupná jen pro firemní a agenturní účty.',
      )
    if (c().status === 'Active') return undefined
    const status = statusLabel(c().status, t.lang())
    return t.pick(
      `Invoice terms can only be granted to active accounts (currently: ${status}).`,
      `Fakturu se splatností lze povolit až aktivnímu účtu (nyní: ${status}).`,
    )
  }
  const isNet = () => c().paymentTerms._tag === 'NetInvoice'

  return (
    <SectionCard icon="Wallet" title={state.i18n.t('adm-cust-terms-label')}>
      <div style={rowWrap}>
        <span style={smallText}>{t.pick('Current:', 'Aktuálně:')}</span>
        <Badge tone={isNet() ? 'Emerald' : 'Neutral'}>{termsSummary(c().paymentTerms, t.lang())}</Badge>
      </div>
      <CreditUsage {...props} t={t} />
      <Switch>
        <Match when={ineligible()}>
          {reason => (
            <div style={stackSm}>
              <InlineNote>
                <span>{reason()}</span>
              </InlineNote>
              <Show when={isNet() && props.canEdit}>
                <div style={rowSm}>
                  <button
                    class="mp-btn mp-btn-secondary mp-btn-sm"
                    onClick={() => run(() => state.grantCustomerPaymentTerms(c().id, PaymentTerms.PrepaidOnly))}
                  >
                    {state.i18n.t('adm-cust-terms-prepaid')}
                  </button>
                </div>
              </Show>
            </div>
          )}
        </Match>
        <Match when={props.canEdit}>
          <TermsEditor {...props} t={t} />
        </Match>
      </Switch>
    </SectionCard>
  )
}

/** How much of the credit limit the unpaid orders (in the limit's currency) use. */
function CreditUsage(props: TabProps & { t: Texts }): JSX.Element {
  const { t } = props
  const usage = createMemo(() => {
    const terms = props.customer.paymentTerms
    if (terms._tag === 'PrepaidOnly') return undefined
    const { amount: limit, currency } = terms.creditLimit
    const used = props.stats.unpaid.find(a => a.currency === currency)?.amount ?? Money.zero
    const percent = limit.gt(0) ? dec(used).times(100).dividedBy(limit) : dec(0)
    return {
      text: `${formatMoney(used, currency, t.lang())} / ${formatMoney(limit, currency, t.lang())}`,
      percent: Decimals.round(percent, 0).toString(),
      width: `${Math.min(percent.toNumber(), 100)}%`,
      tone: percent.gt(100) ? 'mp-cust-meter-over' : percent.gte(80) ? 'mp-cust-meter-warn' : 'mp-cust-meter-ok',
    }
  })
  return (
    <Show when={usage()}>
      {u => (
        <div style={stackXs}>
          <div style={rowBetween}>
            <span style={labelStyle}>{props.state.i18n.t('adm-cust-credit-usage')}</span>
            <span class="mp-num" style={{ 'font-size': '12px', 'font-weight': '700', color: Palette.ink }}>
              {u().text}
            </span>
          </div>
          <div
            class="mp-cust-meter"
            role="meter"
            aria-label={props.state.i18n.t('adm-cust-credit-usage')}
            aria-valuenow={u().percent}
            aria-valuemin={0}
            aria-valuemax={100}
          >
            <div class={`mp-cust-meter-fill ${u().tone}`} style={{ width: u().width }} />
          </div>
          <span style={smallText}>
            {t.pick(
              `Unpaid orders use ${u().percent}% of the credit limit.`,
              `Neuhrazené objednávky čerpají ${u().percent} % limitu.`,
            )}
          </span>
        </div>
      )}
    </Show>
  )
}

const quickDueDays = [7, 14, 30, 60]

function TermsEditor(props: TabProps & { t: Texts }): JSX.Element {
  const { state, t } = props
  const terms: Ref<TermsDraft | undefined> = props.edits.terms
  const tr = (key: string) => state.i18n.t(key)
  const original = () => TermsDraft.from(props.customer)
  const draft = createMemo(() => terms() ?? original())
  const patch = (fields: Partial<TermsDraft>) => terms.set({ ...draft(), ...fields })
  const errors = createMemo(() => validateTerms(draft(), t.isCs()))
  const shown = () => (draft().showErrors ? errors() : {})

  const save = async () => {
    if (Object.keys(errors()).length > 0) return patch({ showErrors: true })
    if (await state.grantCustomerPaymentTerms(props.customer.id, termsValue(draft()))) terms.set(undefined)
  }

  return (
    <div style={stackMd}>
      <Segmented<TermsKind>
        options={[
          { value: 'Prepaid', label: <span>{tr('adm-cust-terms-prepaid')}</span> },
          { value: 'Net', label: <span>{tr('adm-cust-terms-net')}</span> },
        ]}
        current={draft().kind}
        onSelect={kind => patch({ kind })}
        fullWidth
        ariaLabel={t.pick('Payment terms type', 'Typ platebních podmínek')}
      />
      <Show
        when={draft().kind === 'Net'}
        fallback={
          <span style={smallText}>
            {t.pick(
              'Customer pays every order upfront (card or bank transfer) — no credit.',
              'Zákazník platí objednávky předem (karta, převod) — bez úvěru.',
            )}
          </span>
        }
      >
        <div style={stackSm}>
          <div class="mp-field-row">
            <FormField
              label={tr('adm-cust-f-due')}
              value={draft().dueDays}
              onInput={dueDays => patch({ dueDays })}
              error={shown().dueDays}
              required
              kind="number"
            />
            <FormField
              label={tr('adm-cust-f-limit')}
              value={draft().limit}
              onInput={limit => patch({ limit })}
              error={shown().limit}
              required
              kind="number"
            />
            <div class="mp-field">
              <label style={{ ...smallText, 'font-weight': '600', color: Palette.inkSecondary }}>
                {tr('adm-cust-f-currency')}
              </label>
              <Select
                value={draft().currency}
                options={plainOptions(Currency.options)}
                onChange={currency => patch({ currency })}
              />
            </div>
          </div>
          <div style={rowWrap}>
            <span style={smallText}>{t.pick('Quick due days:', 'Rychlá volba splatnosti:')}</span>
            <For each={quickDueDays}>
              {days => (
                <button
                  class={draft().dueDays.trim() === `${days}` ? 'mp-pill-active' : 'mp-pill'}
                  onClick={() => patch({ dueDays: `${days}` })}
                >
                  {days}
                </button>
              )}
            </For>
          </div>
        </div>
      </Show>
      <Show when={!TermsDraft.same(draft(), original())}>
        <FormActions
          saveLabel={tr('adm-cust-save-terms')}
          cancelLabel={tr('adm-cust-reset')}
          onSave={save}
          onCancel={() => terms.set(undefined)}
        />
      </Show>
    </div>
  )
}

// ── Agreements ───────────────────────────────────────────────────────────────

function AgreementsCard(props: TabProps): JSX.Element {
  const { state } = props
  const t = textsOf(state.i18n)
  const tier = () => props.customer.tier
  const custom = createMemo(() => agreementsFor(state, AgreementTarget.customer(props.customer.id)))
  const inherited = createMemo(() => agreementsFor(state, AgreementTarget.tier(tier())))

  return (
    <SectionCard
      icon="Percent"
      title={state.i18n.t('adm-cust-agreements-title')}
      actions={
        <Show when={state.canManage()}>
          <button
            class="mp-btn mp-btn-secondary mp-btn-sm"
            onClick={() => run(() => state.openCustomerPricing(props.customer.id))}
          >
            <span>{state.i18n.t(custom().length === 0 ? 'adm-cust-create-agreement' : 'adm-cust-manage-pricing')}</span>
            <Icon name="ArrowRight" size={14} />
          </button>
        </Show>
      }
    >
      <div style={stackSm}>
        <span style={labelStyle}>{t.pick('Customer-specific', 'Individuální smlouvy')}</span>
        <Show
          when={custom().length > 0}
          fallback={<EmptyHint>{t.pick('No customer-specific agreement.', 'Žádná individuální smlouva.')}</EmptyHint>}
        >
          <div style={stackXs}>
            <For each={custom()}>
              {agreement => (
                <div class="mp-cust-agreement">
                  <Badge tone="Brand">{t.pick('Custom', 'Individuální')}</Badge>
                  <AgreementBadges agreement={agreement} t={t} />
                </div>
              )}
            </For>
          </div>
        </Show>
      </div>
      <div style={stackSm}>
        <span style={labelStyle}>{t.pick(`Inherited from ${tier()} tier`, `Zděděno z hladiny ${tier()}`)}</span>
        <Show
          when={inherited().length > 0}
          fallback={
            <EmptyHint>
              {t.pick(
                'Tier has no default agreement — public pricelist applies.',
                'Hladina nemá výchozí smlouvu — platí veřejný ceník.',
              )}
            </EmptyHint>
          }
        >
          <div style={stackXs}>
            <For each={inherited()}>
              {agreement => (
                <div class="mp-cust-agreement">
                  <TierBadge tier={tier()} compact />
                  <AgreementBadges agreement={agreement} t={t} />
                </div>
              )}
            </For>
          </div>
        </Show>
      </div>
      <Show when={custom().length > 0}>
        <span style={smallText}>
          {t.pick(
            'A customer-specific agreement takes precedence over the tier default in the same currency.',
            'Individuální smlouva má přednost před výchozí smlouvou hladiny ve stejné měně.',
          )}
        </span>
      </Show>
    </SectionCard>
  )
}
