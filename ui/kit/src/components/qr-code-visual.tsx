import type { JSX } from 'solid-js'
import { Palette } from '../theme/palette.ts'

const MODULES = 21

const inFinderBox = (r: number, c: number, r0: number, c0: number) => r >= r0 && r < r0 + 7 && c >= c0 && c < c0 + 7
const isFinder = (r: number, c: number) =>
  inFinderBox(r, c, 0, 0) || inFinderBox(r, c, 0, MODULES - 7) || inFinderBox(r, c, MODULES - 7, 0)

function finderDark(r: number, c: number): boolean {
  const lr = r >= MODULES - 7 ? r - (MODULES - 7) : r
  const lc = c >= MODULES - 7 ? c - (MODULES - 7) : c
  return lr === 0 || lr === 6 || lc === 0 || lc === 6 || (lr >= 2 && lr <= 4 && lc >= 2 && lc <= 4)
}

function isDark(bytes: Uint8Array, r: number, c: number): boolean {
  if (isFinder(r, c)) return finderDark(r, c)
  if (r === 7 || c === 7) return false
  const index = r * MODULES + c
  const byte = bytes[index % bytes.length] ?? 0
  return (((byte * 31 + r * 17 + c * 13) ^ (index * 7)) & 0xff) % 3 !== 0
}

function markup(payload: string, size: number): string {
  const cell = size / MODULES
  const bytes = new TextEncoder().encode(payload)
  const rects = Array.from({ length: MODULES * MODULES }, (_, i) => [Math.floor(i / MODULES), i % MODULES] as const)
    .filter(([r, c]) => isDark(bytes, r, c))
    .map(
      ([r, c]) =>
        `<rect x="${c * cell}" y="${r * cell}" width="${cell + 0.3}" height="${cell + 0.3}" fill="#0F172A"></rect>`,
    )
  return `<svg width="${size}" height="${size}" viewBox="0 0 ${size} ${size}"><rect x="0" y="0" width="${size}" height="${size}" fill="white"></rect>${rects.join('')}</svg>`
}

/** Crisp deterministic QR-style visual of `payload` (e.g. an SPD 1.0 bank transfer string) as inline SVG. Decorative:
 * it is not a scannable QR code.
 */
export function QrCodeVisual(props: { payload: string; size?: number }): JSX.Element {
  return (
    <div
      style={{
        padding: '10px',
        'background-color': 'white',
        border: `1px solid ${Palette.edge}`,
        'border-radius': '12px',
        display: 'inline-flex',
      }}
      innerHTML={markup(props.payload, props.size ?? 152)}
    />
  )
}
