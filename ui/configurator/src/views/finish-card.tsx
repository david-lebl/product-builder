import type { Finish, FinishParamSchema, FinishParams, FinishSelection } from '@mpb/catalog-core'
import { FinishSide, FoilColor } from '@mpb/catalog-core'
import { type Case, type Decimal, Decimals, type Language, LocalizedString } from '@mpb/shared'
import { type AppI18n, Icon, Palette, rowBetween, run, smallText } from '@mpb/ui-kit'
import { finishSideLabel, foilColorLabel } from '@mpb/ui-shared'
import { For, type JSX, Match, Show, Switch } from 'solid-js'
import type { ConfiguratorController } from '../configurator-controller.ts'
import type { DraftComponent } from '../draft.ts'
import { DecimalInput, IntInput, Pill, pillRow } from './form-controls.tsx'

const ascending = (values: readonly number[]): number[] => values.toSorted((a, b) => a - b)
const tinyPill: JSX.CSSProperties = { padding: '3px 9px', 'font-size': '12px' }

function ParamLabel(props: { children: JSX.Element }): JSX.Element {
  return <span style={{ ...smallText, 'font-weight': '600' }}>{props.children}</span>
}

/** One finish: click to add or remove it; a selected one offers its sides and parameters. */
export function FinishCard(props: {
  ctrl: ConfiguratorController
  component: DraftComponent
  finish: Finish
  /** The highest parameter value the material and method allow (creases, pitch, length). */
  limit: Decimal | undefined
  lang: Language
}): JSX.Element {
  const selection = () => props.component.finishes.find(f => f.finishId === props.finish.id)
  const sides = () => (props.finish.sidePolicy._tag === 'Selectable' ? props.finish.sidePolicy.allowed : undefined)
  return (
    <div class={selection() ? 'mp-option-card-active' : 'mp-option-card'}>
      <div
        style={{ ...rowBetween, cursor: 'pointer' }}
        onClick={() => run(() => props.ctrl.toggleFinish(props.component.key, props.finish))}
      >
        <div style={{ 'flex-direction': 'column', gap: '2px' }}>
          <div style={{ 'font-weight': '700', 'font-size': '13px', color: Palette.ink }}>
            {LocalizedString.text(props.finish.name, props.lang)}
          </div>
          <Show when={props.finish.description}>
            {description => <div style={smallText}>{LocalizedString.text(description(), props.lang)}</div>}
          </Show>
        </div>
        <span
          style={{
            'flex-direction': 'row',
            'align-items': 'center',
            'justify-content': 'center',
            width: '24px',
            height: '24px',
            'flex-shrink': '0',
            'border-radius': '999px',
            'background-color': selection() ? Palette.brand : Palette.surfaceAlt,
            color: selection() ? 'white' : Palette.inkMuted,
            border: `1px solid ${selection() ? Palette.brand : Palette.edge}`,
            transition: 'all 140ms ease-out',
          }}
        >
          <Icon name={selection() ? 'Check' : 'Plus'} size={14} strokeWidth={2.4} />
        </span>
      </div>
      <Show when={selection()}>
        {selected => (
          <div
            style={{
              'flex-direction': 'column',
              gap: '8px',
              margin: '8px 0 0 0',
              padding: '8px 0 0 0',
              'border-top': `1px solid ${Palette.edge}`,
            }}
          >
            <Show when={sides()}>
              {allowed => (
                <div style={{ 'flex-direction': 'column', gap: '4px' }}>
                  <div style={{ ...smallText, 'font-weight': '600' }}>{props.ctrl.i18n.t('cfg-finish-side')}</div>
                  <div style={pillRow}>
                    <For each={FinishSide.options.filter(side => allowed().includes(side))}>
                      {side => (
                        <Pill
                          active={selected().requestedSide === side}
                          style={{ padding: '4px 10px', 'font-size': '12px' }}
                          onClick={() => props.ctrl.updateFinishSide(props.component.key, props.finish.id, side)}
                        >
                          {finishSideLabel(side, props.lang)}
                        </Pill>
                      )}
                    </For>
                  </div>
                </div>
              )}
            </Show>
            <FinishParamEditor
              i18n={props.ctrl.i18n}
              lang={props.lang}
              schema={props.finish.paramSchema}
              params={selected().params}
              limit={props.limit}
              onChange={params => props.ctrl.updateFinishParams(props.component.key, props.finish.id, params)}
            />
          </div>
        )}
      </Show>
    </div>
  )
}

type ParamEditorProps<S = FinishParamSchema> = {
  i18n: AppI18n<Language>
  lang: Language
  schema: S
  params: FinishSelection['params']
  limit: Decimal | undefined
  onChange: (params: FinishParams) => void
}

/** Editor of a finish's parameters, by its parameter schema. */
function FinishParamEditor(props: ParamEditorProps): JSX.Element {
  const schema = <T extends FinishParamSchema['_tag']>(tag: T) =>
    props.schema._tag === tag ? (props.schema as Case<FinishParamSchema, T>) : undefined
  return (
    <Switch>
      <Match when={schema('RoundCornersSchema')}>{s => <RoundCornersEditor {...props} schema={s()} />}</Match>
      <Match when={schema('FoilColorSchema')}>{s => <FoilColorEditor {...props} schema={s()} />}</Match>
      <Match when={schema('GrommetSpacingSchema')}>{s => <GrommetEditor {...props} schema={s()} />}</Match>
      <Match when={schema('PerforationSchema')}>{s => <PerforationEditor {...props} schema={s()} />}</Match>
      <Match when={schema('LinearLengthSchema')}>{s => <LengthEditor {...props} schema={s()} />}</Match>
      <Match when={schema('CreaseCountSchema')}>{s => <CreaseEditor {...props} schema={s()} />}</Match>
    </Switch>
  )
}

type Editor<T extends FinishParamSchema['_tag']> = ParamEditorProps<Case<FinishParamSchema, T>>

const inputRow: JSX.CSSProperties = { 'flex-direction': 'row', gap: '8px', 'align-items': 'center' }
const inputStyle = (width: string): JSX.CSSProperties => ({ width, padding: '5px 8px' })

/** `max`, or the material's lower limit. */
const capped = (max: number, limit: Decimal | undefined): number =>
  limit ? Math.min(Math.trunc(limit.toNumber()), max) : max

function RoundCornersEditor(props: Editor<'RoundCornersSchema'>): JSX.Element {
  const counts = () => ascending(props.schema.allowedCornerCounts)
  const current = () =>
    props.params?._tag === 'RoundCorners'
      ? props.params
      : { cornerCount: counts().at(-1) ?? 4, radiusMm: props.schema.minRadiusMm }
  const change = (cornerCount: number, radiusMm: number) =>
    props.onChange({ _tag: 'RoundCorners', cornerCount, radiusMm })
  return (
    <div style={{ 'flex-direction': 'column', gap: '6px' }}>
      <div style={{ ...pillRow, 'align-items': 'center' }}>
        <ParamLabel>{props.i18n.t('cfg-param-corners')}</ParamLabel>
        <For each={counts()}>
          {count => (
            <Pill
              active={count === current().cornerCount}
              style={tinyPill}
              onClick={() => change(count, current().radiusMm)}
            >
              {count}
            </Pill>
          )}
        </For>
      </div>
      <div style={inputRow}>
        <ParamLabel>{props.i18n.t('cfg-param-radius')}</ParamLabel>
        <IntInput
          style={inputStyle('84px')}
          current={current().radiusMm}
          min={props.schema.minRadiusMm}
          max={props.schema.maxRadiusMm}
          onValid={radius => change(current().cornerCount, radius)}
        />
      </div>
    </div>
  )
}

function PillChoice<A extends string | number>(props: {
  title: string
  options: readonly A[]
  current: A
  label: (option: A) => string
  onSelect: (option: A) => void
}): JSX.Element {
  return (
    <div style={{ 'flex-direction': 'column', gap: '4px' }}>
      <div style={{ ...smallText, 'font-weight': '600' }}>{props.title}</div>
      <div style={pillRow}>
        <For each={props.options}>
          {option => (
            <Pill active={option === props.current} style={tinyPill} onClick={() => props.onSelect(option)}>
              {props.label(option)}
            </Pill>
          )}
        </For>
      </div>
    </div>
  )
}

function FoilColorEditor(props: Editor<'FoilColorSchema'>): JSX.Element {
  return (
    <PillChoice
      title={props.i18n.t('cfg-param-foil-color')}
      options={FoilColor.options.filter(c => props.schema.allowedColors.includes(c))}
      current={props.params?._tag === 'FoilStamping' ? props.params.color : (props.schema.allowedColors[0] ?? 'Gold')}
      label={color => foilColorLabel(color, props.lang)}
      onSelect={color => props.onChange({ _tag: 'FoilStamping', color })}
    />
  )
}

function GrommetEditor(props: Editor<'GrommetSpacingSchema'>): JSX.Element {
  const spacings = () => ascending(props.schema.allowedSpacingsMm)
  return (
    <PillChoice
      title={props.i18n.t('cfg-param-spacing')}
      options={spacings()}
      current={props.params?._tag === 'Grommets' ? props.params.spacingMm : (spacings()[0] ?? 500)}
      label={spacing => `${spacing} mm`}
      onSelect={spacingMm => props.onChange({ _tag: 'Grommets', spacingMm })}
    />
  )
}

function PerforationEditor(props: Editor<'PerforationSchema'>): JSX.Element {
  return (
    <div style={inputRow}>
      <ParamLabel>{props.i18n.t('cfg-param-pitch')}</ParamLabel>
      <IntInput
        style={inputStyle('90px')}
        current={props.params?._tag === 'Perforation' ? props.params.pitchMm : Math.max(props.schema.minPitchMm, 50)}
        min={props.schema.minPitchMm}
        max={capped(props.schema.maxPitchMm, props.limit)}
        onValid={pitchMm => props.onChange({ _tag: 'Perforation', pitchMm })}
      />
    </div>
  )
}

function LengthEditor(props: Editor<'LinearLengthSchema'>): JSX.Element {
  const max = () => (props.limit ? Decimals.min(props.limit, props.schema.maxMeters) : props.schema.maxMeters)
  return (
    <div style={inputRow}>
      <ParamLabel>{props.i18n.t('cfg-param-length')}</ParamLabel>
      <DecimalInput
        style={inputStyle('90px')}
        current={
          props.params?._tag === 'LinearLength'
            ? props.params.lengthMeters
            : Decimals.max(props.schema.minMeters, Decimals.one)
        }
        accept={m => m.gte(props.schema.minMeters) && m.lte(max())}
        onValid={lengthMeters => props.onChange({ _tag: 'LinearLength', lengthMeters })}
      />
    </div>
  )
}

function CreaseEditor(props: Editor<'CreaseCountSchema'>): JSX.Element {
  const max = () => capped(props.schema.maxCreases, props.limit)
  return (
    <div style={inputRow}>
      <ParamLabel>{props.i18n.t('cfg-param-creases')}</ParamLabel>
      <IntInput
        style={inputStyle('84px')}
        current={props.params?._tag === 'Scoring' ? props.params.creaseCount : props.schema.minCreases}
        min={props.schema.minCreases}
        max={max()}
        onValid={creaseCount => props.onChange({ _tag: 'Scoring', creaseCount })}
      />
      <span style={smallText}>{props.i18n.t('cfg-param-max-hint', { max: max() })}</span>
    </div>
  )
}
