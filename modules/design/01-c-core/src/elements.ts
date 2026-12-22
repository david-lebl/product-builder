import { type Case, Language, tagged, variant } from '@mpb/shared'
import { z } from 'zod'
import { ClipartKind } from './clipart.ts'
import { DefaultKey } from './font-catalog.ts'
import { Placement } from './geometry.ts'
import { AssetId, ElementId } from './ids.ts'
import { DesignColor, Fill, Stroke } from './paint.ts'

// ── Typography ──────────────────────────────────────────────────────────────

export const TextHAlign = z.enum(['Left', 'Center', 'Right', 'Justify'])
export type TextHAlign = z.infer<typeof TextHAlign>

export const TextVAlign = z.enum(['Top', 'Middle', 'Bottom'])
export type TextVAlign = z.infer<typeof TextVAlign>

const textStyle = z.object({
  fontKey: z.string().default(DefaultKey),
  sizePt: z.number().default(12),
  weight: z.int().default(400),
  italic: z.boolean().default(false),
  color: DesignColor.default(DesignColor.Ink),
  align: TextHAlign.default('Left'),
  verticalAlign: TextVAlign.default('Top'),
  lineHeight: z.number().default(1.25),
  letterSpacingEm: z.number().default(0),
  uppercase: z.boolean().default(false),
  underline: z.boolean().default(false),
})
export type TextStyle = z.infer<typeof textStyle>
const defaultTextStyle = textStyle.parse({})
export const TextStyle = Object.assign(textStyle, {
  make: (style: Partial<TextStyle> = {}): TextStyle => ({ ...defaultTextStyle, ...style }),
  bold: (s: TextStyle): boolean => s.weight >= 600,
})

// ── Images ──────────────────────────────────────────────────────────────────

/** `Cover` fills the frame, cropping the overflow (default for photo slots); `Contain` letter-boxes the whole image. */
export const ImageFit = z.enum(['Cover', 'Contain'])
export type ImageFit = z.infer<typeof ImageFit>

export const ImageFilter = z.enum(['Original', 'Grayscale', 'Sepia'])
export type ImageFilter = z.infer<typeof ImageFilter>

/** How the image is placed inside its frame: `zoom` ≥ 1 enlarges beyond the base fit, the focus point (0..1 on each
 * axis) selects which part of the image stays visible when cropping.
 */
const imageCrop = z.object({
  fit: ImageFit.default('Cover'),
  zoom: z.number().default(1),
  focusX: z.number().default(0.5),
  focusY: z.number().default(0.5),
})
export type ImageCrop = z.infer<typeof imageCrop>
const defaultCrop = imageCrop.parse({})
export const ImageCrop = Object.assign(imageCrop, {
  make: (crop: Partial<ImageCrop> = {}): ImageCrop => ({ ...defaultCrop, ...crop }),
})

export const ShapeKind = z.enum(['Rectangle', 'Ellipse', 'Line', 'Triangle'])
export type ShapeKind = z.infer<typeof ShapeKind>

// ── Calendar ────────────────────────────────────────────────────────────────

export const WeekStart = z.enum(['Monday', 'Sunday'])
export type WeekStart = z.infer<typeof WeekStart>

export const HolidaySet = z.enum(['NoHolidays', 'Czech'])
export type HolidaySet = z.infer<typeof HolidaySet>

/** A live month grid. Rendered from its parameters (never stored as text), so the language, week start, holidays and
 * styling can change at any time and the print renderer reproduces it exactly.
 */
const calendarSpec = z.object({
  year: z.int(),
  month: z.int(),
  language: Language.default('En'),
  weekStart: WeekStart.default('Monday'),
  holidays: HolidaySet.default('NoHolidays'),
  showHeader: z.boolean().default(true),
  showWeekdays: z.boolean().default(true),
  showWeekNumbers: z.boolean().default(false),
  showGrid: z.boolean().default(false),
  fontKey: z.string().default(DefaultKey),
  textColor: DesignColor.default(DesignColor.Ink),
  weekendColor: DesignColor.default(DesignColor.unsafe('#dc2626')),
  headerColor: DesignColor.default(DesignColor.Ink),
  mutedColor: DesignColor.default(DesignColor.unsafe('#9ca3af')),
})
export type CalendarSpec = z.infer<typeof calendarSpec>
const defaultCalendar = calendarSpec.parse({ year: 2000, month: 1 })
export const CalendarSpec = Object.assign(calendarSpec, {
  make: (year: number, month: number, rest: Partial<Omit<CalendarSpec, 'year' | 'month'>> = {}): CalendarSpec => ({
    ...defaultCalendar,
    ...rest,
    year,
    month,
  }),
})

// ── Elements ────────────────────────────────────────────────────────────────

const elementContent = tagged(
  variant('Text', { text: z.string(), style: textStyle }),
  /** A photo slot; without `asset` an empty placeholder the customer fills in. */
  variant('Image', {
    asset: AssetId.optional(),
    crop: imageCrop.default(defaultCrop),
    cornerRadiusMm: z.number().default(0),
    stroke: Stroke.optional(),
    filter: ImageFilter.default('Original'),
  }),
  variant('Shape', {
    kind: ShapeKind,
    fill: Fill,
    stroke: Stroke.optional(),
    cornerRadiusMm: z.number().default(0),
  }),
  variant('Clipart', { art: ClipartKind, color: DesignColor }),
  variant('Calendar', { spec: calendarSpec }),
)
export type ElementContent = z.infer<typeof elementContent>
export const ElementContent = Object.assign(elementContent, {
  Text: (text: string, style: TextStyle): Case<ElementContent, 'Text'> => ({ _tag: 'Text', text, style }),
  Image: (asset?: AssetId, rest: Partial<Omit<Case<ElementContent, 'Image'>, '_tag' | 'asset'>> = {}) =>
    ({
      _tag: 'Image',
      asset,
      crop: defaultCrop,
      cornerRadiusMm: 0,
      filter: 'Original',
      ...rest,
    }) satisfies ElementContent as Case<ElementContent, 'Image'>,
  Shape: (
    kind: ShapeKind,
    fill: Fill,
    rest: { stroke?: Stroke | undefined; cornerRadiusMm?: number } = {},
  ): Case<ElementContent, 'Shape'> => ({ _tag: 'Shape', kind, fill, cornerRadiusMm: 0, ...rest }),
  Clipart: (art: ClipartKind, color: DesignColor): Case<ElementContent, 'Clipart'> => ({ _tag: 'Clipart', art, color }),
  Calendar: (spec: CalendarSpec): Case<ElementContent, 'Calendar'> => ({ _tag: 'Calendar', spec }),
  kindName: (c: ElementContent) => c._tag.toLowerCase() as Lowercase<ElementContent['_tag']>,
})

const designElement = z.object({
  id: ElementId,
  frame: Placement,
  content: elementContent,
  opacity: z.number().default(1),
  locked: z.boolean().default(false),
  name: z.string().optional(),
})
export type DesignElement = z.infer<typeof designElement>
export const DesignElement = Object.assign(designElement, {
  make: (
    id: ElementId,
    frame: Placement,
    content: ElementContent,
    rest: Partial<Pick<DesignElement, 'opacity' | 'locked' | 'name'>> = {},
  ): DesignElement => ({ id, frame, content, opacity: 1, locked: false, ...rest }),
  isText: (e: DesignElement): boolean => e.content._tag === 'Text',
  isImage: (e: DesignElement): boolean => e.content._tag === 'Image',
})
