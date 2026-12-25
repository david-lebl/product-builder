import { For, type JSX, Show } from 'solid-js'
import type { AppI18n } from '../i18n/app-i18n.ts'
import { KitLabels } from '../i18n/kit-labels.ts'
import { type Action, run } from '../reactive/run.ts'
import { Palette } from '../theme/palette.ts'
import { type ThemeController, ThemeMode } from '../theme/theme-controller.ts'
import { Icon, IconLabel, type IconName } from './icons.tsx'

/** Single-select segmented control ("multi-button"): one pill per option, the active one raised. */
export function Segmented<A>(props: {
  options: readonly { value: A; label: JSX.Element }[]
  current: A
  onSelect: (value: A) => unknown
  fullWidth?: boolean
  ariaLabel?: string
}): JSX.Element {
  return (
    <div class={props.fullWidth ? 'mp-seg mp-seg-full' : 'mp-seg'} role="group" aria-label={props.ariaLabel ?? ''}>
      <For each={props.options}>
        {option => {
          const active = () => option.value === props.current
          return (
            <button
              class={active() ? 'mp-seg-btn mp-seg-btn-active' : 'mp-seg-btn'}
              aria-pressed={active()}
              onClick={() => run(() => props.onSelect(option.value))}
            >
              {option.label}
            </button>
          )
        }}
      </For>
    </div>
  )
}

/** Language switch bound to the i18n language; `options` pairs each language with its short label. */
export function LanguageSwitch<L>(props: {
  i18n: AppI18n<L>
  options: readonly { value: L; label: string }[]
  onSelect: (language: L) => unknown
}): JSX.Element {
  return (
    <Segmented
      options={props.options.map(o => ({ value: o.value, label: <span>{o.label}</span> }))}
      current={props.i18n.language()}
      onSelect={props.onSelect}
      ariaLabel={KitLabels.of(props.i18n.locale()).language}
    />
  )
}

const themeIcon: Record<ThemeMode, IconName> = { system: 'Monitor', light: 'Sun', dark: 'Moon' }
const nextMode: Record<ThemeMode, ThemeMode> = { system: 'light', light: 'dark', dark: 'system' }

/** Icon button cycling System → Light → Dark; the glyph shows the active preference. */
export function ThemeToggle(props: {
  theme: ThemeController
  i18n: { locale(): string }
  outlined?: boolean
}): JSX.Element {
  const label = () => KitLabels.themeLabel(KitLabels.of(props.i18n.locale()), props.theme.mode())
  return (
    <button
      class={props.outlined ? 'mp-icon-btn mp-icon-btn-outline' : 'mp-icon-btn'}
      aria-label={label()}
      data-tooltip={label()}
      onClick={() => props.theme.set(nextMode[props.theme.mode()])}
    >
      <Icon name={themeIcon[props.theme.mode()]} size={18} />
    </button>
  )
}

/** Full-width three-way theme selector (used inside mobile menus). */
export function ThemeSegmented(props: { theme: ThemeController; i18n: { locale(): string } }): JSX.Element {
  const labels = () => KitLabels.of(props.i18n.locale())
  const option = (value: ThemeMode, label: () => string) => ({
    value,
    label: (
      <IconLabel icon={themeIcon[value]} size={14}>
        {label()}
      </IconLabel>
    ),
  })
  return (
    <Segmented
      options={[
        option(ThemeMode.System, () => labels().themeSystem),
        option(ThemeMode.Light, () => labels().themeLight),
        option(ThemeMode.Dark, () => labels().themeDark),
      ]}
      current={props.theme.mode()}
      onSelect={mode => props.theme.set(mode)}
      fullWidth
      ariaLabel={labels().theme}
    />
  )
}

/** Square icon-only button with an accessible label and an optional red count bubble. */
export function IconButton(props: {
  icon: IconName
  ariaLabel: string
  onClick: Action
  count?: number
  outlined?: boolean
  small?: boolean
}): JSX.Element {
  const count = () => props.count ?? 0
  const classes = () =>
    ['mp-icon-btn', props.outlined && 'mp-icon-btn-outline', props.small && 'mp-icon-btn-sm'].filter(Boolean).join(' ')
  return (
    <button class={classes()} aria-label={props.ariaLabel} onClick={() => run(props.onClick)}>
      <Icon name={props.icon} size={props.small ? 15 : 18} />
      <Show when={count() > 0}>
        <span class="mp-count-badge">{count() > 99 ? '99+' : count()}</span>
      </Show>
    </button>
  )
}

/** Up-to-two-letter initials from a display name ("Jana Nováková" → "JN"). */
export function initials(name: string): string {
  const parts = name.trim().split(/\s+/).filter(Boolean)
  const [first, last] = [parts[0], parts.at(-1)]
  if (!first || !last) return '?'
  return (parts.length === 1 ? first.slice(0, 2) : first.charAt(0) + last.charAt(0)).toUpperCase()
}

export function Avatar(props: { name: string; size?: 'sm' | 'md' | 'lg' }): JSX.Element {
  const size = () => (props.size === 'sm' || props.size === 'lg' ? ` mp-avatar-${props.size}` : '')
  return (
    <span class={`mp-avatar${size()}`} aria-hidden="true">
      {initials(props.name)}
    </span>
  )
}

/** Count pill rendered inside a primary button (e.g. "Cart 3"); nothing for 0. */
export function CountPill(props: { count: number }): JSX.Element {
  return (
    <Show when={props.count > 0}>
      <span class="mp-count-pill">{props.count}</span>
    </Show>
  )
}

/** Centered dashed empty state with a soft brand glyph. */
export function EmptyState(props: {
  icon: IconName
  title: JSX.Element
  description: JSX.Element
  action?: JSX.Element
}): JSX.Element {
  return (
    <div class="mp-empty">
      <div class="mp-empty-icon">
        <Icon name={props.icon} size={24} />
      </div>
      <h3 style={{ margin: '4px 0 0 0', 'font-size': '17px', 'font-weight': '700' }}>{props.title}</h3>
      <p
        style={{
          margin: '0',
          'font-size': '14px',
          'max-width': '420px',
          'line-height': '1.55',
          color: Palette.inkMuted,
        }}
      >
        {props.description}
      </p>
      {props.action}
    </div>
  )
}
