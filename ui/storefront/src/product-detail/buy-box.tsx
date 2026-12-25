import type { CategoryPreset } from '@mpb/catalog-core'
import { Decimals, LocalizedString, Money, Quantity } from '@mpb/shared'
import { StorefrontError } from '@mpb/storefront-api'
import {
  Badge,
  Icon,
  type IconName,
  InlinePriceSkeleton,
  InputFilter,
  labelStyle,
  mutedText,
  Palette,
  PriceSkeleton,
  rowBetween,
  rowSm,
  rowWrap,
  run,
  smallText,
  stackSm,
  stackXs,
} from '@mpb/ui-kit'
import { formatMoney, pluralKey, speedLabel } from '@mpb/ui-shared'
import { createMemo, For, type JSX, Match, Show, Switch } from 'solid-js'
import { caseOf } from '../case-of.ts'
import type { DetailContext } from './context.ts'

type Section = { c: DetailContext }
type PresetSection = Section & { preset: CategoryPreset }

const inlineIcon: JSX.CSSProperties = { 'flex-direction': 'row', 'align-items': 'center' }

/** Right column. Custom configuration is the primary path: the box leads with "configure your own" and "design it
 * online"; ready-made presets are a secondary quick start for newcomers (and for reorder-style products such as business
 * cards) with their own add-to-cart / quick-order.
 */
export function BuyBox(props: Section): JSX.Element {
  const { c } = props
  const shortDescription = () => c.listing()?.tagline ?? c.cat().description
  return (
    <div class="mp-pd-buy">
      <div style={stackSm}>
        <h1 class="mp-pd-title">{LocalizedString.text(c.cat().name, c.lang())}</h1>
        <Show when={shortDescription()}>
          {text => (
            <p style={{ 'font-size': '16px', 'line-height': '1.55', color: Palette.inkSecondary, margin: '0' }}>
              {LocalizedString.text(text(), c.lang())}
            </p>
          )}
        </Show>
        <div style={rowWrap}>
          <For each={c.cat().components}>
            {component => (
              <span class="mp-chip">
                <Icon name="Layers" size={13} />
                {LocalizedString.text(component.label, c.lang())}
              </span>
            )}
          </For>
          <Show when={c.presets().length > 0}>
            <span class="mp-chip">
              <Icon name="Sparkles" size={13} />
              {c.t(pluralKey('catalog-presets', c.presets().length, c.lang()), { count: String(c.presets().length) })}
            </span>
          </Show>
        </div>
        <FromPrice c={c} />
      </div>
      <CreatePaths c={c} />
      <Show
        when={c.presets().length > 0}
        fallback={<p style={{ ...smallText, margin: '0' }}>{c.t('detail-no-presets')}</p>}
      >
        <QuickStart c={c} />
      </Show>
    </div>
  )
}

/** "From X" teaser — the cheapest ready preset quote, so the custom-first box still anchors a price. */
function FromPrice(props: Section): JSX.Element {
  const { c } = props
  const cheapest = createMemo(() =>
    c
      .presets()
      .flatMap(p => caseOf(c.quoteOf(p), 'Ready')?.result.pricing.effectiveQuote.grossTotal ?? [])
      .reduce<Money | undefined>((min, price) => (min === undefined || price.lt(min) ? price : min), undefined),
  )
  return (
    <Show when={cheapest()}>
      {price => (
        <div style={rowSm}>
          <span class="mp-num" style={{ 'font-size': '18px', 'font-weight': '800', color: Palette.ink }}>
            {c.t('detail-from-price', { price: formatMoney(price(), c.currency(), c.lang()) })}
          </span>
          <span style={smallText}>{c.t('detail-from-price-note')}</span>
        </div>
      )}
    </Show>
  )
}

function PathCard(props: Section & { icon: IconName; titleKey: string; descKey: string }): JSX.Element {
  return (
    <>
      <span class="mp-pd-path-icon">
        <Icon name={props.icon} size={20} />
      </span>
      <div class="mp-pd-path-copy">
        <span class="mp-pd-path-title">{props.c.t(props.titleKey)}</span>
        <span class="mp-pd-path-desc">{props.c.t(props.descKey)}</span>
      </div>
      <span class="mp-pd-path-arrow">
        <Icon name="ArrowRight" size={18} />
      </span>
    </>
  )
}

function CreatePaths(props: Section): JSX.Element {
  const { c } = props
  const studioCard = () => <PathCard c={c} icon="Palette" titleKey="detail-studio-title" descKey="detail-studio-desc" />
  const embedded = () => (c.props.onDesignInStudio ? c.activePreset() : undefined)
  return (
    <div class="mp-pd-paths">
      <span style={labelStyle}>{c.t('detail-make-own-title')}</span>
      <button
        class="mp-pd-path mp-pd-path-primary"
        onClick={() => run(() => c.state.openBuilder(c.cat().id, c.activePreset()?.id))}
      >
        <PathCard c={c} icon="Sliders" titleKey="detail-configure-title" descKey="detail-configure-desc" />
      </button>
      <Switch>
        <Match when={embedded()}>
          {preset => (
            <button
              class="mp-pd-path mp-pd-path-studio"
              onClick={() => run(() => c.props.onDesignInStudio?.(c.cat(), preset().id))}
            >
              {studioCard()}
            </button>
          )}
        </Match>
        <Match when={c.props.designStudioHref}>
          {href => (
            <a class="mp-pd-path mp-pd-path-studio" href={href()}>
              {studioCard()}
            </a>
          )}
        </Match>
      </Switch>
      <Show when={c.activePreset()}>
        {preset => (
          <div style={{ ...inlineIcon, gap: '6px', 'flex-wrap': 'wrap' }}>
            <span style={smallText}>
              {c.t('detail-configure-hint', { preset: LocalizedString.text(preset().name, c.lang()) })}
            </span>
            <button class="mp-pd-link" onClick={() => run(() => c.state.openBuilder(c.cat().id))}>
              {c.t('detail-start-blank')}
            </button>
          </div>
        )}
      </Show>
    </div>
  )
}

function QuickStart(props: Section): JSX.Element {
  const { c } = props
  return (
    <div class="mp-pd-quick">
      <div style={stackXs}>
        <div style={rowSm}>
          <span style={{ ...inlineIcon, color: Palette.brand }}>
            <Icon name="Zap" size={15} />
          </span>
          <span style={{ 'font-size': '15px', 'font-weight': '700', color: Palette.ink }}>
            {c.t('detail-quick-start-title')}
          </span>
        </div>
        <p style={{ ...smallText, margin: '0' }}>{c.t('detail-quick-start-desc')}</p>
      </div>
      <div class="mp-pd-preset-list" role="radiogroup">
        <For each={c.presets()}>{preset => <PresetOption c={c} preset={preset} />}</For>
      </div>
      <Show when={c.activePreset()}>{preset => <PresetOrder c={c} preset={preset()} />}</Show>
    </div>
  )
}

function PresetOption(props: PresetSection): JSX.Element {
  const { c } = props
  const active = () => c.activePreset()?.id === props.preset.id
  const priceStyle: JSX.CSSProperties = {
    'font-size': '14px',
    'font-weight': '700',
    color: Palette.ink,
    'white-space': 'nowrap',
  }
  return (
    <button
      class={active() ? 'mp-pd-preset mp-pd-preset-active' : 'mp-pd-preset'}
      role="radio"
      aria-checked={active()}
      onClick={() => c.props.selectedPreset.set(props.preset.id)}
    >
      <span class="mp-pd-radio">
        <Show when={active()}>
          <span class="mp-pd-radio-dot" />
        </Show>
      </span>
      <div style={{ 'flex-direction': 'column', gap: '2px', 'flex-grow': '1', 'min-width': '0' }}>
        <span style={{ 'font-size': '14px', 'font-weight': '700', color: Palette.ink }}>
          {LocalizedString.text(props.preset.name, c.lang())}
        </span>
        <span style={smallText}>{c.presetSummary(props.preset, c.quantityOf(props.preset))}</span>
      </div>
      <PresetPrice c={c} preset={props.preset} style={priceStyle} failedStyle={priceStyle} width={64} height={14} />
    </button>
  )
}

/** The gross price of a preset, a skeleton while it loads, or a dash. */
export function PresetPrice(
  props: PresetSection & { style: JSX.CSSProperties; failedStyle: JSX.CSSProperties; width: number; height: number },
): JSX.Element {
  const quote = () => props.c.quoteOf(props.preset)
  return (
    <Switch fallback={<span style={props.failedStyle}>—</span>}>
      <Match when={caseOf(quote(), 'Ready')}>
        {ready => (
          <span class="mp-num" style={props.style}>
            {formatMoney(ready().result.pricing.effectiveQuote.grossTotal, props.c.currency(), props.c.lang())}
          </span>
        )}
      </Match>
      <Match when={quote()._tag === 'Loading'}>
        <InlinePriceSkeleton label={props.c.t('detail-loading-price')} width={props.width} height={props.height} />
      </Match>
    </Switch>
  )
}

const MAX_PRESET_QUANTITY = 1_000_000
const LADDER = [1, 2, 5, 10, 25, 50, 100, 250, 500, 1000, 2500, 5000, 10000]

/** Quick quantity choices around the preset's default: a log-scale ladder, the 6 values nearest the default. */
function quantityChoices(standard: number): number[] {
  const distance = (q: number) => Math.abs(Math.log(q) - Math.log(standard))
  return [...new Set([standard, ...LADDER])]
    .sort((a, b) => distance(a) - distance(b))
    .slice(0, 6)
    .sort((a, b) => a - b)
}

function QuantityPicker(props: PresetSection): JSX.Element {
  const { c } = props
  const current = () => c.quantityOf(props.preset)
  const standard = () => props.preset.defaultSpecs.quantity
  const setQuantity = (q: number) => {
    if (q !== current()) c.state.setPresetQuantity(c.cat().id, props.preset.id, Quantity.unsafe(q))
  }
  return (
    <div class="mp-pd-qty">
      <div style={rowBetween}>
        <label style={labelStyle}>{c.t('detail-quantity-label')}</label>
        <Show when={current() !== standard()}>
          <button class="mp-pd-link" onClick={() => setQuantity(standard())}>
            {c.t('detail-quantity-reset')}
          </button>
        </Show>
      </div>
      <div class="mp-pd-qty-row">
        <For each={quantityChoices(standard())}>
          {q => (
            <button
              class={q === current() ? 'mp-pill-active' : 'mp-pill'}
              style={{ padding: '6px 12px' }}
              onClick={() => setQuantity(q)}
            >
              {q}
            </button>
          )}
        </For>
        {/* Commits on change (blur / Enter) only, so half-typed numbers are not priced. */}
        <input
          class="mp-input mp-pd-qty-input"
          aria-label={c.isCs() ? 'Vlastní počet kusů' : 'Custom quantity'}
          value={current()}
          {...InputFilter.Digits.props}
          onChange={ev => {
            const n = Number(ev.currentTarget.value.trim())
            if (Number.isInteger(n) && n >= 1 && n <= MAX_PRESET_QUANTITY) setQuantity(n)
            else ev.currentTarget.value = String(current())
          }}
        />
      </div>
    </div>
  )
}

/** Price + order-as-is actions for the selected preset (secondary to the custom paths above). */
function PresetOrder(props: PresetSection): JSX.Element {
  const { c } = props
  const quote = () => c.quoteOf(props.preset)
  const pricing = () => caseOf(quote(), 'Ready')?.result.pricing
  const speed = () => c.speedOf(props.preset)
  const money = (amount: Money) => formatMoney(amount, c.currency(), c.lang())
  return (
    <div class="mp-pd-price-box">
      <QuantityPicker c={c} preset={props.preset} />
      <Switch>
        <Match when={quote()._tag === 'Loading'}>
          <PriceSkeleton label={c.t('detail-loading-price')} />
        </Match>
        <Match when={caseOf(quote(), 'Failed')}>
          {failed => (
            <span style={{ 'font-size': '13px', color: Palette.roseInk }}>
              {StorefrontError.message(failed().error)}
            </span>
          )}
        </Match>
        <Match when={pricing()}>
          {p => (
            <div style={stackXs}>
              <div style={{ 'flex-direction': 'row', 'align-items': 'flex-end', gap: '10px', 'flex-wrap': 'wrap' }}>
                <span class="mp-pd-price mp-num">{money(p().effectiveQuote.grossTotal)}</span>
                <Show when={p().walkInBaseQuote}>
                  {walkIn => (
                    <span style={{ ...mutedText, 'text-decoration': 'line-through', padding: '0 0 4px 0' }}>
                      {money(walkIn().grossTotal)}
                    </span>
                  )}
                </Show>
                <Show when={p().savingsPercent?.gt(0) && p().savingsPercent}>
                  {percent => (
                    <span style={{ padding: '0 0 4px 0' }}>
                      <Badge tone="Emerald">{`-${Decimals.round(percent(), 0)}% B2B`}</Badge>
                    </span>
                  )}
                </Show>
              </div>
              <span style={smallText}>
                {`${c.isCs() ? 'Bez DPH' : 'Excl. VAT'}: ${money(p().effectiveQuote.netTotal)} · ${money(
                  Money.div(p().effectiveQuote.grossTotal, c.quantityOf(props.preset)),
                )} / ${c.isCs() ? 'ks' : 'pc'}`}
              </span>
            </div>
          )}
        </Match>
      </Switch>
      <div style={{ ...rowSm, padding: '10px 0 0 0', 'border-top': `1px solid ${Palette.edge}` }}>
        <span style={{ ...inlineIcon, color: Palette.emerald }}>
          <Icon name="Truck" size={15} />
        </span>
        <span style={smallText}>{c.t('detail-dispatch-note')}</span>
        <Show when={speed() !== 'Standard'}>
          <Badge tone={speed() === 'Economy' ? 'Emerald' : 'Amber'}>
            {c.t('matrix-speed-selected', { speed: speedLabel(speed(), c.lang()) })}
          </Badge>
        </Show>
      </div>
      <div style={{ 'flex-direction': 'row', gap: '8px', 'flex-wrap': 'wrap' }}>
        <button
          class="mp-btn mp-btn-secondary"
          style={{ 'flex-grow': '1', 'flex-basis': '150px' }}
          onClick={() => run(() => c.state.addPresetToCart(c.cat().id, props.preset.id))}
        >
          <Icon name="Cart" size={16} />
          <span>{c.t('detail-add-cart')}</span>
        </button>
        <Show when={quote()._tag === 'Ready'}>
          <button
            class="mp-btn mp-btn-ghost"
            style={{ 'flex-grow': '1', 'flex-basis': '130px' }}
            onClick={() => run(() => c.state.startPresetQuickOrder(c.cat().id, props.preset.id))}
          >
            <Icon name="Zap" size={15} />
            <span>{c.t('detail-quick-order')}</span>
          </button>
        </Show>
      </div>
    </div>
  )
}
