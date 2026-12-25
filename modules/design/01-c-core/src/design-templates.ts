import { type Language, LocalizedString } from '@mpb/shared'
import type { ClipartKind } from './clipart.ts'
import * as DesignPresets from './design-presets.ts'
import { DesignDocument, DesignPage, type DesignProductKind, PageRole, type ProductBinding } from './document.ts'
import { CalendarSpec, DesignElement, ElementContent, TextStyle } from './elements.ts'
import { BorderFill, CutShape, CutSpec, type DesignFormat, PagePolicy } from './format.ts'
import { Placement, Units } from './geometry.ts'
import { ElementId, PageId } from './ids.ts'
import { type PageLayout, PageLayouts } from './page-layouts.ts'
import { DesignColor, Fill, Stroke } from './paint.ts'

/** Inputs a template needs. `format` / `pageCount` come from the storefront configuration when the editor is opened for
 * a configured product; otherwise the product kind's default preset is used.
 */
export type TemplateContext = {
  language: Language
  year: number
  /** Default January. */
  startMonth?: number
  format?: DesignFormat | undefined
  pageCount?: number | undefined
  product?: ProductBinding | undefined
}

export type DesignTemplate = {
  key: string
  kind: DesignProductKind
  name: LocalizedString
  description: LocalizedString
  accent: DesignColor
  build: (ctx: TemplateContext) => DesignDocument
}

const hex = DesignColor.unsafe
const Indigo = hex('#4f46e5')
const DeepBlue = hex('#1e1b4b')
const Coral = hex('#f97316')
const Gold = hex('#f59e0b')
const Forest = hex('#166534')
const Sand = hex('#f5efe6')
const Muted = hex('#6b7280')
const Pink = hex('#db2777')
const { Ink, White } = DesignColor
const { Solid, Gradient, NoFill } = Fill
const at = Placement.make

/** What every template draws with: the page geometry (mm), the language and proportional font sizes. */
function canvas(ctx: TemplateContext, kind: DesignProductKind, format?: DesignFormat) {
  const f = format ?? formatOf(ctx, kind)
  return {
    w: f.trimWidthMm,
    h: f.trimHeightMm,
    b: f.bleedMm,
    m: f.safeMarginMm,
    /** Height of the binding strip at the top. */
    topPad: f.binding?.depthMm ?? 0,
    tr: (en: string, cs: string) => (ctx.language === 'Cs' ? cs : en),
    /** Font size (pt, half-point steps) as a fraction of the page's short side: templates stay proportional. */
    size: (fraction: number) =>
      Math.max(5, Math.round(Units.mmToPt(Math.min(f.trimWidthMm, f.trimHeightMm) * fraction) * 2) / 2),
    doc: (...pages: DesignPage[]): DesignDocument => ({
      formatVersion: DesignDocument.CurrentFormatVersion,
      product: ctx.product ?? { kind },
      format: f,
      pagePolicy: DesignPresets.pagePolicy(kind),
      pages,
      assets: [],
    }),
  }
}

const formatOf = (ctx: TemplateContext, kind: DesignProductKind): DesignFormat =>
  ctx.format ?? DesignPresets.format(kind)

/** Element constructors numbering their ids `prefix-1`, `prefix-2`, … (deterministic → reproducible templates). */
function elements(prefix: string) {
  let n = 0
  const add = (frame: Placement, content: ElementContent, opacity = 1) =>
    DesignElement.make(ElementId.unsafe(`${prefix}-${++n}`), frame, content, { opacity })
  return {
    add,
    text: (frame: Placement, value: string, style: Partial<TextStyle>) =>
      add(frame, ElementContent.Text(value, TextStyle.make(style))),
    photo: (frame: Placement) => add(frame, ElementContent.Image()),
    box: (frame: Placement, fill: Fill, { opacity = 1, radius = 0 } = {}) =>
      add(frame, ElementContent.Shape('Rectangle', fill, { cornerRadiusMm: radius }), opacity),
    art: (frame: Placement, kind: ClipartKind, color: DesignColor, opacity = 1) =>
      add(frame, ElementContent.Clipart(kind, color), opacity),
  }
}

const page = (n: number, role: PageRole, background: Fill, els: DesignElement[] = []): DesignPage =>
  DesignPage.make(PageId.unsafe(`page-${n}`), role, background, els)

const centered = { align: 'Center', verticalAlign: 'Middle' } as const

// ── Business cards ──────────────────────────────────────────────────────────

function businessCardClassic(ctx: TemplateContext): DesignDocument {
  const { w, h, b, m, tr, size, doc } = canvas(ctx, 'BusinessCard')
  const front = elements('front')
  const back = elements('back')
  return doc(
    page(1, PageRole.Front, Solid(White), [
      front.box(at(0 - b, 0 - b, b + w * 0.06, h + 2 * b), Solid(Indigo)),
      front.text(at(w * 0.14, h * 0.3, w * 0.8, h * 0.2), tr('Jane Cooper', 'Jana Nováková'), {
        fontKey: 'montserrat',
        sizePt: size(0.13),
        weight: 700,
      }),
      front.text(at(w * 0.14, h * 0.51, w * 0.8, h * 0.13), tr('Creative Director', 'Kreativní ředitelka'), {
        fontKey: 'montserrat',
        sizePt: size(0.075),
        weight: 500,
        color: Indigo,
        letterSpacingEm: 0.04,
        uppercase: true,
      }),
      front.box(at(w * 0.14, h * 0.7, w * 0.18, 0.8), Solid(Indigo)),
    ]),
    page(2, PageRole.Back, Solid(Sand), [
      back.text(
        at(m + 2, h * 0.22, w - 2 * m - 4, h * 0.56),
        '+420 777 123 456\nhello@studio.example\nwww.studio.example',
        { sizePt: size(0.072), lineHeight: 1.6, verticalAlign: 'Middle' },
      ),
      back.art(at(w - m - h * 0.22, h * 0.39, h * 0.22, h * 0.22), 'Sparkle', Indigo),
    ]),
  )
}

function businessCardBold(ctx: TemplateContext): DesignDocument {
  const { w, h, b, m, tr, size, doc } = canvas(ctx, 'BusinessCard')
  const front = elements('front')
  const back = elements('back')
  return doc(
    page(1, PageRole.Front, Gradient(DeepBlue, Indigo, 35), [
      front.art(at(w * 0.62, -h * 0.25, h * 0.95, h * 0.95), 'Circle', White, 0.08),
      front.text(at(m + 1, h * 0.34, w * 0.78, h * 0.22), tr('NORTHWIND', 'SEVERKA'), {
        fontKey: 'bebas',
        sizePt: size(0.2),
        color: White,
        letterSpacingEm: 0.08,
      }),
      front.text(
        at(m + 1, h * 0.58, w * 0.78, h * 0.12),
        tr('Coffee roasters since 2009', 'Pražírna kávy od roku 2009'),
        { sizePt: size(0.07), color: hex('#c7d2fe') },
      ),
    ]),
    page(2, PageRole.Back, Solid(White), [
      back.box(at(0 - b, h * 0.82, w + 2 * b, h * 0.18 + b), Solid(Indigo)),
      back.text(at(m + 1, m + 1, w * 0.8, h * 0.2), tr('Martin Black', 'Martin Černý'), {
        fontKey: 'montserrat',
        sizePt: size(0.1),
        weight: 700,
        color: DeepBlue,
      }),
      back.text(
        at(m + 1, h * 0.36, w * 0.8, h * 0.4),
        '+420 602 987 654\nmartin@northwind.example\nKarlova 12, Praha',
        { sizePt: size(0.068), lineHeight: 1.5 },
      ),
    ]),
  )
}

function businessCardPhoto(ctx: TemplateContext): DesignDocument {
  const { w, h, b, m, tr, size, doc } = canvas(ctx, 'BusinessCard')
  const front = elements('front')
  const back = elements('back')
  return doc(
    page(1, PageRole.Front, Solid(White), [
      front.photo(at(0 - b, 0 - b, w * 0.45 + b, h + 2 * b)),
      front.text(at(w * 0.5, h * 0.3, w * 0.5 - m, h * 0.2), tr('Eva Green', 'Eva Zelená'), {
        fontKey: 'playfair',
        sizePt: size(0.12),
        weight: 700,
      }),
      front.text(
        at(w * 0.5, h * 0.52, w * 0.5 - m, h * 0.3),
        tr('Photographer\n+420 731 000 111', 'Fotografka\n+420 731 000 111'),
        { sizePt: size(0.065), color: Muted, lineHeight: 1.45 },
      ),
    ]),
    page(2, PageRole.Back, Solid(Ink), [
      back.text(at(m, h * 0.4, w - 2 * m, h * 0.2), 'evagreen.example', {
        fontKey: 'playfair',
        sizePt: size(0.09),
        italic: true,
        color: White,
        ...centered,
      }),
    ]),
  )
}

// ── Flyers & posters (one set of layouts, they only differ in size) ─────────

const isSheet = (kind: DesignProductKind): boolean => kind === 'Poster' || kind === 'Flyer'
const sheetKind = (ctx: TemplateContext, fallback: DesignProductKind): DesignProductKind =>
  ctx.product && isSheet(ctx.product.kind) ? ctx.product.kind : fallback

function flyerEvent(ctx: TemplateContext): DesignDocument {
  const { w, h, b, m, tr, size, doc } = canvas(ctx, sheetKind(ctx, 'Flyer'))
  const el = elements('p1')
  return doc(
    page(1, PageRole.Single, Solid(White), [
      el.photo(at(0 - b, 0 - b, w + 2 * b, h * 0.55 + b)),
      el.box(at(m, h * 0.5, w * 0.42, h * 0.06), Solid(Coral), { radius: 1.5 }),
      el.text(at(m, h * 0.5, w * 0.42, h * 0.06), tr('SAT 14 JUNE · 7 PM', 'SO 14. ČERVNA · 19:00'), {
        fontKey: 'montserrat',
        sizePt: size(0.03),
        weight: 700,
        color: White,
        ...centered,
      }),
      el.text(at(m, h * 0.59, w - 2 * m, h * 0.17), tr('Summer Night Concert', 'Letní noční koncert'), {
        fontKey: 'oswald',
        sizePt: size(0.085),
        weight: 700,
        lineHeight: 1.05,
        uppercase: true,
      }),
      el.text(
        at(m, h * 0.77, w - 2 * m, h * 0.12),
        tr(
          'Live music, food trucks and fireworks at the riverside park. Free entry.',
          'Živá hudba, food trucky a ohňostroj v parku u řeky. Vstup zdarma.',
        ),
        { sizePt: size(0.03), color: Muted, lineHeight: 1.45 },
      ),
      el.box(at(0 - b, h * 0.93, w + 2 * b, h * 0.07 + b), Solid(Ink)),
      el.text(at(m, h * 0.93, w - 2 * m, h * 0.07), 'www.riverside-events.example', {
        sizePt: size(0.026),
        color: White,
        verticalAlign: 'Middle',
      }),
    ]),
  )
}

function posterTypographic(ctx: TemplateContext): DesignDocument {
  const { w, h, m, tr, size, doc } = canvas(ctx, sheetKind(ctx, 'Poster'))
  const el = elements('p1')
  const badge = at(w - m - w * 0.16, h - m - w * 0.16, w * 0.16, w * 0.16)
  return doc(
    page(1, PageRole.Single, Gradient(Coral, Pink, 120), [
      el.art(at(w * 0.55, h * 0.06, w * 0.5, w * 0.5), 'Sun', White, 0.18),
      el.text(at(m, h * 0.3, w - 2 * m, h * 0.36), tr('Big\nSummer\nSale', 'Velký\nletní\nvýprodej'), {
        fontKey: 'bebas',
        sizePt: size(0.2),
        color: White,
        lineHeight: 0.92,
      }),
      el.text(
        at(m, h * 0.7, w * 0.7, h * 0.08),
        tr('Up to 50 % off everything in store', 'Slevy až 50 % na vše v obchodě'),
        { fontKey: 'montserrat', sizePt: size(0.04), weight: 600, color: White },
      ),
      el.art(badge, 'Badge', White),
      el.text(badge, '-50%', { fontKey: 'bebas', sizePt: size(0.05), color: Pink, ...centered }),
    ]),
  )
}

function posterPhoto(ctx: TemplateContext): DesignDocument {
  const { w, h, b, m, tr, size, doc } = canvas(ctx, sheetKind(ctx, 'Poster'))
  const el = elements('p1')
  return doc(
    page(1, PageRole.Single, Solid(Ink), [
      el.photo(at(0 - b, 0 - b, w + 2 * b, h + 2 * b)),
      el.box(at(0 - b, h * 0.68, w + 2 * b, h * 0.32 + b), Gradient(hex('#111827'), DesignColor.Black, 90), {
        opacity: 0.72,
      }),
      el.text(at(m, h * 0.72, w - 2 * m, h * 0.12), tr('Mountains are calling', 'Hory volají'), {
        fontKey: 'playfair',
        sizePt: size(0.075),
        weight: 700,
        color: White,
      }),
      el.text(
        at(m, h * 0.85, w - 2 * m, h * 0.08),
        tr('Photo exhibition · Gallery North · May 2–30', 'Výstava fotografií · Galerie Sever · 2.–30. května'),
        { sizePt: size(0.03), color: hex('#e5e7eb'), letterSpacingEm: 0.02 },
      ),
    ]),
  )
}

// ── Postcards ───────────────────────────────────────────────────────────────

function postcardPhoto(ctx: TemplateContext): DesignDocument {
  const { w, h, b, m, tr, size, doc } = canvas(ctx, 'Postcard')
  const front = elements('front')
  const back = elements('back')
  const addressLine = (y: number) => back.box(at(w * 0.56, y, w * 0.44 - m, 0.35), Solid(hex('#9ca3af')))
  return doc(
    page(1, PageRole.Front, Solid(White), [
      front.photo(at(0 - b, 0 - b, w + 2 * b, h + 2 * b)),
      front.text(at(m, h - m - h * 0.16, w - 2 * m, h * 0.16), tr('Greetings from Prague', 'Pozdrav z Prahy'), {
        fontKey: 'dancing',
        sizePt: size(0.12),
        weight: 700,
        color: White,
      }),
    ]),
    page(2, PageRole.Back, Solid(White), [
      back.text(
        at(m, m, w * 0.48 - m, h - 2 * m),
        tr('Dear friends,\nwrite your message here…', 'Milí přátelé,\nsem napište svůj vzkaz…'),
        { fontKey: 'caveat', sizePt: size(0.075), lineHeight: 1.35 },
      ),
      back.box(at(w * 0.52, m, 0.35, h - 2 * m), Solid(hex('#d1d5db'))),
      back.add(
        at(w - m - h * 0.22, m, h * 0.18, h * 0.22),
        ElementContent.Shape('Rectangle', NoFill, { stroke: Stroke.make(hex('#9ca3af'), 0.35, 'Dashed') }),
      ),
      addressLine(h * 0.5),
      addressLine(h * 0.62),
      addressLine(h * 0.74),
    ]),
  )
}

// ── Calendars ───────────────────────────────────────────────────────────────

/** Pages 2–13: one per month from the context's start; `build` gets the element constructors and the month grid. */
const monthPages = (
  ctx: TemplateContext,
  background: Fill,
  look: { accent: DesignColor; showGrid: boolean },
  build: (el: ReturnType<typeof elements>, calendar: ElementContent) => DesignElement[],
): DesignPage[] =>
  Array.from({ length: 12 }, (_, i) => {
    const total = (ctx.startMonth ?? 1) - 1 + i
    const month = (total % 12) + 1
    const spec = CalendarSpec.make(ctx.year + Math.floor(total / 12), month, {
      language: ctx.language,
      holidays: ctx.language === 'Cs' ? 'Czech' : 'NoHolidays',
      showGrid: look.showGrid,
      fontKey: 'montserrat',
      headerColor: look.accent,
    })
    return page(i + 2, PageRole.Month(month), background, build(elements(`m${i + 1}`), ElementContent.Calendar(spec)))
  })

function wallCalendarPhoto(ctx: TemplateContext): DesignDocument {
  const { w, h, b, m, tr, size, doc } = canvas(ctx, 'WallCalendar')
  const cover = elements('cover')
  return doc(
    page(1, PageRole.Cover, Solid(Ink), [
      cover.photo(at(0 - b, 0 - b, w + 2 * b, h + 2 * b)),
      cover.box(at(0 - b, h * 0.74, w + 2 * b, h * 0.26 + b), Solid(Ink), { opacity: 0.55 }),
      cover.text(at(m, h * 0.77, w - 2 * m, h * 0.12), String(ctx.year), {
        fontKey: 'bebas',
        sizePt: size(0.2),
        color: White,
      }),
      cover.text(at(m, h * 0.9, w - 2 * m, h * 0.05), tr('Our year in pictures', 'Náš rok ve fotkách'), {
        fontKey: 'montserrat',
        sizePt: size(0.04),
        weight: 500,
        color: White,
      }),
    ]),
    ...monthPages(ctx, Solid(White), { accent: Indigo, showGrid: false }, (el, calendar) => [
      el.photo(at(0 - b, 0 - b, w + 2 * b, h * 0.58 + b)),
      el.add(at(m + 2, h * 0.62, w - 2 * m - 4, h * 0.34), calendar),
    ]),
  )
}

function wallCalendarMinimal(ctx: TemplateContext): DesignDocument {
  const { w, h, m, topPad, tr, size, doc } = canvas(ctx, 'WallCalendar')
  const cover = elements('cover')
  return doc(
    page(1, PageRole.Cover, Solid(Sand), [
      cover.photo(at(m, topPad + m, w - 2 * m, h * 0.62)),
      cover.text(at(m, h * 0.74, w - 2 * m, h * 0.1), String(ctx.year), {
        fontKey: 'playfair',
        sizePt: size(0.12),
        weight: 700,
        color: Forest,
        align: 'Center',
      }),
      cover.text(at(m, h * 0.85, w - 2 * m, h * 0.05), tr('Family calendar', 'Rodinný kalendář'), {
        fontKey: 'montserrat',
        sizePt: size(0.035),
        color: Muted,
        align: 'Center',
        letterSpacingEm: 0.1,
        uppercase: true,
      }),
    ]),
    ...monthPages(ctx, Solid(Sand), { accent: Forest, showGrid: true }, (el, calendar) => [
      el.photo(at(m, topPad + m, w - 2 * m, h * 0.5)),
      el.add(at(m + 2, h * 0.6, w - 2 * m - 4, h * 0.36), calendar),
    ]),
  )
}

function deskCalendar(ctx: TemplateContext): DesignDocument {
  const { w, h, b, m, topPad, tr, size, doc } = canvas(ctx, 'DeskCalendar')
  const cover = elements('cover')
  return doc(
    page(1, PageRole.Cover, Solid(White), [
      cover.photo(at(0 - b, 0 - b, w * 0.6 + b, h + 2 * b)),
      cover.text(at(w * 0.64, h * 0.38, w * 0.36 - m, h * 0.2), String(ctx.year), {
        fontKey: 'bebas',
        sizePt: size(0.2),
        color: Coral,
      }),
      cover.text(at(w * 0.64, h * 0.6, w * 0.36 - m, h * 0.12), tr('Desk calendar', 'Stolní kalendář'), {
        fontKey: 'montserrat',
        sizePt: size(0.05),
        weight: 600,
      }),
    ]),
    ...monthPages(ctx, Solid(White), { accent: Coral, showGrid: false }, (el, calendar) => [
      el.photo(at(0 - b, 0 - b, w * 0.5 + b, h + 2 * b)),
      el.add(at(w * 0.54, topPad + m, w * 0.46 - m, h - topPad - 2 * m), calendar),
    ]),
  )
}

// ── Photo book ──────────────────────────────────────────────────────────────

const bookLayouts: readonly PageLayout[] = ['FullBleed', 'TwoColumns', 'Grid4', 'PhotoWithCaption', 'Framed', 'TwoRows']

function photoBook(ctx: TemplateContext): DesignDocument {
  const { w, h, m, tr, size, doc } = canvas(ctx, 'PhotoBook')
  const policy = DesignPresets.pagePolicy('PhotoBook')
  const count =
    ctx.pageCount !== undefined && PagePolicy.allows(policy, ctx.pageCount) ? ctx.pageCount : policy.minPages
  const cover = elements('cover')
  let book = doc(
    page(1, PageRole.Cover, Solid(Sand), [
      cover.photo(at(m, m, w - 2 * m, h * 0.68)),
      cover.text(at(m, h * 0.76, w - 2 * m, h * 0.1), tr('Our Summer', 'Naše léto'), {
        fontKey: 'playfair',
        sizePt: size(0.075),
        weight: 700,
        align: 'Center',
      }),
      cover.text(at(m, h * 0.87, w - 2 * m, h * 0.05), String(ctx.year), {
        fontKey: 'montserrat',
        sizePt: size(0.035),
        color: Muted,
        align: 'Center',
        letterSpacingEm: 0.2,
      }),
    ]),
  )
  for (let n = 2; n <= count; n++) {
    const inner = page(n, PageRole.Inner, Solid(White))
    const layout = bookLayouts[(n - 2) % bookLayouts.length]!
    book = PageLayouts.apply({ ...book, pages: [...book.pages, inner] }, inner.id, layout, ctx.language)
  }
  return book
}

// ── Stickers ────────────────────────────────────────────────────────────────

const stickerCanvas = (ctx: TemplateContext, cut: Partial<CutSpec>) =>
  canvas(ctx, 'Sticker', { ...formatOf(ctx, 'Sticker'), cut: CutSpec.make(cut) })

function stickerCircleBadge(ctx: TemplateContext): DesignDocument {
  const { w, h, tr, size, doc } = stickerCanvas(ctx, { shape: CutShape.Ellipse, borderFill: BorderFill.FullBleed })
  const el = elements('stk')
  return doc(
    page(1, PageRole.Single, Gradient(Indigo, DeepBlue, 135), [
      el.add(
        at(w * 0.08, h * 0.08, w * 0.84, h * 0.84),
        ElementContent.Shape('Ellipse', NoFill, { stroke: Stroke.make(White, 0.7, 'Dashed') }),
      ),
      el.art(at(w * 0.42, h * 0.16, w * 0.16, h * 0.16), 'Star', Gold),
      el.text(at(w * 0.16, h * 0.36, w * 0.68, h * 0.24), tr('HANDMADE', 'RUČNÍ PRÁCE'), {
        fontKey: 'bebas',
        sizePt: size(0.18),
        color: White,
        ...centered,
        letterSpacingEm: 0.08,
      }),
      el.text(at(w * 0.2, h * 0.62, w * 0.6, h * 0.16), tr('Crafted with care', 'Vyrobeno s péčí'), {
        fontKey: 'montserrat',
        sizePt: size(0.065),
        weight: 600,
        color: Gold,
        ...centered,
      }),
    ]),
  )
}

function stickerRoundedLabel(ctx: TemplateContext): DesignDocument {
  const base = formatOf(ctx, 'Sticker')
  const radius = Math.min(base.trimWidthMm, base.trimHeightMm) * 0.12
  const { w, h, m, tr, size, doc } = stickerCanvas(ctx, { kind: 'KissCut', shape: CutShape.Rectangle(radius) })
  const el = elements('lbl')
  return doc(
    page(1, PageRole.Single, Solid(Sand), [
      el.add(
        at(m + 2, m + 2, w - 2 * (m + 2), h - 2 * (m + 2)),
        ElementContent.Shape('Rectangle', NoFill, {
          stroke: Stroke.make(Forest, 0.8),
          cornerRadiusMm: Math.max(1, radius - m),
        }),
      ),
      el.text(at(m + 5, h * 0.22, w - 2 * (m + 5), h * 0.28), tr('ORGANIC', 'BIO KVALITA'), {
        fontKey: 'playfair',
        sizePt: size(0.16),
        weight: 700,
        color: Forest,
        ...centered,
      }),
      el.text(
        at(m + 5, h * 0.54, w - 2 * (m + 5), h * 0.22),
        tr('Small batch · 100% natural', 'Malá šarže · 100% přírodní'),
        { sizePt: size(0.065), weight: 500, ...centered },
      ),
    ]),
  )
}

function stickerScallopedPhoto(ctx: TemplateContext): DesignDocument {
  const { w, h, tr, size, doc } = stickerCanvas(ctx, { shape: CutShape.ScallopedBadge(14) })
  const el = elements('scp')
  return doc(
    page(1, PageRole.Single, Solid(White), [
      el.photo(at(w * 0.15, h * 0.15, w * 0.7, h * 0.52)),
      el.text(at(w * 0.18, h * 0.7, w * 0.64, h * 0.16), tr('YOUR LOGO', 'VAŠE LOGO'), {
        fontKey: 'montserrat',
        sizePt: size(0.095),
        weight: 700,
        ...centered,
      }),
    ]),
  )
}

// ── Blank ───────────────────────────────────────────────────────────────────

function blank(ctx: TemplateContext, kind: DesignProductKind): DesignDocument {
  const policy = DesignPresets.pagePolicy(kind)
  const count = Math.max(policy.minPages, Math.min(policy.maxPages, ctx.pageCount ?? policy.minPages))
  const role = (i: number): PageRole => {
    if (count === 1) return PageRole.Single
    if (count === 2) return i === 0 ? PageRole.Front : PageRole.Back
    return i === 0 ? PageRole.Cover : PageRole.Inner
  }
  const doc = canvas(ctx, kind).doc(...Array.from({ length: count }, (_, i) => page(i + 1, role(i), Solid(White))))
  // The configured product dictates the page count: widen the policy to accept it.
  return PagePolicy.allows(policy, count) ? doc : { ...doc, pagePolicy: PagePolicy.make(count, count) }
}

// ── Catalog ─────────────────────────────────────────────────────────────────

const template = (
  key: string,
  kind: DesignProductKind,
  name: [en: string, cs: string],
  description: [en: string, cs: string],
  accent: DesignColor,
  build: DesignTemplate['build'],
): DesignTemplate => ({
  key,
  kind,
  name: LocalizedString.make(...name),
  description: LocalizedString.make(...description),
  accent,
  build,
})

const all: readonly DesignTemplate[] = [
  template(
    'bc-classic',
    'BusinessCard',
    ['Classic', 'Klasická'],
    ['Clean white card with an accent stripe', 'Čistá bílá vizitka s barevným pruhem'],
    Indigo,
    businessCardClassic,
  ),
  template(
    'bc-bold',
    'BusinessCard',
    ['Bold', 'Výrazná'],
    ['Deep gradient front, crisp white back', 'Tmavý přechod na líci, čistý rub'],
    DeepBlue,
    businessCardBold,
  ),
  template(
    'bc-photo',
    'BusinessCard',
    ['Photo', 'S fotkou'],
    ['Portrait photo beside your name', 'Portrétní fotka vedle jména'],
    Ink,
    businessCardPhoto,
  ),
  template(
    'flyer-event',
    'Flyer',
    ['Event', 'Akce'],
    ['Photo header, date badge and details', 'Fotka, štítek s datem a podrobnosti'],
    Coral,
    flyerEvent,
  ),
  template(
    'poster-sale',
    'Poster',
    ['Typographic', 'Typografický'],
    ['Big headline on a vivid gradient', 'Velký nadpis na výrazném přechodu'],
    Pink,
    posterTypographic,
  ),
  template(
    'poster-photo',
    'Poster',
    ['Full photo', 'Celá fotka'],
    ['Full-bleed photo with a caption band', 'Fotka na spad s popiskem'],
    Ink,
    posterPhoto,
  ),
  template(
    'postcard-photo',
    'Postcard',
    ['Holiday greetings', 'Pozdrav z cest'],
    ['Photo front, handwritten-style back', 'Fotka na líci, rub s místem pro vzkaz'],
    Forest,
    postcardPhoto,
  ),
  template(
    'wall-calendar-photo',
    'WallCalendar',
    ['Photo calendar', 'Fotokalendář'],
    ['Cover + 12 months, full-bleed photos', 'Titulní strana + 12 měsíců, fotky na spad'],
    Indigo,
    wallCalendarPhoto,
  ),
  template(
    'wall-calendar-minimal',
    'WallCalendar',
    ['Minimal', 'Minimalistický'],
    ['Framed photos on warm paper with a grid', 'Fotky v rámečku na teplém podkladu'],
    Forest,
    wallCalendarMinimal,
  ),
  template(
    'desk-calendar',
    'DeskCalendar',
    ['Desk calendar', 'Stolní kalendář'],
    ['Photo left, month right', 'Fotka vlevo, měsíc vpravo'],
    Coral,
    deskCalendar,
  ),
  template(
    'photobook-classic',
    'PhotoBook',
    ['Classic photo book', 'Klasická fotokniha'],
    ['Cover and varied photo layouts', 'Obálka a různá rozvržení fotek'],
    Ink,
    photoBook,
  ),
  template(
    'sticker-circle-badge',
    'Sticker',
    ['Circle badge', 'Kruhový odznak'],
    ['Round die-cut badge with bold typography', 'Kulatá tvarově vysekaná samolepka s výrazným textem'],
    Indigo,
    stickerCircleBadge,
  ),
  template(
    'sticker-rounded-label',
    'Sticker',
    ['Rounded label', 'Zaoblený štítek'],
    ['Kiss-cut product label with rounded corners', 'Nářezový produktový štítek se zaoblenými rohy'],
    Forest,
    stickerRoundedLabel,
  ),
  template(
    'sticker-scalloped-photo',
    'Sticker',
    ['Scalloped logo', 'Vroubkované logo'],
    ['Die-cut scalloped sticker ready for your graphic', 'Tvarová vroubkovaná samolepka pro vaši grafiku'],
    Coral,
    stickerScallopedPhoto,
  ),
]

export const DesignTemplates = {
  all,
  blank,
  /** Templates of a product kind; flyers & posters share theirs. */
  forKind: (kind: DesignProductKind): DesignTemplate[] =>
    all.filter(t => t.kind === kind || (isSheet(kind) && isSheet(t.kind))),
  find: (key: string): DesignTemplate | undefined => all.find(t => t.key === key),
  /** Builds a template for the configured product. */
  instantiate: (template: DesignTemplate, ctx: TemplateContext): DesignDocument => {
    const doc = template.build(ctx)
    const n = ctx.pageCount
    // A single-sided configuration drops the template's back page (and fixes the page count).
    return n !== undefined && n >= 1 && n < doc.pages.length && doc.pagePolicy.step === 1
      ? { ...doc, pages: doc.pages.slice(0, n), pagePolicy: PagePolicy.make(n, n) }
      : doc
  },
}
