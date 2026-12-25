import { Decimals, type Language, ManufacturingSpeed, type Quantity } from '@mpb/shared'
import {
  type PriceMatrix,
  type PriceMatrixCell,
  type PriceMatrixRow,
  type SpeedTierOption,
  StorefrontError,
} from '@mpb/storefront-api'
import {
  AlertBanner,
  type AppI18n,
  Badge,
  Icon,
  labelStyle,
  mutedText,
  Palette,
  rowBetween,
  rowSm,
  rowXs,
  run,
  SkeletonBlock,
  SkeletonRegion,
  sectionTitle,
  smallText,
  stackXs,
} from '@mpb/ui-kit'
import { For, type JSX, Match, Show, Switch } from 'solid-js'
import { speedLabel } from './domain-labels.ts'
import { formatMoney, formatQuantity } from './formatting.ts'

export type PriceMatrixStatus =
  { _tag: 'Loading' } | { _tag: 'Ready'; matrix: PriceMatrix } | { _tag: 'Failed'; error: StorefrontError }

export type PriceMatrixProps = {
  status: PriceMatrixStatus
  selectedQuantity: Quantity
  selectedSpeed: ManufacturingSpeed
  i18n: AppI18n<Language>
  lang: Language
  subtitle: string
  /** Applies the clicked run size and speed. */
  onSelect: (quantity: Quantity, speed: ManufacturingSpeed) => unknown
  /** Speed tiers of the current quote: their surcharges are shown in the column headers. */
  speedOptions?: readonly SpeedTierOption[]
}

const matrixOf = (s: PriceMatrixStatus): PriceMatrix | undefined => (s._tag === 'Ready' ? s.matrix : undefined)

function Title(props: { i18n: AppI18n<Language>; subtitle: string; iconSize: number }): JSX.Element {
  return (
    <div style={stackXs}>
      <div style={rowSm}>
        <span style={{ color: Palette.brand, 'flex-direction': 'row', 'align-items': 'center' }}>
          <Icon name="Percent" size={props.iconSize} />
        </span>
        <h2 style={{ ...sectionTitle, margin: '0' }}>{props.i18n.t('matrix-title')}</h2>
      </div>
      <p style={{ ...smallText, margin: '0' }}>{props.subtitle}</p>
    </div>
  )
}

/** Quantity × production speed price table shared by the configurator, the calculator widget and the product detail
 * page, as a card. Hidden when there is nothing to compare.
 */
export function PriceMatrixView(props: PriceMatrixProps): JSX.Element {
  const shown = () => props.status._tag === 'Loading' || (matrixOf(props.status)?.rows.length ?? 0) > 0
  return (
    <Show when={shown()}>
      <div class="mp-card mp-price-matrix">
        <div style={{ ...rowBetween, 'flex-wrap': 'wrap', 'align-items': 'flex-end' }}>
          <Title i18n={props.i18n} subtitle={props.subtitle} iconSize={16} />
          <span style={smallText}>{props.i18n.t('matrix-unit-note')}</span>
        </div>
        <Show when={matrixOf(props.status)} fallback={<LoadingSkeleton {...props} />}>
          {matrix => <MatrixTable {...props} matrix={matrix()} />}
        </Show>
      </div>
    </Show>
  )
}

/** The price matrix inside a dismissible modal dialog (used by the configurator). */
export function PriceMatrixModal(props: PriceMatrixProps & { onClose: () => unknown }): JSX.Element {
  const close = () => run(props.onClose)
  return (
    <div class="mp-modal-backdrop" onClick={ev => ev.target === ev.currentTarget && close()}>
      <div class="mp-modal mp-matrix-modal mp-price-matrix" role="dialog" aria-modal="true">
        <div style={{ ...rowBetween, 'align-items': 'flex-start', gap: '12px' }}>
          <Title i18n={props.i18n} subtitle={props.subtitle} iconSize={17} />
          <button
            class="mp-icon-btn mp-icon-btn-sm"
            aria-label={props.lang === 'Cs' ? 'Zavřít' : 'Close'}
            onClick={close}
          >
            <Icon name="Close" size={16} />
          </button>
        </div>
        <div style={{ ...rowBetween, 'flex-wrap': 'wrap' }}>
          <span style={smallText}>{props.i18n.t('matrix-unit-note')}</span>
        </div>
        <Switch>
          <Match when={props.status._tag === 'Loading'}>
            <LoadingSkeleton {...props} />
          </Match>
          <Match when={props.status._tag === 'Failed' && props.status.error}>
            {error => (
              <AlertBanner
                tone="Rose"
                title={<span>{props.i18n.t('cfg-errors-title')}</span>}
                lines={[StorefrontError.message(error())]}
              />
            )}
          </Match>
          <Match when={matrixOf(props.status)}>
            {matrix => (
              <Show
                when={matrix().rows.length > 0}
                fallback={<span style={mutedText}>{props.i18n.t('matrix-unavailable')}</span>}
              >
                <MatrixTable {...props} matrix={matrix()} />
              </Show>
            )}
          </Match>
        </Switch>
      </div>
    </div>
  )
}

const times = (n: number) => Array.from({ length: Math.max(1, n) })

/** Price matrix placeholder reusing the real grid classes, so the table keeps its footprint. Until the tiers are known
 * it has a typical shape: 5 quantities × every production speed.
 */
export function PriceMatrixSkeleton(props: { label: string; rows?: number; cols?: number }): JSX.Element {
  const cols = () => times(props.cols ?? ManufacturingSpeed.options.length)
  return (
    <SkeletonRegion label={props.label} class="mp-skel-matrix">
      <div class="mp-matrix-scroll">
        <div class="mp-matrix-grid">
          <div class="mp-matrix-header">
            <div class="mp-matrix-qty-col">
              <SkeletonBlock width="56px" height={12} />
            </div>
            <For each={cols()}>
              {() => (
                <div class="mp-matrix-speed-col">
                  <SkeletonBlock width="64px" height={12} />
                </div>
              )}
            </For>
          </div>
          <For each={times(props.rows ?? 5)}>
            {() => (
              <div class="mp-matrix-row">
                <div class="mp-matrix-qty-col">
                  <SkeletonBlock width="64px" height={14} />
                </div>
                <For each={cols()}>
                  {() => (
                    <div class="mp-matrix-speed-col">
                      <div class="mp-skel-cell">
                        <SkeletonBlock width="70%" height={12} />
                        <SkeletonBlock width="50%" height={10} />
                      </div>
                    </div>
                  )}
                </For>
              </div>
            )}
          </For>
        </div>
      </div>
    </SkeletonRegion>
  )
}

/** One column per known speed tier (all speeds until the quote lists them). */
function LoadingSkeleton(props: PriceMatrixProps): JSX.Element {
  return (
    <PriceMatrixSkeleton
      label={props.i18n.t('matrix-loading')}
      cols={props.speedOptions?.length || ManufacturingSpeed.options.length}
    />
  )
}

function MatrixTable(props: PriceMatrixProps & { matrix: PriceMatrix }): JSX.Element {
  const isCs = () => props.lang === 'Cs'
  const money = (amount: PriceMatrixCell['unitNet']) => formatMoney(amount, props.matrix.currency, props.lang)

  const surcharge = (speed: ManufacturingSpeed) => {
    const option = props.speedOptions?.find(o => o.speed === speed)
    const percent = option && Decimals.round(option.surchargePercent, 0)
    return percent?.isZero() ? undefined : percent
  }

  const cell = (row: PriceMatrixRow, speed: ManufacturingSpeed) => {
    const found = row.cells.find(c => c.speed === speed)
    if (!found)
      return (
        <button class="mp-matrix-cell-btn mp-matrix-cell-disabled" disabled>
          <span>—</span>
        </button>
      )
    if (!found.available)
      return (
        <button class="mp-matrix-cell-btn mp-matrix-cell-disabled" disabled data-tooltip={found.unavailableReason}>
          <span style={{ 'font-size': '13px', 'font-weight': '700' }}>—</span>
          <span class="mp-matrix-total">{props.i18n.t('matrix-unavailable')}</span>
        </button>
      )
    const active = () => row.quantity === props.selectedQuantity && speed === props.selectedSpeed
    return (
      <button
        class={active() ? 'mp-matrix-cell-btn mp-matrix-cell-active' : 'mp-matrix-cell-btn'}
        aria-pressed={active()}
        onClick={() => run(() => props.onSelect(row.quantity, speed))}
      >
        <div style={{ ...rowXs, 'justify-content': 'center' }}>
          <Show when={active()}>
            <span style={{ color: Palette.brand, 'flex-direction': 'row', 'align-items': 'center' }}>
              <Icon name="Check" size={13} strokeWidth={2.5} />
            </span>
          </Show>
          <span class={active() ? 'mp-matrix-unit mp-matrix-unit-active' : 'mp-matrix-unit'}>
            {`${money(found.unitNet)}/${isCs() ? 'ks' : 'pc'}`}
          </span>
        </div>
        <span class="mp-matrix-total">{money(found.grossTotal)}</span>
      </button>
    )
  }

  return (
    <div class="mp-matrix-scroll">
      <div class="mp-matrix-grid mp-num" role="grid" aria-label={isCs() ? 'Cenová matice' : 'Price matrix'}>
        <div class="mp-matrix-header" role="row">
          <div class="mp-matrix-qty-col" role="columnheader">
            <span style={labelStyle}>{props.i18n.t('matrix-col-qty')}</span>
          </div>
          <For each={props.matrix.speeds}>
            {speed => (
              <div class="mp-matrix-speed-col" role="columnheader">
                <div style={{ ...rowXs, 'justify-content': 'center', 'flex-wrap': 'wrap' }}>
                  <span style={labelStyle}>{speedLabel(speed, props.lang)}</span>
                  <Show when={surcharge(speed)}>
                    {percent => (
                      <Badge tone={percent().lt(0) ? 'Emerald' : 'Amber'}>
                        {`${percent().gt(0) ? '+' : ''}${percent()}%`}
                      </Badge>
                    )}
                  </Show>
                </div>
              </div>
            )}
          </For>
        </div>
        <For each={props.matrix.rows}>
          {row => {
            const selected = () => row.quantity === props.selectedQuantity
            return (
              <div class={selected() ? 'mp-matrix-row mp-matrix-row-active' : 'mp-matrix-row'} role="row">
                <div class="mp-matrix-qty-col" role="rowheader">
                  <span
                    style={{
                      'font-size': '14px',
                      'font-weight': '700',
                      color: selected() ? Palette.brandDark : Palette.ink,
                    }}
                  >
                    {`${formatQuantity(row.quantity, props.lang)} ${isCs() ? 'ks' : 'pcs'}`}
                  </span>
                  <Show when={row.savingsVsSmallestPercent?.gt(0) && row.savingsVsSmallestPercent}>
                    {percent => <Badge tone="Emerald">{props.i18n.t('matrix-save-badge', { pct: percent() })}</Badge>}
                  </Show>
                </div>
                <For each={props.matrix.speeds}>
                  {speed => (
                    <div class="mp-matrix-speed-col" role="gridcell">
                      {cell(row, speed)}
                    </div>
                  )}
                </For>
              </div>
            )
          }}
        </For>
      </div>
    </div>
  )
}
