import type { ProductionCostSheet } from '@mpb/pricing-core'
import { type Currency, Decimals, dec } from '@mpb/shared'
import { Badge, Palette, type Ref, rowBetween, rowSm, rowXs, run, sectionTitle, stackMd, stackXs } from '@mpb/ui-kit'
import { createMemo, For, type JSX, Show } from 'solid-js'
import { AgreementDraft } from '../../pricing/agreement-draft.ts'
import type { BackofficeState } from '../../state/index.ts'
import { describeValue } from '../describe-value.ts'
import { byCurrency } from './pricelists.tsx'

/** Overhead factors being typed, per sheet. */
export type OverheadDrafts = Readonly<Partial<Record<Currency, string>>>

export function CostSheets(props: { state: BackofficeState; overhead: Ref<OverheadDrafts> }): JSX.Element {
  const sheets = createMemo(() => byCurrency(props.state.costSheets()))
  return (
    <div style={stackMd}>
      <For each={sheets()}>{sheet => <CostSheet {...props} sheet={sheet} />}</For>
    </div>
  )
}

function CostSheet(props: {
  state: BackofficeState
  overhead: Ref<OverheadDrafts>
  sheet: ProductionCostSheet
}): JSX.Element {
  const typed = () => props.overhead()[props.sheet.currency] ?? String(props.sheet.overheadFactor)
  const type = (value: string | undefined) =>
    props.overhead.update(drafts => ({ ...drafts, [props.sheet.currency]: value }))
  const save = async () => {
    const factor = AgreementDraft.parseDecimal(typed()) ?? props.sheet.overheadFactor
    if (await props.state.saveCostSheet({ ...props.sheet, overheadFactor: Decimals.max(factor, dec(1)) }))
      type(undefined)
  }
  return (
    <div class="mp-card">
      <div style={{ ...rowBetween, 'flex-wrap': 'wrap' }}>
        <div style={rowSm}>
          <h2 style={{ ...sectionTitle, margin: '0' }}>{`Production Cost Sheet (${props.sheet.currency})`}</h2>
          <Badge>{`${props.sheet.entries.length} cost rules`}</Badge>
          <Badge tone="Brand">{`Overhead ×${props.sheet.overheadFactor}`}</Badge>
        </div>
        <Show when={props.state.canManage()}>
          <div style={rowXs}>
            <input
              class="mp-input"
              style={{ width: '100px' }}
              aria-label={`Overhead (${props.sheet.currency})`}
              value={typed()}
              onInput={ev => type(ev.currentTarget.value)}
            />
            <button class="mp-btn mp-btn-primary mp-btn-sm" onClick={() => run(save)}>
              {props.state.i18n.t('adm-pri-cost-save')}
            </button>
          </div>
        </Show>
      </div>
      <div style={stackXs}>
        <For each={props.sheet.entries}>
          {entry => (
            <div
              style={{
                ...rowBetween,
                'font-size': '12px',
                padding: '6px 10px',
                'border-radius': '8px',
                'background-color': Palette.surfaceAlt,
              }}
            >
              <span style={{ color: Palette.inkSecondary }}>{describeValue(entry.target)}</span>
              <span style={{ 'font-weight': '600', color: Palette.ink }}>{describeValue(entry.rate)}</span>
            </div>
          )}
        </For>
      </div>
    </div>
  )
}
