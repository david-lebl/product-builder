import { DesignColor } from '@mpb/design-core'
import { type Action, Icon, type IconName, run } from '@mpb/ui-kit'
import { For, Index, type JSX, Show } from 'solid-js'

/** A number without trailing zeros (`90`, `2.5`). */
export const fmt = (v: number, decimals = 1): string => {
  const p = 10 ** decimals
  return String(Math.round(v * p) / p)
}

/** `value` when `active`, for the `x x-active` class pairs of the editor. */
export const activeClass = (base: string, active: boolean): string => (active ? `${base} ${base}-active` : base)

export function PanelSection(props: { title: string; children: JSX.Element }): JSX.Element {
  return (
    <div class="ve-section">
      <h4 class="ve-section-title">{props.title}</h4>
      {props.children}
    </div>
  )
}

export function Field(props: { caption: string; children: JSX.Element }): JSX.Element {
  return (
    <label class="ve-field">
      <span class="ve-field-label">{props.caption}</span>
      {props.children}
    </label>
  )
}

/** Numeric input that commits on change (blur / Enter); text that is no number in range is ignored. */
export function NumberInput(props: {
  current: number
  onCommit: (value: number) => unknown
  step?: number
  min?: number
  max?: number
  decimals?: number
}): JSX.Element {
  const min = () => props.min ?? -10000
  const max = () => props.max ?? 10000
  const text = () => fmt(props.current, props.decimals)
  return (
    <input
      type="number"
      class="mp-input ve-num"
      step={props.step ?? 0.5}
      min={min()}
      max={max()}
      value={text()}
      onChange={e => {
        const input = e.currentTarget
        const raw = input.value.trim().replace(',', '.')
        const value = Number(raw)
        if (raw === '' || !(value >= min() && value <= max())) return
        run(() => props.onCommit(value))
        // The committed value may print the same as before (rounding), which re-renders nothing.
        input.value = text()
      }}
    />
  )
}

/** Range input that commits when released. */
export function Slider(props: {
  current: number
  min: number
  max: number
  step: number
  onSlide: (value: number) => unknown
}): JSX.Element {
  return (
    <input
      type="range"
      class="ve-range"
      min={props.min}
      max={props.max}
      step={props.step}
      value={props.current}
      onChange={e => {
        const value = Number(e.currentTarget.value)
        if (Number.isFinite(value)) run(() => props.onSlide(value))
      }}
    />
  )
}

/** Slider followed by its current value. */
export function ValueSlider(props: {
  current: number
  min: number
  max: number
  step: number
  label: string
  onSlide: (value: number) => unknown
}): JSX.Element {
  return (
    <div class="ve-row ve-row-tight">
      <Slider current={props.current} min={props.min} max={props.max} step={props.step} onSlide={props.onSlide} />
      <span class="ve-range-val">{props.label}</span>
    </div>
  )
}

export function IconToggle(props: { icon: IconName; label: string; active: boolean; onClick: Action }): JSX.Element {
  return (
    <button
      class={activeClass('ve-tool', props.active)}
      aria-label={props.label}
      aria-pressed={props.active}
      data-tooltip={props.label}
      onClick={() => run(props.onClick)}
    >
      <Icon name={props.icon} size={16} />
    </button>
  )
}

export function TextToggle(props: {
  text: string
  label: string
  active: boolean
  onClick: Action
  class?: string
}): JSX.Element {
  return (
    <button
      class={[activeClass('ve-tool', props.active), props.class].filter(Boolean).join(' ')}
      aria-label={props.label}
      aria-pressed={props.active}
      data-tooltip={props.label}
      onClick={() => run(props.onClick)}
    >
      {props.text}
    </button>
  )
}

export function ToolButton(props: { icon: IconName; label: string; onClick: Action; disabled?: boolean }): JSX.Element {
  return (
    <button
      class="ve-tool"
      aria-label={props.label}
      data-tooltip={props.label}
      disabled={props.disabled ?? false}
      onClick={() => run(props.onClick)}
    >
      <Icon name={props.icon} size={16} />
    </button>
  )
}

/** One option of a `ve-seg` segmented control. */
export function SegButton(props: { label: string; active: boolean; onClick: Action; disabled?: boolean }): JSX.Element {
  return (
    <button
      class={activeClass('ve-seg-btn', props.active)}
      disabled={props.disabled ?? false}
      onClick={() => run(props.onClick)}
    >
      {props.label}
    </button>
  )
}

const swatches = [
  '#ffffff',
  '#f5efe6',
  '#e5e7eb',
  '#9ca3af',
  '#1f2937',
  '#000000',
  '#dc2626',
  '#f97316',
  '#eab308',
  '#16a34a',
  '#0d9488',
  '#0284c7',
  '#4f46e5',
  '#7c3aed',
  '#db2777',
  '#1e1b4b',
  '#166534',
  '#7f1d1d',
].map(DesignColor.unsafe)

/** Colour picker: swatch grid + native colour input. */
export function ColorPicker(props: {
  current: DesignColor | undefined
  onPick: (color: DesignColor) => unknown
}): JSX.Element {
  return (
    <div class="ve-colors">
      <div class="ve-swatches">
        <For each={swatches}>
          {color => (
            <button
              class={activeClass('ve-swatch', props.current === color)}
              aria-label={color}
              style={{ 'background-color': color }}
              onClick={() => run(() => props.onPick(color))}
            />
          )}
        </For>
      </div>
      <input
        type="color"
        class="ve-color-input"
        value={props.current ?? '#000000'}
        onChange={e => {
          const color = DesignColor.of(e.currentTarget.value)
          if (color.ok) run(() => props.onPick(color.value))
        }}
      />
    </div>
  )
}

export function SelectBox<A>(props: {
  options: readonly (readonly [value: A, label: string])[]
  current: A
  onSelect: (value: A) => unknown
}): JSX.Element {
  const selected = () =>
    Math.max(
      0,
      props.options.findIndex(([value]) => value === props.current),
    )
  return (
    <select
      class="mp-input ve-select"
      onChange={e => {
        const select = e.currentTarget
        const option = props.options[Number(select.value)]
        if (option) run(() => props.onSelect(option[0]))
        // A refused choice (locked element, placeholder option) falls back to the current value.
        select.value = String(selected())
      }}
    >
      <Index each={props.options}>
        {(option, i) => (
          <option value={String(i)} selected={i === selected()}>
            {option()[1]}
          </option>
        )}
      </Index>
    </select>
  )
}

/** Live SVG render of a page (thumbnails, template cards, review). */
export function PageArt(props: { svg: string; class?: string }): JSX.Element {
  return <div class={props.class ? `ve-art ${props.class}` : 've-art'} innerHTML={props.svg} />
}

/** Secondary action button of the panels: an optional icon and a label. */
export function PanelButton(props: {
  label: string
  onClick: Action
  icon?: IconName
  iconSize?: number
  class?: string
  pressed?: boolean
}): JSX.Element {
  return (
    <button
      class={props.class ?? 'mp-btn mp-btn-secondary mp-btn-sm'}
      aria-pressed={props.pressed}
      onClick={() => run(props.onClick)}
    >
      <Show when={props.icon} fallback={props.label}>
        {icon => (
          <>
            <Icon name={icon()} size={props.iconSize ?? 14} />
            <span>{props.label}</span>
          </>
        )}
      </Show>
    </button>
  )
}
