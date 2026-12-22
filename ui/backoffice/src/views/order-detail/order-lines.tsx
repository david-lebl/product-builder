import { ComponentSnapshot, OrderLine, type OrderLineId } from '@mpb/ordering-core'
import { LocalizedString, ManufacturingSpeed, Quantity } from '@mpb/shared'
import {
  Badge,
  dividerStyle,
  Icon,
  InputFilter,
  labelStyle,
  Palette,
  type Ref,
  ref,
  rowBetween,
  rowSm,
  rowWrap,
  run,
  sectionTitle,
  smallText,
  stackSm,
  stackXs,
} from '@mpb/ui-kit'
import { formatDimension, formatInstant, formatMoney, LineSpecFormat, speedLabel } from '@mpb/ui-shared'
import { For, type JSX, Show } from 'solid-js'
import { ForKeyed } from '../view-helpers.tsx'
import { canEditLines, isArtworkOfLine, type OrderDetailContext, productName } from './order-detail-context.ts'
import { TotalRow } from './order-sections.tsx'

type LineEditDraft = {
  lineId: OrderLineId
  runQuantity: string
  copies: string
  speed: ManufacturingSpeed
  specNote: string
}

const box: JSX.CSSProperties = { 'border-radius': '8px', border: `1px solid ${Palette.edge}` }

/** The ordered lines: full technical configuration, notes, price breakdown and inline editing. */
export function OrderLines(props: { ctx: OrderDetailContext }): JSX.Element {
  const { order, state } = props.ctx
  const draft = ref<LineEditDraft | undefined>(undefined)
  return (
    <div style={stackSm}>
      <div style={rowBetween}>
        <h2 style={{ ...sectionTitle, margin: '0' }}>{state.i18n.t('adm-od-lines-card')}</h2>
        <Badge>{order().lines.length}</Badge>
      </div>
      <div style={stackSm}>
        <ForKeyed each={order().lines} by={line => line.lineId}>
          {(line, index) => <Line ctx={props.ctx} line={line()} index={index()} draft={draft} />}
        </ForKeyed>
      </div>
    </div>
  )
}

function Line(props: {
  ctx: OrderDetailContext
  line: OrderLine
  index: number
  draft: Ref<LineEditDraft | undefined>
}): JSX.Element {
  const { state, order, lang, tr } = props.ctx
  const { i18n } = state
  const line = () => props.line
  const money = (amount: OrderLine['price']['netAmount']) => formatMoney(amount, line().price.currency, lang())
  const showBreakdown = ref(false)
  const editable = () => state.canIntake() && canEditLines(order())
  const editing = () => (props.draft()?.lineId === line().lineId ? props.draft() : undefined)

  const toggleEdit = () =>
    props.draft.set(
      editing()
        ? undefined
        : {
            lineId: line().lineId,
            runQuantity: String(line().runQuantity),
            copies: String(line().copies),
            speed: line().speed,
            specNote: line().specNote ?? '',
          },
    )

  return (
    <div
      style={{
        'flex-direction': 'column',
        gap: '10px',
        padding: '14px',
        'border-radius': '12px',
        'background-color': Palette.surfaceAlt,
        border: `1px solid ${Palette.edge}`,
      }}
    >
      <div style={{ ...rowBetween, 'flex-wrap': 'wrap' }}>
        <div style={{ ...rowSm, 'flex-wrap': 'wrap' }}>
          <span style={{ 'font-weight': '800', 'font-size': '15px', color: Palette.ink }}>
            {`#${props.index + 1} ${productName(line(), lang())}`}
          </span>
          <Badge tone="Brand">{`${line().runQuantity} pcs × ${line().copies}`}</Badge>
          <Badge tone={line().speed === 'Express' ? 'Rose' : 'Neutral'}>{speedLabel(line().speed, lang())}</Badge>
          <LineArtworkBadge ctx={props.ctx} index={props.index} />
          <span style={smallText}>{`⏱ ${formatInstant(OrderLine.estimatedDeadline(line(), order().placedAt))}`}</span>
        </div>
        <div style={rowSm}>
          <span style={{ 'font-weight': '800', 'font-size': '15px', color: Palette.ink }}>
            {money(OrderLine.lineGrossTotal(line()))}
          </span>
          <button class="mp-btn mp-btn-ghost mp-btn-sm" onClick={() => showBreakdown.update(shown => !shown)}>
            <Icon name={showBreakdown() ? 'ChevronDown' : 'ChevronRight'} size={15} />
            <span>{tr('Price Breakdown', 'Rozpis ceny')}</span>
          </button>
          <Show when={editable()}>
            <button
              class={editing() ? 'mp-btn mp-btn-primary mp-btn-sm' : 'mp-btn mp-btn-secondary mp-btn-sm'}
              onClick={toggleEdit}
            >
              {i18n.t('adm-od-line-edit')}
            </button>
          </Show>
        </div>
      </div>

      <div style={stackXs}>
        <For each={line().product.components}>{component => <Component ctx={props.ctx} component={component} />}</For>
      </div>

      {/* Ordered physical spec (orientation, bleed, binding, delivery format, …) */}
      <div class="mp-od-line-spec" style={{ ...rowWrap, gap: '6px' }}>
        <For each={LineSpecFormat.specRows(line().product.specs, lang())}>
          {([label, value]) => (
            <span
              style={{
                'font-size': '12px',
                color: Palette.ink,
                padding: '3px 8px',
                'border-radius': '6px',
                'background-color': Palette.surface,
                border: `1px solid ${Palette.edge}`,
              }}
            >
              {`${label}: ${value}`}
            </span>
          )}
        </For>
      </div>

      <Show when={line().product.summaryNotes}>{notes => <div style={smallText}>{notes()}</div>}</Show>
      <Show when={line().productionNote}>
        {note => (
          <div
            class="mp-od-customer-note"
            style={{
              'flex-direction': 'column',
              gap: '2px',
              padding: '8px 10px',
              'border-radius': '8px',
              'background-color': Palette.amberSoft,
              border: `1px solid ${Palette.amberBorder}`,
            }}
          >
            <span style={{ 'font-size': '11px', 'font-weight': '800', color: Palette.amberInk }}>
              {i18n.t('adm-od-line-customer-note')}
            </span>
            <span style={{ 'font-size': '13px', color: Palette.ink, 'white-space': 'pre-wrap' }}>{note()}</span>
          </div>
        )}
      </Show>
      <Show when={line().specNote}>
        {note => (
          <div
            style={{
              padding: '8px 10px',
              'border-radius': '8px',
              'background-color': Palette.brandSoft,
              border: `1px solid ${Palette.brandBorder}`,
              'font-size': '12px',
              color: Palette.brandDark,
            }}
          >
            {`📝 ${tr('Spec Note', 'Doplňující specifikace')}: ${note()}`}
          </div>
        )}
      </Show>

      <Show when={showBreakdown()}>
        <div
          style={{
            'flex-direction': 'column',
            gap: '6px',
            padding: '10px 12px',
            'border-radius': '10px',
            'background-color': Palette.surface,
            border: `1px solid ${Palette.edge}`,
          }}
        >
          <span style={labelStyle}>{i18n.t('adm-od-line-breakdown')}</span>
          <TotalRow
            label={tr('Per-copy Net', 'Jednotková cena za sadu (bez DPH)')}
            amount={money(line().price.netAmount)}
          />
          <TotalRow
            label={`${tr('Per-copy VAT', 'DPH za sadu')} (${line().price.taxRate}%)`}
            amount={money(line().price.taxAmount)}
          />
          <TotalRow label={tr('Copies', 'Počet sad / kopií')} amount={`× ${line().copies}`} />
          <hr style={dividerStyle} />
          <TotalRow
            label={tr('Line Net Total', 'Celkem položka bez DPH')}
            amount={money(OrderLine.lineNetTotal(line()))}
          />
          <TotalRow label={tr('Line VAT Total', 'Celkem DPH')} amount={money(OrderLine.lineTaxTotal(line()))} />
          <TotalRow
            label={tr('Line Gross Total', 'Celkem položka s DPH')}
            amount={money(OrderLine.lineGrossTotal(line()))}
            color={Palette.brand}
          />
          <span style={smallText}>
            {`Pricelist: ${line().price.pricelistId} v${line().price.pricelistVersion} · Quote: ${line().price.quoteId}`}
          </span>
        </div>
      </Show>

      <Show when={editable() && editing()}>
        {draft => <LineEditForm ctx={props.ctx} draft={draft()} onChange={props.draft.set} />}
      </Show>
    </div>
  )
}

function LineArtworkBadge(props: { ctx: OrderDetailContext; index: number }): JSX.Element {
  const { state, order, artworks, tr } = props.ctx
  const own = () => artworks().filter(a => isArtworkOfLine(a, order(), props.index))
  const approved = () => own().every(a => a.status._tag === 'OperatorApproved')
  return (
    <Show when={own().length > 0} fallback={<Badge tone="Rose">{state.i18n.t('adm-od-artwork-missing-badge')}</Badge>}>
      <Badge tone={approved() ? 'Emerald' : 'Amber'}>
        {approved()
          ? tr(`✓ Artwork Approved (${own().length})`, `✓ Data schválena (${own().length})`)
          : tr(`⚠ Artwork Review (${own().length})`, `⚠ Data ke kontrole (${own().length})`)}
      </Badge>
    </Show>
  )
}

/** Full technical specification of one physical component. */
function Component(props: { ctx: OrderDetailContext; component: ComponentSnapshot }): JSX.Element {
  const { lang, tr } = props.ctx
  const c = () => props.component
  const finishes = () => LineSpecFormat.componentFinishes(c(), lang())
  return (
    <div
      style={{
        ...box,
        'flex-direction': 'column',
        gap: '2px',
        padding: '8px 10px',
        'background-color': Palette.surface,
      }}
    >
      <div style={rowWrap}>
        <span style={{ 'font-weight': '700', 'font-size': '12px', color: Palette.ink }}>
          {`${c().key}: ${LocalizedString.text(c().materialName, lang())}`}
        </span>
        <Show when={c().printingMethodId}>{method => <Badge>{method()}</Badge>}</Show>
        <Show when={ComponentSnapshot.inkNotation(c())}>{ink => <Badge tone="Brand">{ink()}</Badge>}</Show>
      </div>
      <span style={smallText}>
        {`${tr('Finished', 'Čistý rozměr')}: ${formatDimension(c().finishedSize)} · ` +
          `${tr('Flat', 'Rozložený')}: ${formatDimension(c().flatSize)} · ` +
          `${c().sheetsUsed} ${tr('sheets', 'archů')}`}
      </span>
      <Show when={finishes().length > 0}>
        <span class="mp-od-line-finishes" style={smallText}>
          {`${tr('Finishes', 'Zušlechtění')}: ${finishes().join(' · ')}`}
        </span>
      </Show>
    </div>
  )
}

/** A positive whole number, or `undefined` (= leave as it is). */
const parseQuantity = (raw: string): Quantity | undefined => {
  const n = Number(raw.trim())
  return raw.trim() !== '' && Number.isSafeInteger(n) && n > 0 ? Quantity.unsafe(n) : undefined
}

function LineEditForm(props: {
  ctx: OrderDetailContext
  draft: LineEditDraft
  onChange: (draft: LineEditDraft | undefined) => void
}): JSX.Element {
  const { state, order, lang, tr } = props.ctx
  const { i18n } = state
  const patch = (change: Partial<LineEditDraft>) => props.onChange({ ...props.draft, ...change })

  const save = async () => {
    const { lineId, runQuantity, copies, speed } = props.draft
    const note = props.draft.specNote.trim()
    const saved = await state.editOrderLine({
      orderId: order().id,
      lineId,
      runQuantity: parseQuantity(runQuantity),
      copies: parseQuantity(copies),
      speed,
      specNote: note ? { _tag: 'Some', value: note } : { _tag: 'None' },
    })
    if (saved) props.onChange(undefined)
  }

  return (
    <div
      style={{
        'flex-direction': 'column',
        gap: '10px',
        padding: '12px',
        'border-radius': '10px',
        'background-color': Palette.surface,
        border: `1px solid ${Palette.brandBorder}`,
      }}
    >
      <span style={labelStyle}>{i18n.t('adm-od-line-edit')}</span>
      <div class="mp-field-row">
        <div class="mp-field">
          <label style={smallText}>{tr('Run Quantity (pcs)', 'Množství (ks)')}</label>
          <input
            class="mp-input"
            {...InputFilter.Digits.props}
            value={props.draft.runQuantity}
            onInput={ev => patch({ runQuantity: ev.currentTarget.value })}
          />
        </div>
        <div class="mp-field">
          <label style={smallText}>{tr('Copies', 'Počet sad (kopií)')}</label>
          <input
            class="mp-input"
            {...InputFilter.Digits.props}
            value={props.draft.copies}
            onInput={ev => patch({ copies: ev.currentTarget.value })}
          />
        </div>
        <div class="mp-field">
          <label style={smallText}>{tr('Production Speed', 'Rychlost výroby')}</label>
          <select
            class="mp-input"
            value={props.draft.speed}
            onChange={ev => patch({ speed: ev.currentTarget.value as ManufacturingSpeed })}
          >
            <For each={ManufacturingSpeed.options}>
              {speed => (
                <option value={speed} selected={speed === props.draft.speed}>
                  {speedLabel(speed, lang())}
                </option>
              )}
            </For>
          </select>
        </div>
      </div>
      <div class="mp-field">
        <label style={smallText}>{i18n.t('adm-od-line-spec-note')}</label>
        <textarea
          class="mp-input"
          style={{ 'min-height': '64px' }}
          placeholder={tr(
            'Plain-text specification override (e.g. Pantone swatch, special packaging)...',
            'Volný text pro výrobu (např. barva Pantone, speciální balení)...',
          )}
          value={props.draft.specNote}
          onInput={ev => patch({ specNote: ev.currentTarget.value })}
        />
      </div>
      <div style={rowSm}>
        <button class="mp-btn mp-btn-primary mp-btn-sm" onClick={() => run(save)}>
          {i18n.t('adm-cat-save')}
        </button>
        <button class="mp-btn mp-btn-ghost mp-btn-sm" onClick={() => props.onChange(undefined)}>
          {i18n.t('adm-cat-cancel')}
        </button>
      </div>
    </div>
  )
}
