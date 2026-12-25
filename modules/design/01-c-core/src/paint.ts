import { type Brand, err, ok, stringType, tagged, variant } from '@mpb/shared'
import { z } from 'zod'

/** An sRGB colour stored as lowercase `#rrggbb`. Print conversion to CMYK happens in the PDF pipeline (ICC profile of
 * the selected press), never in the editor.
 */
export type DesignColor = Brand<string, 'DesignColor'>
const color = stringType<DesignColor>(raw => {
  const v = raw.trim().toLowerCase()
  const expanded = v.length === 4 && v.startsWith('#') ? `#${[...v.slice(1)].map(c => c + c).join('')}` : v
  return /^#[0-9a-f]{6}$/.test(expanded) ? ok(expanded) : err(`Invalid colour '${raw}' (expected #rrggbb)`)
})
const colorOf = (raw: string): DesignColor => {
  const r = color.of(raw)
  return r.ok ? r.value : (raw as DesignColor)
}
const channel = (c: DesignColor, at: number): number => Number.parseInt(c.slice(at, at + 2), 16)

export const DesignColor = Object.assign(color, {
  /** Trusted input: normalised when it parses, kept as is otherwise. */
  unsafe: colorOf,
  fromRgb: (r: number, g: number, b: number): DesignColor =>
    `#${[r, g, b]
      .map(v =>
        Math.max(0, Math.min(255, Math.trunc(v)))
          .toString(16)
          .padStart(2, '0'),
      )
      .join('')}` as DesignColor,
  Black: colorOf('#000000'),
  White: colorOf('#ffffff'),
  Ink: colorOf('#1f2937'),
  red: (c: DesignColor): number => channel(c, 1),
  green: (c: DesignColor): number => channel(c, 3),
  blue: (c: DesignColor): number => channel(c, 5),
  /** Relative luminance (0 = black, 1 = white) — used to pick legible guide / placeholder colours. */
  luminance: (c: DesignColor): number => {
    const linear = (v: number) => {
      const s = v / 255
      return s <= 0.03928 ? s / 12.92 : ((s + 0.055) / 1.055) ** 2.4
    }
    return 0.2126 * linear(channel(c, 1)) + 0.7152 * linear(channel(c, 3)) + 0.0722 * linear(channel(c, 5))
  },
})

const fill = tagged(
  variant('NoFill'),
  variant('Solid', { color: DesignColor }),
  /** Two-stop linear gradient; `angleDeg` 0 = left→right, 90 = top→bottom. */
  variant('Gradient', { from: DesignColor, to: DesignColor, angleDeg: z.number() }),
)
export type Fill = z.infer<typeof fill>
export const Fill = Object.assign(fill, {
  NoFill: { _tag: 'NoFill' } as Fill,
  Solid: (color: DesignColor): Fill => ({ _tag: 'Solid', color }),
  Gradient: (from: DesignColor, to: DesignColor, angleDeg: number): Fill => ({ _tag: 'Gradient', from, to, angleDeg }),
})

export const StrokeDash = z.enum(['Solid', 'Dashed', 'Dotted'])
export type StrokeDash = z.infer<typeof StrokeDash>

const stroke = z.object({ color: DesignColor, widthMm: z.number(), dash: StrokeDash.default('Solid') })
export type Stroke = z.infer<typeof stroke>
export const Stroke = Object.assign(stroke, {
  make: (color: DesignColor, widthMm: number, dash: StrokeDash = 'Solid'): Stroke => ({ color, widthMm, dash }),
})
