import { absurd, type Case, type Language } from '@mpb/shared'
import * as CalendarMath from './calendar-math.ts'
import { Clipart, type ClipartKind } from './clipart.ts'
import * as CutGeometry from './cut-geometry.ts'
import { imagePlacement } from './design-geometry.ts'
import { DesignDocument, type DesignPage } from './document.ts'
import type { CalendarSpec, DesignElement, ElementContent, TextStyle } from './elements.ts'
import { FontCatalog, FontFace } from './font-catalog.ts'
import { DesignFormat, VectorPath } from './format.ts'
import { Placement, Rect, Units } from './geometry.ts'
import type { AssetId } from './ids.ts'
import { DesignColor, type Fill, Stroke } from './paint.ts'
import { num, U } from './svg-number.ts'

/** Pure SVG serializer of a design page.
 *
 * The same markup drives the browser canvas, page thumbnails, the customer proof attached to the order line and — in a
 * browser engine — a print PDF. User space is **10 units per millimetre** ([[U]]). Wrapped text uses an XHTML
 * `<foreignObject>`, which is why print rendering needs a browser engine.
 */

export { num, U }

/** `Editor`: interactive canvas (placeholders, `data-ve-*` hit-test attributes). `Preview`: thumbnails / customer proof
 * (subtle placeholders). `Print`: nothing but printable content.
 */
export type RenderMode = 'Editor' | 'Preview' | 'Print'

export type RenderOptions = {
  /** Resolves an asset to a loadable URL (blob:, data:, https: …); `undefined` renders a placeholder. */
  assetUrl: (id: AssetId) => string | undefined
  /** Default `Preview`. */
  mode?: RenderMode
  /** Prefix for `<defs>` ids — must be unique per SVG on the same HTML page. Default `d`. */
  idPrefix?: string
  /** Crop the bleed away (thumbnails & proofs); die-cut products are clipped to the cut contour. */
  clipToTrim?: boolean
  placeholderLabel?: string
  widthAttr?: string | undefined
  /** Emit a vector `<g data-ve-layer="cut">` overlay (off for print, where a PDF pipeline stamps true spot-colour
   * contours itself).
   */
  includeCutLines?: boolean
}

/** The options of one rendering plus its collected `<defs>`. */
type Context = {
  mode: RenderMode
  idPrefix: string
  placeholderLabel: string
  assetUrl: RenderOptions['assetUrl']
  defs: string[]
}

const u = (mm: number): string => num(mm * U)
const box = (r: Rect): string => `x="${u(r.x)}" y="${u(r.y)}" width="${u(r.width)}" height="${u(r.height)}"`

const escapes: Record<string, string> = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }
/** Escapes markup and drops control characters XML does not allow. */
export const escapeXml = (s: string): string =>
  s.replace(/[&<>"'\p{Cc}]/gu, c => escapes[c] ?? (c < ' ' && c !== '\n' && c !== '\t' ? '' : c))

/** The visible area in mm. */
export function viewBox(format: DesignFormat, clipToTrim: boolean): Rect {
  const backing = CutGeometry.backingRect(format)
  if (clipToTrim) return backing ?? DesignFormat.trimBox(format)
  const bleed = DesignFormat.bleedBox(format)
  return backing ? Rect.union(bleed, backing) : bleed
}

export function renderPage(doc: DesignDocument, page: DesignPage, opts: RenderOptions): string {
  const { mode = 'Preview', idPrefix = 'd', clipToTrim = false, placeholderLabel = '' } = opts
  const { format } = doc
  const { cut } = format
  const vb = viewBox(format, clipToTrim)
  const path = CutGeometry.resolvePath(format)
  const cutD = path && !VectorPath.isEmpty(path) ? CutGeometry.toSvgPathD(path) : undefined
  const backing = CutGeometry.backingRect(format)

  const clipShape = clipToTrim && cutD ? `<path d="${cutD}" clip-rule="evenodd"/>` : `<rect ${box(vb)}/>`
  const defs = [
    `<clipPath id="${idPrefix}-page">${clipShape}</clipPath>`,
    `<filter id="${idPrefix}-gray"><feColorMatrix type="saturate" values="0"/></filter>`,
    `<filter id="${idPrefix}-sepia"><feColorMatrix type="matrix" values="0.393 0.769 0.189 0 0 0.349 0.686 0.168 0 0 0.272 0.534 0.131 0 0 0 0 0 1 0"/></filter>`,
  ]
  const ctx: Context = { mode, idPrefix, placeholderLabel, assetUrl: opts.assetUrl, defs }

  const body = [fillRect(DesignFormat.bleedBox(format), page.background, `${idPrefix}-bg`, defs)]
  if (cut?.borderFill._tag === 'Solid' && cutD)
    body.push(`<path d="${cutD}" fill="${cut.borderFill.color}" fill-rule="evenodd"/>`)
  for (const el of page.elements) body.push(renderElement(doc, el, ctx))

  const width = opts.widthAttr === undefined ? '' : ` width="${opts.widthAttr}"`
  const out = [
    `<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" viewBox="${u(vb.x)} ${u(vb.y)} ${u(vb.width)} ${u(vb.height)}"${width} preserveAspectRatio="xMidYMid meet" style="display:block;overflow:hidden">`,
    `<defs>${defs.join('')}</defs>`,
  ]
  // Kiss-cut previews show the rectangular backing liner beneath the cut-clipped sticker.
  const proof = clipToTrim && mode !== 'Print'
  if (proof && backing)
    out.push(`<rect ${box(backing)} rx="${u(1)}" fill="#f8fafc" stroke="#cbd5e1" stroke-width="${u(0.3)}"/>`)
  out.push(`<g clip-path="url(#${idPrefix}-page)">${body.join('')}</g>`)
  if (proof && cut?.kind === 'KissCut' && cutD)
    out.push(
      `<path d="${cutD}" fill="none" stroke="#94a3b8" stroke-width="${u(0.25)}" stroke-dasharray="${u(1.2)} ${u(0.8)}"/>`,
    )
  if (opts.includeCutLines && cut && cutD) {
    const kiss = cut.kind === 'KissCut'
    const dash = kiss ? ` stroke-dasharray="${u(1.5)} ${u(1)}"` : ''
    const liner = backing
      ? `<rect data-ve-cut="backing" ${box(backing)} fill="none" stroke="#00aeef" stroke-width="${u(0.2)}"/>`
      : ''
    out.push(
      `<g id="${idPrefix}-cutlines" data-ve-layer="cut">${liner}<path data-ve-cut="${kiss ? 'kiss-cut' : 'thru-cut'}" d="${cutD}" fill="none" stroke="#ec008c" stroke-width="${u(0.25)}"${dash}/></g>`,
    )
  }
  out.push('</svg>')
  return out.join('')
}

/** The `fill` attribute value; a gradient is added to `defs` under `gradientId`. */
function paint(fill: Fill, gradientId: string, defs: string[]): string {
  switch (fill._tag) {
    case 'NoFill':
      return 'none'
    case 'Solid':
      return fill.color
    case 'Gradient':
      defs.push(
        `<linearGradient id="${gradientId}" gradientTransform="rotate(${num(fill.angleDeg)} 0.5 0.5)"><stop offset="0" stop-color="${fill.from}"/><stop offset="1" stop-color="${fill.to}"/></linearGradient>`,
      )
      return `url(#${gradientId})`
    default:
      return absurd(fill)
  }
}

const fillRect = (r: Rect, fill: Fill, gradientId: string, defs: string[]): string =>
  fill._tag === 'NoFill' ? '' : `<rect ${box(r)} fill="${paint(fill, gradientId, defs)}"/>`

function strokeAttrs(s: Stroke | undefined): string {
  if (!s) return ' stroke="none"'
  const dash = {
    Solid: '',
    Dashed: ` stroke-dasharray="${u(s.widthMm * 4)} ${u(s.widthMm * 2.5)}"`,
    Dotted: ` stroke-dasharray="0 ${u(s.widthMm * 2)}" stroke-linecap="round"`,
  }[s.dash]
  return ` stroke="${s.color}" stroke-width="${u(s.widthMm)}"${dash}`
}

function renderElement(doc: DesignDocument, el: DesignElement, ctx: Context): string {
  const { frame, locked } = el
  const { x, y } = Placement.center(frame)
  const rotate = frame.rotation === 0 ? '' : ` transform="rotate(${num(frame.rotation)} ${u(x)} ${u(y)})"`
  const opacity = el.opacity < 1 ? ` opacity="${num(el.opacity)}"` : ''
  const hit =
    ctx.mode === 'Editor'
      ? ` data-ve-el="${escapeXml(el.id)}"${locked ? ' data-ve-locked="true"' : ''} style="cursor:${locked ? 'default' : 'move'}"`
      : ''
  return `<g${hit}${rotate}${opacity}>${renderContent(doc, el, ctx)}</g>`
}

function renderContent(doc: DesignDocument, el: DesignElement, ctx: Context): string {
  const c = el.content
  switch (c._tag) {
    case 'Text':
      return `<foreignObject ${box(el.frame)} style="overflow:visible"><div xmlns="http://www.w3.org/1999/xhtml" style="${cssTextStyle(c.style)}"><div>${escapeXml(c.text)}</div></div></foreignObject>`
    case 'Image':
      return renderImage(doc, el, c, ctx)
    case 'Shape':
      return renderShape(el, c, ctx)
    case 'Clipart':
      return renderClipart(el.frame, c.art, c.color)
    case 'Calendar':
      return renderCalendar(el.frame, c.spec)
    default:
      return absurd(c)
  }
}

// ── Text ────────────────────────────────────────────────────────────────────

export function cssTextStyle(style: TextStyle): string {
  const face = FontCatalog.get(style.fontKey)
  const justify = { Top: 'flex-start', Middle: 'center', Bottom: 'flex-end' }[style.verticalAlign]
  return [
    'width:100%',
    'height:100%',
    'display:flex',
    'flex-direction:column',
    `justify-content:${justify}`,
    'box-sizing:border-box',
    'margin:0',
    'padding:0',
    `font-family:${FontFace.cssFamily(face)}`,
    `font-size:${u(Units.ptToMm(style.sizePt))}px`,
    `font-weight:${FontFace.nearestWeight(face, style.weight)}`,
    `font-style:${style.italic && face.hasItalic ? 'italic' : 'normal'}`,
    `line-height:${num(style.lineHeight)}`,
    `letter-spacing:${num(style.letterSpacingEm)}em`,
    `color:${style.color}`,
    `text-align:${style.align.toLowerCase()}`,
    `text-transform:${style.uppercase ? 'uppercase' : 'none'}`,
    `text-decoration:${style.underline ? 'underline' : 'none'}`,
    'white-space:pre-wrap',
    'overflow-wrap:break-word',
    'word-break:normal',
    'font-kerning:normal',
    '-webkit-font-smoothing:antialiased',
  ].join(';')
}

// ── Images ──────────────────────────────────────────────────────────────────

function renderImage(
  doc: DesignDocument,
  { id, frame }: DesignElement,
  img: Case<ElementContent, 'Image'>,
  ctx: Context,
): string {
  const clipId = `${ctx.idPrefix}-c-${id}`
  const radius = img.cornerRadiusMm > 0 ? ` rx="${u(img.cornerRadiusMm)}"` : ''
  ctx.defs.push(`<clipPath id="${clipId}"><rect ${box(frame)}${radius}/></clipPath>`)
  const border = img.stroke ? `<rect ${box(frame)}${radius} fill="none"${strokeAttrs(img.stroke)}/>` : ''
  const asset = img.asset && DesignDocument.asset(doc, img.asset)
  const url = asset && ctx.assetUrl(asset.id)
  if (asset && url !== undefined) {
    const p = imagePlacement(frame, img.crop, asset.pixelWidth, asset.pixelHeight)
    const filter = {
      Original: '',
      Grayscale: ` filter="url(#${ctx.idPrefix}-gray)"`,
      Sepia: ` filter="url(#${ctx.idPrefix}-sepia)"`,
    }[img.filter]
    const href = escapeXml(url)
    return `<g clip-path="url(#${clipId})"><image href="${href}" xlink:href="${href}" ${box({ ...p, x: frame.x + p.x, y: frame.y + p.y })} preserveAspectRatio="none"${filter}/></g>${border}`
  }
  if (ctx.mode === 'Print') return border
  return `<g clip-path="url(#${clipId})"><rect ${box(frame)} fill="#e2e8f0"/>${placeholder(frame, ctx)}</g>${border}`
}

/** The picture icon (and, in the editor, the label) of an empty photo slot. */
function placeholder(frame: Placement, { mode, placeholderLabel: text }: Context): string {
  const s = Math.min(frame.width, frame.height) * 0.22
  const cx = Placement.centerX(frame)
  const cy = Placement.centerY(frame) - (text ? s * 0.25 : 0)
  const x0 = cx - s / 2
  const y0 = cy - s / 2
  const at = (dx: number, dy: number) => `${u(x0 + s * dx)} ${u(y0 + s * dy)}`
  const stroke = `fill="none" stroke="#94a3b8" stroke-width="${u(s * 0.07)}"`
  const icon =
    `<rect x="${u(x0)}" y="${u(y0)}" width="${u(s)}" height="${u(s * 0.8)}" rx="${u(s * 0.12)}" ${stroke}/>` +
    `<circle cx="${u(x0 + s * 0.32)}" cy="${u(y0 + s * 0.28)}" r="${u(s * 0.09)}" fill="#94a3b8"/>` +
    `<path d="M${at(0.08, 0.7)} L${at(0.4, 0.42)} L${at(0.6, 0.6)} L${at(0.74, 0.48)} L${at(0.92, 0.7)}" ${stroke} stroke-linejoin="round"/>`
  if (mode !== 'Editor' || !text || frame.width <= 18 || frame.height <= 14) return icon
  const size = Math.max(2.2, Math.min(frame.width * 0.06, 5))
  return `${icon}<text x="${u(cx)}" y="${u(cy + s * 0.95)}" text-anchor="middle" dominant-baseline="hanging" font-family="Inter, system-ui, sans-serif" font-size="${u(size)}" font-weight="600" fill="#64748b">${escapeXml(text)}</text>`
}

// ── Shapes & clipart ────────────────────────────────────────────────────────

const lineColor = (fill: Fill): DesignColor => {
  switch (fill._tag) {
    case 'Solid':
      return fill.color
    case 'Gradient':
      return fill.from
    case 'NoFill':
      return DesignColor.Ink
    default:
      return absurd(fill)
  }
}

function renderShape({ id, frame }: DesignElement, shape: Case<ElementContent, 'Shape'>, ctx: Context): string {
  const { x: cx, y: cy } = Placement.center(frame)
  const right = u(frame.x + frame.width)
  const bottom = u(frame.y + frame.height)
  const attrs = () => `fill="${paint(shape.fill, `${ctx.idPrefix}-g-${id}`, ctx.defs)}"${strokeAttrs(shape.stroke)}`
  switch (shape.kind) {
    case 'Rectangle': {
      const rx = shape.cornerRadiusMm > 0 ? ` rx="${u(shape.cornerRadiusMm)}"` : ''
      return `<rect ${box(frame)}${rx} ${attrs()}/>`
    }
    case 'Ellipse':
      return `<ellipse cx="${u(cx)}" cy="${u(cy)}" rx="${u(frame.width / 2)}" ry="${u(frame.height / 2)}" ${attrs()}/>`
    case 'Triangle':
      return `<polygon points="${u(cx)},${u(frame.y)} ${right},${bottom} ${u(frame.x)},${bottom}" ${attrs()}/>`
    case 'Line': {
      const stroke = shape.stroke ?? Stroke.make(lineColor(shape.fill), Math.max(0.2, frame.height))
      // A transparent hit area keeps thin lines easy to grab in the editor.
      const hitArea =
        ctx.mode === 'Editor'
          ? `<rect ${box({ x: frame.x, y: cy - 2, width: frame.width, height: 4 })} fill="transparent"/>`
          : ''
      return `${hitArea}<line x1="${u(frame.x)}" y1="${u(cy)}" x2="${right}" y2="${u(cy)}"${strokeAttrs(stroke)}/>`
    }
    default:
      return absurd(shape.kind)
  }
}

function renderClipart(frame: Placement, art: ClipartKind, color: DesignColor): string {
  const scale = `${num((frame.width * U) / 100)} ${num((frame.height * U) / 100)}`
  const rule = Clipart.evenOdd(art) ? ' fill-rule="evenodd"' : ''
  return `<path transform="translate(${u(frame.x)} ${u(frame.y)}) scale(${scale})" d="${Clipart.path(art)}" fill="${color}"${rule}/>`
}

// ── Calendar grid ───────────────────────────────────────────────────────────

function renderCalendar(frame: Placement, spec: CalendarSpec): string {
  const face = FontCatalog.get(spec.fontKey)
  const rows = CalendarMath.monthGrid(spec)
  const lead = spec.showWeekNumbers ? 1 : 0
  const colW = frame.width / (7 + lead)
  const headerH = spec.showHeader ? frame.height * 0.2 : 0
  const weekdayH = spec.showWeekdays ? frame.height * 0.1 : 0
  const rowH = (frame.height - headerH - weekdayH) / Math.max(1, rows.length)
  const gridTop = frame.y + headerH + weekdayH
  const textSize = Math.min(rowH * 0.42, colW * 0.42)

  type Label = {
    size: number
    fill: string
    weight?: number
    anchor?: 'start' | 'middle'
    baseline?: 'central' | 'hanging'
  }
  const label = (x: number, y: number, text: string, l: Label) => {
    const anchor = l.anchor ? ` text-anchor="${l.anchor}"` : ''
    const weight = l.weight === undefined ? '' : ` font-weight="${FontFace.nearestWeight(face, l.weight)}"`
    return `<text x="${u(x)}" y="${u(y)}"${anchor} dominant-baseline="${l.baseline ?? 'central'}" font-family="${escapeXml(FontFace.cssFamily(face))}" font-size="${u(l.size)}"${weight} fill="${l.fill}">${escapeXml(text)}</text>`
  }

  // A transparent backing rect keeps the whole grid clickable in the editor.
  const out = [`<rect ${box(frame)} fill="transparent"/>`]
  if (spec.showHeader)
    out.push(
      label(
        frame.x + colW * 0.15,
        frame.y + headerH * 0.5,
        `${CalendarMath.monthName(spec.month, spec.language)} ${spec.year}`,
        { size: Math.min(headerH * 0.62, frame.width * 0.09), weight: 700, fill: spec.headerColor },
      ),
    )
  if (spec.showWeekdays)
    for (let c = 0; c < 7; c++) {
      const weekend = CalendarMath.isWeekend(CalendarMath.weekdayAt(spec.weekStart, c))
      out.push(
        label(
          frame.x + (c + lead + 0.5) * colW,
          frame.y + headerH + weekdayH * 0.5,
          CalendarMath.weekdayLabel(spec.weekStart, c, spec.language),
          { anchor: 'middle', size: textSize * 0.72, weight: 600, fill: weekend ? spec.weekendColor : spec.mutedColor },
        ),
      )
    }
  rows.forEach((row, r) => {
    const top = gridTop + r * rowH
    const cy = gridTop + (r + 0.5) * rowH
    if (spec.showWeekNumbers)
      out.push(
        label(frame.x + colW * 0.5, cy, String(row.isoWeek), {
          anchor: 'middle',
          size: textSize * 0.6,
          fill: spec.mutedColor,
        }),
      )
    row.cells.forEach(({ day, weekend, holiday }, c) => {
      const x = frame.x + (c + lead) * colW
      if (spec.showGrid)
        out.push(
          `<rect ${box({ x, y: top, width: colW, height: rowH })} fill="none" stroke="${spec.mutedColor}" stroke-width="${u(0.2)}"/>`,
        )
      if (day === undefined) return
      const style = { weight: holiday ? 700 : 500, fill: holiday || weekend ? spec.weekendColor : spec.textColor }
      out.push(
        spec.showGrid
          ? label(x + colW * 0.12, top + rowH * 0.12, String(day), {
              ...style,
              anchor: 'start',
              baseline: 'hanging',
              size: textSize * 0.8,
            })
          : label(x + colW * 0.5, cy, String(day), { ...style, anchor: 'middle', size: textSize }),
      )
    })
  })
  return out.join('')
}

// ── Data URLs & labels ──────────────────────────────────────────────────────

export function base64Utf8(text: string): string {
  let binary = ''
  for (const byte of new TextEncoder().encode(text)) binary += String.fromCharCode(byte)
  return btoa(binary)
}

export const svgDataUrl = (svg: string): string => `data:image/svg+xml;base64,${base64Utf8(svg)}`

/** Human page label ("Front", "March", "Page 4"). */
export function pageLabel(doc: DesignDocument, page: DesignPage, lang: Language): string {
  const text = (en: string, cs: string) => (lang === 'Cs' ? cs : en)
  switch (page.role._tag) {
    case 'Single':
      return text('Page', 'Stránka')
    case 'Front':
      return text('Front', 'Líc')
    case 'Back':
      return text('Back', 'Rub')
    case 'Cover':
      return text('Cover', 'Obálka')
    case 'BackCover':
      return text('Back cover', 'Zadní obálka')
    case 'Month':
      return CalendarMath.monthName(page.role.month, lang)
    case 'Inner':
      return `${text('Page', 'Strana')} ${DesignDocument.pageIndex(doc, page.id) + 1}`
    default:
      return absurd(page.role)
  }
}
