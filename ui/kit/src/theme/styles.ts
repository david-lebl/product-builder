import type { JSX } from 'solid-js'
import { Palette } from './palette.ts'

/** Layout & typography fragments for `style`: `style={{ ...rowSm, 'min-width': '0' }}`.
 *
 * Every `div` / `section` / `header` / `p` / … is a flex column and every `span` / `button` / `a` a centered flex row
 * (`KitTheme.baseCss`), so these only set the direction, gaps and alignment.
 */
type Style = JSX.CSSProperties

const column = (gap: string): Style => ({ 'flex-direction': 'column', gap })
const row = (gap: string): Style => ({ 'flex-direction': 'row', gap, 'align-items': 'center' })

export const stackXs = column('4px')
export const stackSm = column('8px')
export const stackMd = column('16px')
export const stackLg = column('24px')
export const rowXs = row('6px')
export const rowSm = row('8px')
export const rowMd = row('12px')
export const rowWrap: Style = { ...row('8px'), 'flex-wrap': 'wrap' }
export const rowBetween: Style = { ...row('12px'), 'justify-content': 'space-between' }

export const labelStyle: Style = { 'font-size': '13px', 'font-weight': '600', color: Palette.inkSecondary }
export const mutedText: Style = { 'font-size': '13px', color: Palette.inkMuted, 'line-height': '1.5' }
export const smallText: Style = { 'font-size': '12px', color: Palette.inkMuted, 'line-height': '1.4' }
export const sectionTitle: Style = {
  'font-size': '18px',
  'font-weight': '700',
  color: Palette.ink,
  'letter-spacing': '-0.2px',
}
export const dividerStyle: Style = { height: '1px', width: '100%', 'background-color': Palette.edge, border: '0' }

/** CLASS (not a style) hiding content visually while keeping it in the accessibility tree: `class={visuallyHidden}`. */
export const visuallyHidden = 'mp-visually-hidden'
