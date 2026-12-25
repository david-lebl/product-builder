import {
  CalendarSpec,
  type ClipartKind,
  ElementContent as Content,
  DesignColor,
  DesignFormat,
  type ElementContent,
  Fill,
  type ShapeKind,
  TextStyle,
  Units,
} from '@mpb/design-core'
import type { Language } from '@mpb/shared'
import type { TextPreset } from '../editor-models.ts'

/** A new element: its content and preferred size in mm. */
export type NewElement = { content: ElementContent; width: number; height: number }

const shortSide = (f: DesignFormat): number => Math.min(f.trimWidthMm, f.trimHeightMm)

/** Sized relative to the page, so a heading looks like one on a business card and on a poster. */
export function textElement(preset: TextPreset, language: Language, format: DesignFormat): NewElement {
  const short = shortSide(format)
  const size = (fraction: number, min: number) => Math.max(min, Units.mmToPt(short * fraction))
  const text = (en: string, cs: string, style: Partial<TextStyle>, height: number): NewElement => ({
    content: Content.Text(language === 'Cs' ? cs : en, TextStyle.make(style)),
    width: format.trimWidthMm * 0.7,
    height: short * height,
  })
  switch (preset) {
    case 'Heading':
      return text('Heading', 'Nadpis', { fontKey: 'montserrat', sizePt: size(0.09, 10), weight: 700 }, 0.14)
    case 'Subheading':
      return text('Subheading', 'Podnadpis', { fontKey: 'montserrat', sizePt: size(0.05, 8), weight: 600 }, 0.09)
    case 'Body':
      return text('Write your text here.', 'Sem napište svůj text.', { sizePt: size(0.032, 7), lineHeight: 1.4 }, 0.12)
    case 'Script':
      return text('With love', 'S láskou', { fontKey: 'dancing', sizePt: size(0.08, 10), weight: 700 }, 0.13)
  }
}

export function shapeElement(kind: ShapeKind, format: DesignFormat): NewElement {
  const size = shortSide(format) * 0.3
  return kind === 'Line'
    ? { content: Content.Shape(kind, Fill.Solid(DesignColor.Ink)), width: size * 1.5, height: 0.6 }
    : { content: Content.Shape(kind, Fill.Solid(DesignColor.unsafe('#4f46e5'))), width: size, height: size }
}

export function clipartElement(kind: ClipartKind, format: DesignFormat): NewElement {
  const size = shortSide(format) * 0.22
  return { content: Content.Clipart(kind, DesignColor.unsafe('#f97316')), width: size, height: size }
}

export const photoSlot = (format: DesignFormat): NewElement => ({
  content: Content.Image(),
  width: format.trimWidthMm * 0.5,
  height: format.trimHeightMm * 0.35,
})

export function calendarElement(year: number, language: Language, format: DesignFormat): NewElement {
  const safe = DesignFormat.safeBox(format)
  const holidays = language === 'Cs' ? 'Czech' : 'NoHolidays'
  return {
    content: Content.Calendar(CalendarSpec.make(year, 1, { language, holidays })),
    width: safe.width,
    height: safe.height * 0.4,
  }
}
