import { For, type JSX } from 'solid-js'
import { Palette } from '../theme/palette.ts'

export type BadgeTone = 'Brand' | 'Emerald' | 'Amber' | 'Rose' | 'Neutral'

const { brand, brandBorder, brandDark, brandSoft, emeraldBorder, emeraldInk, emeraldSoft } = Palette
const { amberBorder, amberInk, amberSoft, roseBorder, roseInk, roseSoft } = Palette

const colors = (bg: string, fg: string, border: string): JSX.CSSProperties => ({
  'background-color': bg,
  color: fg,
  border: `1px solid ${border}`,
})
const emerald = colors(emeraldSoft, emeraldInk, emeraldBorder)
const amber = colors(amberSoft, amberInk, amberBorder)
const rose = colors(roseSoft, roseInk, roseBorder)
const badgeColors: Record<BadgeTone, JSX.CSSProperties> = {
  Brand: colors(brandSoft, brand, brandBorder),
  Emerald: emerald,
  Amber: amber,
  Rose: rose,
  Neutral: colors(Palette.surfaceAlt, Palette.inkSecondary, Palette.edge),
}
const brandBanner = colors(brandSoft, brandDark, brandBorder)
const bannerColors: Record<BadgeTone, JSX.CSSProperties> = {
  Brand: brandBanner,
  Emerald: emerald,
  Amber: amber,
  Rose: rose,
  Neutral: brandBanner,
}

/** Tone-colored pill. */
export function Badge(props: { tone?: BadgeTone; children: JSX.Element }): JSX.Element {
  return (
    <span
      style={{
        display: 'inline-flex',
        'align-items': 'center',
        padding: '3px 9px',
        'border-radius': '999px',
        'font-size': '12px',
        'font-weight': '600',
        'line-height': '1.2',
        ...badgeColors[props.tone ?? 'Neutral'],
      }}
    >
      {props.children}
    </span>
  )
}

/** Tone-colored banner: a title and bulleted lines. */
export function AlertBanner(props: { tone: BadgeTone; title: JSX.Element; lines: readonly string[] }): JSX.Element {
  return (
    <div
      style={{
        'flex-direction': 'column',
        gap: '6px',
        padding: '12px 14px',
        'border-radius': '12px',
        'font-size': '13px',
        ...bannerColors[props.tone],
      }}
    >
      <div style={{ 'font-weight': '700' }}>{props.title}</div>
      <For each={props.lines}>{line => <div style={{ 'line-height': '1.4' }}>{`• ${line}`}</div>}</For>
    </div>
  )
}
