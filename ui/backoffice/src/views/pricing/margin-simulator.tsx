import type { MarginSimulationResult } from '@mpb/backoffice-api'
import type { CategoryPreset, ProductCategory } from '@mpb/catalog-core'
import { type Currency, CustomerTier, Decimals, LocalizedString, ManufacturingSpeed, Quantity } from '@mpb/shared'
import {
  AlertBanner,
  Badge,
  InputFilter,
  mutedText,
  Palette,
  ref,
  rowBetween,
  rowSm,
  run,
  sectionTitle,
  smallText,
  stackMd,
} from '@mpb/ui-kit'
import { formatMoney, speedLabel } from '@mpb/ui-shared'
import { createMemo, type JSX, Show } from 'solid-js'
import type { BackofficeState } from '../../state/index.ts'
import { describeValue } from '../describe-value.ts'
import { Field, plainOptions, Select, textsOf } from '../manager-parts.tsx'

/** Inputs and last result of the simulator; owned by the manager, so they survive switching tabs. An unknown category
 * or preset stands for the first one.
 */
export const makeSimulatorForm = () => ({
  category: ref(''),
  preset: ref(''),
  quantity: ref('500'),
  currency: ref<Currency>('CZK'),
  speed: ref<ManufacturingSpeed>('Standard'),
  /** `None` = the public price. */
  tier: ref<CustomerTier | 'None'>('None'),
  promo: ref(''),
  result: ref<MarginSimulationResult | undefined>(undefined),
})
export type SimulatorForm = ReturnType<typeof makeSimulatorForm>

/** Live margin simulator: the price, production cost and margin of a preset. Once a result is shown, changing any input
 * runs the simulation again.
 */
export function MarginSimulator(props: { state: BackofficeState; form: SimulatorForm }): JSX.Element {
  const { form, state } = props
  const t = textsOf(state.i18n)
  const name = (x: { name: LocalizedString }) => LocalizedString.text(x.name, t.lang())
  const option = (x: ProductCategory | CategoryPreset) => ({ value: x.id as string, label: name(x) })

  const categories = createMemo(() =>
    Object.values(state.catalog()?.categories ?? {})
      .filter(c => c.presets.length > 0)
      .sort((a, b) => (a.id < b.id ? -1 : 1)),
  )
  const category = () => categories().find(c => c.id === form.category()) ?? categories()[0]
  const presets = () => category()?.presets ?? []
  const preset = () => presets().find(p => p.id === form.preset()) ?? presets()[0]

  let latestRun = 0
  const simulate = async () => {
    const [c, p] = [category(), preset()]
    if (!c || !p) return
    const tier = form.tier()
    const quantity = Number(form.quantity().trim())
    const thisRun = ++latestRun
    const result = await state.simulateMargin({
      categoryId: c.id,
      presetId: p.id,
      quantity: Quantity.unsafe(Number.isInteger(quantity) && quantity > 0 ? quantity : 500),
      currency: form.currency(),
      speed: form.speed(),
      customerTier: tier === 'None' ? undefined : tier,
      promoCode: form.promo().trim() || undefined,
    })
    if (thisRun === latestRun) form.result.set(result)
  }
  const rerunIfShown = () => (form.result() ? simulate() : undefined)

  return (
    <Show
      when={state.catalog()}
      fallback={
        <div class="mp-card">
          <span style={mutedText}>Loading catalog...</span>
        </div>
      }
    >
      <div style={stackMd}>
        <div class="mp-card">
          <h2 style={{ ...sectionTitle, margin: '0' }}>{state.i18n.t('adm-pri-tab-simulator')}</h2>
          <div class="mp-field-row">
            <Field label={t.pick('Category', 'Kategorie')}>
              <Select
                value={category()?.id ?? ''}
                options={categories().map(option)}
                onChange={id => {
                  form.preset.set(categories().find(c => c.id === id)?.presets[0]?.id ?? '')
                  form.category.set(id)
                  return rerunIfShown()
                }}
              />
            </Field>
            <Field label={t.pick('Preset', 'Šablona')}>
              <Select
                value={preset()?.id ?? ''}
                options={presets().map(option)}
                onChange={id => {
                  form.preset.set(id)
                  return rerunIfShown()
                }}
              />
            </Field>
            <Field label={t.pick('Quantity (pcs)', 'Množství (ks)')}>
              <input
                class="mp-input"
                {...InputFilter.Digits.props}
                value={form.quantity()}
                onInput={ev => form.quantity.set(ev.currentTarget.value)}
                onChange={() => run(rerunIfShown)}
              />
            </Field>
          </div>
          <div class="mp-field-row">
            <Field label={t.pick('Currency', 'Měna')}>
              <Select
                value={form.currency()}
                options={plainOptions<Currency>(['CZK', 'USD'])}
                onChange={c => {
                  form.currency.set(c)
                  return rerunIfShown()
                }}
              />
            </Field>
            <Field label={t.pick('Speed', 'Rychlost výroby')}>
              <Select
                value={form.speed()}
                options={ManufacturingSpeed.options.map(s => ({ value: s, label: speedLabel(s, t.lang()) }))}
                onChange={s => {
                  form.speed.set(s)
                  return rerunIfShown()
                }}
              />
            </Field>
            <Field label={t.pick('Customer Tier', 'Cenová hladina')}>
              <Select
                value={form.tier()}
                options={[
                  { value: 'None', label: t.pick('Public (Walk-in)', 'Veřejná (Walk-in)') },
                  ...plainOptions(CustomerTier.options),
                ]}
                onChange={tier => {
                  form.tier.set(tier)
                  return rerunIfShown()
                }}
              />
            </Field>
            <Field label={t.pick('Promo Code (optional)', 'Slevový kód (volitelně)')}>
              <input
                class="mp-input"
                placeholder="SAVE10"
                value={form.promo()}
                onInput={ev => form.promo.set(ev.currentTarget.value)}
                onChange={() => run(rerunIfShown)}
              />
            </Field>
          </div>
          <div style={rowSm}>
            <button class="mp-btn mp-btn-primary" onClick={() => run(simulate)}>
              {state.i18n.t('adm-pri-sim-run')}
            </button>
          </div>
        </div>
        <Show when={form.result()}>
          {result => (
            <SimulationResult state={state} result={result()} productName={category() ? name(category()!) : ''} />
          )}
        </Show>
      </div>
    </Show>
  )
}

function SimulationResult(props: {
  state: BackofficeState
  result: MarginSimulationResult
  productName: string
}): JSX.Element {
  const t = textsOf(props.state.i18n)
  const label = (key: string) => props.state.i18n.t(key)
  const quote = () => props.result.quote
  const margin = () => props.result.margin
  const money = (amount: Parameters<typeof formatMoney>[0]) => formatMoney(amount, quote().currency, t.lang())
  const percent = () => `${Decimals.round(margin().marginPercent, 1).toFixed(1)}%`
  const tone = () => (margin().isBelowCost ? 'Rose' : margin().warnings.length > 0 ? 'Amber' : 'Emerald')
  return (
    <div class="mp-card">
      <div style={{ ...rowBetween, 'flex-wrap': 'wrap' }}>
        <h2 style={{ ...sectionTitle, margin: '0' }}>{`${props.productName} — ${quote().quantity} pcs`}</h2>
        <Badge tone={tone()}>{`Margin ${percent()}`}</Badge>
      </div>
      <div class="mp-kpi-grid">
        <StatBox label={label('adm-pri-sim-net')} value={money(quote().netTotal)} accent={Palette.ink} />
        <StatBox label={label('adm-pri-sim-gross')} value={money(quote().grossTotal)} accent={Palette.brand} />
        <StatBox
          label={label('adm-pri-sim-cost')}
          value={money(margin().productionCostNet)}
          accent={Palette.inkSecondary}
        />
        <StatBox
          label={label('adm-pri-sim-margin')}
          value={`${money(margin().marginNet)} (${percent()})`}
          accent={margin().isBelowCost ? Palette.rose : Palette.emerald}
        />
        <StatBox
          label={label('adm-pri-sim-sheets')}
          value={String(props.result.sheetsUsedTotal)}
          accent={Palette.ink}
        />
      </div>
      <AlertBanner
        tone={tone()}
        title={<span>{label('adm-pri-sim-warnings')}</span>}
        lines={
          margin().warnings.length > 0
            ? margin().warnings.map(describeValue)
            : [
                t.pick(
                  'Healthy margin — above production cost and threshold.',
                  'Zdravá marže — nad výrobními náklady i prahem.',
                ),
              ]
        }
      />
    </div>
  )
}

function StatBox(props: { label: string; value: string; accent: string }): JSX.Element {
  return (
    <div class="mp-kpi-card">
      <span style={{ ...smallText, 'font-weight': '600' }}>{props.label}</span>
      <span style={{ 'font-size': '20px', 'font-weight': '800', color: props.accent }}>{props.value}</span>
    </div>
  )
}
