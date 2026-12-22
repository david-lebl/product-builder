import type { CustomerPriceAgreement } from '@mpb/pricing-core'
import {
  AlertBanner,
  KitTheme,
  Palette,
  rowBetween,
  rowSm,
  run,
  Segmented,
  smallText,
  stackMd,
  stackSm,
  stackXs,
} from '@mpb/ui-kit'
import { For, type JSX, Show } from 'solid-js'
import type { BackofficeState } from '../state/index.ts'
import { AgreementForm } from './agreement/agreement-form.tsx'
import type { AgreementSession, EditorMode } from './agreement/agreement-session.ts'
import { textsOf } from './manager-parts.tsx'

const jsonShapes = [
  '"currency": "CZK"  ·  "target": {"_tag": "TierDefault", "tier": "Gold"}  ·  {"_tag": "SpecificCustomer", "customerId": "<id>"}',
  '"categoryDiscounts": {"<category-id>": "12.5"}  (0–100 %)',
  '"fixedMaterialRates": {"<material-id>": {"_tag": "PerSheet", "rate": "10"}}  ·  PerUnit, PerSqMeter, PerLinearMeter, PerPerimeterMeter, FlatFee {"amount"}, TieredArea, ByDiscreteParam',
  '"customVolumeCurves": [{"scope": {"categoryId": "<id>"}, "basis": "FinishedUnits", "tiers": [{"minThreshold": "1", "maxThreshold": "99", "multiplier": "0.95"}]}]  ·  TotalPressSheets, TotalAreaSqM',
  '"customVolumeCurves" left out  (= pricelist curves)',
]

/** Editor of a B2B price agreement: a structured form and a JSON mode covering every field of the agreement, including
 * custom volume curves and advanced rate models the form only displays.
 */
export function AgreementEditorView(props: {
  state: BackofficeState
  session: AgreementSession
  /** The agreement being edited; absent when creating one. */
  original?: CustomerPriceAgreement | undefined
  /** The customer to start with; the first one otherwise. */
  defaultCustomerId?: string | undefined
  onDone: () => void
}): JSX.Element {
  const { session, state } = props
  const t = textsOf(state.i18n)
  const defaultCustomerId = () => props.defaultCustomerId ?? state.customers()[0]?.id

  const save = async () => {
    const { original } = props
    const agreement = session.validate({
      existing: state.agreements(),
      original,
      isKnownCustomer: id => state.customers().some(c => c.id === id),
      defaultCustomerId: defaultCustomerId(),
    })
    if (!agreement.ok) return session.issues.set(agreement.error)
    if (!(await state.replaceAgreement(original, agreement.value))) return
    session.issues.set([])
    props.onDone()
  }
  const cancel = () => {
    session.issues.set([])
    props.onDone()
  }

  return (
    <div style={stackMd}>
      <div style={{ ...rowBetween, 'flex-wrap': 'wrap' }}>
        <Segmented<EditorMode>
          options={[
            { value: 'Form', label: <span>{t.pick('Form', 'Formulář')}</span> },
            { value: 'Json', label: <span>JSON</span> },
          ]}
          current={session.mode()}
          onSelect={mode => session.switchMode(mode, defaultCustomerId())}
          ariaLabel={t.pick('Editor mode', 'Režim editoru')}
        />
        <span style={smallText}>
          {t.pick(
            'Precedence: fixed rate > material / finish > category > global',
            'Priorita: fixní sazba > materiál / zušlechtění > kategorie > globální',
          )}
        </span>
      </div>
      <Show when={session.issues().length > 0}>
        <AlertBanner
          tone="Rose"
          title={<span>{t.pick('Cannot save agreement', 'Smlouvu nelze uložit')}</span>}
          lines={session.issues().map(issue => t.pick(issue.en, issue.cs))}
        />
      </Show>
      <Show
        when={session.mode() === 'Form'}
        fallback={
          <div style={stackSm}>
            <span style={smallText}>
              {t.pick(
                'The whole agreement in its API wire format (/api/v1/backoffice/pricing/agreements). Values are validated exactly like on the server.',
                'Celá smlouva ve formátu API (/api/v1/backoffice/pricing/agreements). Hodnoty se ověřují stejně jako na serveru.',
              )}
            </span>
            <textarea
              class="mp-input"
              aria-label="JSON"
              style={{
                'min-height': '420px',
                'font-family': KitTheme.monoStack,
                'font-size': '12px',
                'line-height': '1.5',
              }}
              value={session.json()}
              onInput={ev => session.json.set(ev.currentTarget.value)}
            />
            <div style={stackXs}>
              <span style={{ ...smallText, 'font-weight': '700' }}>
                {t.pick('Value shapes', 'Referenční tvary hodnot')}
              </span>
              <For each={jsonShapes}>
                {shape => (
                  <code style={{ 'font-size': '11px', color: Palette.inkSecondary, 'font-family': KitTheme.monoStack }}>
                    {shape}
                  </code>
                )}
              </For>
            </div>
          </div>
        }
      >
        <AgreementForm state={state} session={session} defaultCustomerId={defaultCustomerId()} />
      </Show>
      <div style={rowSm}>
        <button class="mp-btn mp-btn-primary mp-btn-sm" onClick={() => run(save)}>
          {state.i18n.t('adm-pri-agr-create')}
        </button>
        <button class="mp-btn mp-btn-ghost mp-btn-sm" onClick={cancel}>
          {state.i18n.t('adm-cat-cancel')}
        </button>
      </div>
    </div>
  )
}
