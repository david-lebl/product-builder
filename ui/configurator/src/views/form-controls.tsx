import { type Decimal, dec, PositiveMm } from '@mpb/shared'
import { InputFilter, Palette, run, smallText } from '@mpb/ui-kit'
import { createRenderEffect, type JSX, Show } from 'solid-js'

/** Pill-shaped choice; the selected one is highlighted. */
export function Pill(props: {
  active: boolean
  onClick: () => unknown
  style?: JSX.CSSProperties
  pressed?: boolean
  children: JSX.Element
}): JSX.Element {
  return (
    <button
      class={props.active ? 'mp-pill-active' : 'mp-pill'}
      style={props.style}
      aria-pressed={props.pressed}
      onClick={() => run(props.onClick)}
    >
      {props.children}
    </button>
  )
}

export const pillRow: JSX.CSSProperties = { 'flex-direction': 'row', 'flex-wrap': 'wrap', gap: '6px' }
export const smallPill: JSX.CSSProperties = { padding: '5px 10px', 'font-size': '12px' }

/** Marks a value none of the offered pills stands for. */
export function CustomPill(props: { show: boolean; style: JSX.CSSProperties; label: string }): JSX.Element {
  return (
    <Show when={props.show}>
      <span class="mp-pill-active" style={{ ...props.style, cursor: 'default' }}>
        {props.label}
      </span>
    </Show>
  )
}

type NumericProps<A> = {
  current: A
  onValid: (value: A) => unknown
  style?: JSX.CSSProperties
}

/** Every keystroke forming an acceptable value is applied at once; anything else waits for more typing. */
function NumericInput<A>(
  props: NumericProps<A> & {
    filter: InputFilter
    /** The acceptable value `raw` stands for. */
    parse: (raw: string) => A | undefined
    print: (value: A) => string
    equal: (a: A, b: A) => boolean
  },
): JSX.Element {
  let input!: HTMLInputElement
  const isCurrent = (value: A | undefined) => value !== undefined && props.equal(value, props.current)
  const apply = () => {
    const value = props.parse(input.value)
    if (value !== undefined && !isCurrent(value)) run(() => props.onValid(value))
  }
  return (
    <input
      ref={el => {
        input = el
        // A field already saying the same in other words ("10,50") is left as typed.
        createRenderEffect(() => {
          const text = props.print(props.current)
          if (!isCurrent(props.parse(input.value))) input.value = text
        })
      }}
      class="mp-input"
      style={props.style}
      {...props.filter.props}
      onInput={apply}
      onChange={apply}
    />
  )
}

export function IntInput(props: NumericProps<number> & { min: number; max: number }): JSX.Element {
  const parse = (raw: string) => {
    const n = /^\d+$/.test(raw.trim()) ? Number(raw) : undefined
    return n !== undefined && n >= props.min && n <= props.max ? n : undefined
  }
  return (
    <NumericInput
      {...props}
      filter={InputFilter.Digits}
      parse={parse}
      print={String}
      equal={(a, b) => a === b}
      onValid={props.onValid}
    />
  )
}

export function DecimalInput(props: NumericProps<Decimal> & { accept: (value: Decimal) => boolean }): JSX.Element {
  const parse = (raw: string) => {
    const text = raw.trim().replace(',', '.')
    const value = /^(\d+\.?\d*|\.\d+)$/.test(text) ? dec(text) : undefined
    return value && props.accept(value) ? value : undefined
  }
  return (
    <NumericInput
      {...props}
      filter={InputFilter.Decimal}
      parse={parse}
      print={String}
      equal={(a, b) => a.eq(b)}
      onValid={props.onValid}
    />
  )
}

export function SmallFieldLabel(props: { children: JSX.Element }): JSX.Element {
  return <label style={{ ...smallText, 'font-weight': '600' }}>{props.children}</label>
}

/** Labelled input of a length in millimetres. */
export function MmField(props: {
  label: string
  current: PositiveMm
  onValid: (value: PositiveMm) => unknown
}): JSX.Element {
  return (
    <div class="mp-field">
      <SmallFieldLabel>{props.label}</SmallFieldLabel>
      <DecimalInput
        current={props.current}
        accept={mm => mm.gt(0)}
        onValid={mm => props.onValid(PositiveMm.unsafe(mm))}
      />
    </div>
  )
}

/** Panel heading in small muted capitals-like type. */
export const minorHeading: JSX.CSSProperties = {
  'font-size': '12px',
  'font-weight': '700',
  color: Palette.inkMuted,
  'letter-spacing': '0.3px',
}
