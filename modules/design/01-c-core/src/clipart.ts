import { absurd } from '@mpb/shared'
import { z } from 'zod'

/** Built-in vector decorations. Path data is authored in a 100×100 box and stretched to the element frame, so the
 * editor, thumbnails and the PDF renderer all draw identical vectors (no raster clip-art to license).
 */
export const ClipartKind = z.enum([
  'Heart',
  'Star',
  'Sparkle',
  'Circle',
  'Arrow',
  'Check',
  'Leaf',
  'Sun',
  'Snowflake',
  'SpeechBubble',
  'Crown',
  'Flower',
  'Badge',
  'Wave',
])
export type ClipartKind = z.infer<typeof ClipartKind>

const fmt = (v: number): string => String(Math.round(v * 100) / 100)

const polygon = (...points: [number, number][]): string =>
  `${points.map(([x, y], i) => `${i === 0 ? 'M' : 'L'}${fmt(x)} ${fmt(y)}`).join(' ')} Z`

const star = (points: number, outer: number, inner: number): string =>
  polygon(
    ...Array.from({ length: points * 2 }, (_, i): [number, number] => {
      const r = i % 2 === 0 ? outer : inner
      const angle = (Math.PI * i) / points - Math.PI / 2
      return [50 + r * Math.cos(angle), 50 + r * Math.sin(angle)]
    }),
  )

const circle = (cx: number, cy: number, r: number): string =>
  `M${fmt(cx - r)} ${fmt(cy)} A${fmt(r)} ${fmt(r)} 0 1 0 ${fmt(cx + r)} ${fmt(cy)} A${fmt(r)} ${fmt(r)} 0 1 0 ${fmt(cx - r)} ${fmt(cy)} Z`

const times = <A>(n: number, f: (i: number) => A): A[] => Array.from({ length: n }, (_, i) => f(i))

export const Clipart = {
  /** SVG path data (100×100 box, filled with the element colour). */
  path: (kind: ClipartKind): string => {
    switch (kind) {
      case 'Heart':
        return 'M50 88 C22 68 4 52 4 31 C4 16 15 6 29 6 C38 6 46 11 50 19 C54 11 62 6 71 6 C85 6 96 16 96 31 C96 52 78 68 50 88 Z'
      case 'Star':
        return star(5, 48, 20)
      case 'Sparkle':
        return star(4, 48, 10)
      case 'Circle':
        return circle(50, 50, 46)
      case 'Arrow':
        return 'M4 40 L62 40 L62 18 L96 50 L62 82 L62 60 L4 60 Z'
      case 'Check':
        return 'M8 54 L22 40 L40 58 L80 16 L94 30 L40 86 Z'
      case 'Leaf':
        return 'M10 90 C10 40 40 10 92 8 C90 60 60 90 10 90 Z M18 82 C38 62 56 44 80 20 L84 24 C60 48 42 66 22 86 Z'
      case 'Sun': {
        const at = (r: number, a: number): [number, number] => [50 + r * Math.cos(a), 50 + r * Math.sin(a)]
        const rays = times(12, i => {
          const a = (Math.PI * 2 * i) / 12
          return polygon(at(30, a - 0.12), at(48, a), at(30, a + 0.12))
        })
        return [circle(50, 50, 24), ...rays].join(' ')
      }
      case 'Snowflake': {
        const arms = times(6, i => {
          const a = (Math.PI * i) / 3
          const dx = Math.cos(a)
          const dy = Math.sin(a)
          const nx = -dy * 3
          const ny = dx * 3
          return polygon(
            [50 + nx, 50 + ny],
            [50 + dx * 46 + nx, 50 + dy * 46 + ny],
            [50 + dx * 46 - nx, 50 + dy * 46 - ny],
            [50 - nx, 50 - ny],
          )
        })
        return [...arms, circle(50, 50, 9)].join(' ')
      }
      case 'SpeechBubble':
        return 'M14 8 L86 8 C92 8 96 12 96 18 L96 62 C96 68 92 72 86 72 L40 72 L20 92 L24 72 L14 72 C8 72 4 68 4 62 L4 18 C4 12 8 8 14 8 Z'
      case 'Crown':
        return 'M6 80 L12 26 L32 52 L50 14 L68 52 L88 26 L94 80 Z M6 86 L94 86 L94 94 L6 94 Z'
      case 'Flower': {
        const petals = times(6, i => {
          const a = (Math.PI * 2 * i) / 6
          return circle(50 + 26 * Math.cos(a), 50 + 26 * Math.sin(a), 18)
        })
        return [...petals, circle(50, 50, 13)].join(' ')
      }
      case 'Badge':
        return star(16, 48, 40)
      case 'Wave':
        return 'M0 50 C12 34 25 34 37 50 C50 66 62 66 75 50 C87 34 100 34 100 34 L100 66 C88 66 87 82 75 82 C62 82 50 66 37 66 C25 66 12 82 0 66 Z'
      default:
        return absurd(kind)
    }
  },
  /** Whether the shape is drawn with the even-odd rule (cut-outs). */
  evenOdd: (kind: ClipartKind): boolean => kind === 'Leaf',
}
