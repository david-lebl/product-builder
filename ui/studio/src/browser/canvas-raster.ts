import {
  type AlphaMask,
  type AssetId,
  Clipart,
  type ContourSource,
  DesignColor,
  DesignDocument,
  type DesignElement,
  DesignFormat,
  DesignGeometry,
  DesignPage,
  type ElementContent,
  type Fill,
  FontCatalog,
  FontFace,
  Placement,
  type Rect,
  type Stroke,
  Units,
} from '@mpb/design-core'
import type { Case } from '@mpb/shared'
import type { AssetUrls, ContourExtractor, PreviewRasterizer } from '../editor-models.ts'

const MaxMaskPx = 512
const MaxPreviewPx = 960

type Images = ReadonlyMap<AssetId, HTMLImageElement>
type Target = {
  ctx: CanvasRenderingContext2D
  doc: DesignDocument
  images: Images
  /** `Mask` paints every shape opaque black: only its alpha matters. */
  purpose: 'Preview' | 'Mask'
}

const radians = (deg: number): number => (deg * Math.PI) / 180

export const loadImage = (url: string): Promise<HTMLImageElement> =>
  new Promise((resolve, reject) => {
    const img = document.createElement('img')
    img.onload = () => resolve(img)
    img.onerror = () => reject(new Error('The image could not be decoded'))
    img.src = url
  })

async function loadImages(elements: readonly DesignElement[], urls: AssetUrls): Promise<Images> {
  const ids = new Set(elements.flatMap(e => (e.content._tag === 'Image' && e.content.asset ? [e.content.asset] : [])))
  return new Map(
    await Promise.all(
      [...ids].flatMap(id => {
        const url = urls[id]
        return url === undefined ? [] : [loadImage(url).then(img => [id, img] as const)]
      }),
    ),
  )
}

/** Draws `elements` of `doc` into a canvas showing the trim box, `maxPx` on its longer side. */
async function drawTrimBox(
  doc: DesignDocument,
  elements: readonly DesignElement[],
  urls: AssetUrls,
  purpose: Target['purpose'],
  maxPx: number,
  minPx: number,
  background?: Fill,
): Promise<CanvasRenderingContext2D | undefined> {
  const trim = DesignFormat.trimBox(doc.format)
  if (trim.width <= 0 || trim.height <= 0) return undefined
  const images = await loadImages(elements, urls)
  const scale = maxPx / Math.max(trim.width, trim.height)
  const canvas = document.createElement('canvas')
  canvas.width = Math.max(minPx, Math.round(trim.width * scale))
  canvas.height = Math.max(minPx, Math.round(trim.height * scale))
  const ctx = canvas.getContext('2d')
  if (!ctx) return undefined
  ctx.scale(canvas.width / trim.width, canvas.height / trim.height)
  const style = background && fillStyle(ctx, background, trim)
  if (style) {
    ctx.fillStyle = style
    ctx.fillRect(0, 0, trim.width, trim.height)
  }
  for (const element of elements) drawElement({ ctx, doc, images, purpose }, element)
  return ctx
}

function fillStyle(ctx: CanvasRenderingContext2D, fill: Fill, box: Rect): string | CanvasGradient | undefined {
  if (fill._tag === 'NoFill') return undefined
  if (fill._tag === 'Solid') return fill.color
  const angle = radians(fill.angleDeg)
  const cx = box.x + box.width / 2
  const cy = box.y + box.height / 2
  const r = Math.hypot(box.width, box.height) / 2
  const dx = Math.cos(angle) * r
  const dy = Math.sin(angle) * r
  const gradient = ctx.createLinearGradient(cx - dx, cy - dy, cx + dx, cy + dy)
  gradient.addColorStop(0, fill.from)
  gradient.addColorStop(1, fill.to)
  return gradient
}

function drawElement(target: Target, element: DesignElement): void {
  if (element.opacity <= 0.01) return
  const { ctx, purpose } = target
  const { frame, content } = element
  ctx.save()
  if (purpose === 'Preview') ctx.globalAlpha = Math.min(1, element.opacity)
  if (frame.rotation !== 0) {
    const c = Placement.center(frame)
    ctx.translate(c.x, c.y)
    ctx.rotate(radians(frame.rotation))
    ctx.translate(-c.x, -c.y)
  }
  switch (content._tag) {
    case 'Image':
      drawImage(target, frame, content)
      break
    case 'Shape':
      drawShape(target, frame, content)
      break
    case 'Clipart':
      ctx.translate(frame.x, frame.y)
      ctx.scale(frame.width / 100, frame.height / 100)
      ctx.fillStyle = inkOf(target, content.color)
      ctx.fill(new Path2D(Clipart.path(content.art)), Clipart.evenOdd(content.art) ? 'evenodd' : 'nonzero')
      break
    case 'Text':
      if (content.text.trim()) drawText(target, frame, content)
      break
    case 'Calendar':
      drawCalendar(target, frame, content)
      break
  }
  ctx.restore()
}

const inkOf = (target: Target, color: DesignColor): string => (target.purpose === 'Mask' ? DesignColor.Black : color)

function strokePath(target: Target, stroke: Stroke): void {
  target.ctx.strokeStyle = inkOf(target, stroke.color)
  target.ctx.lineWidth = stroke.widthMm
  target.ctx.stroke()
}

function drawImage(target: Target, frame: Placement, image: Case<ElementContent, 'Image'>): void {
  const { ctx, doc, images, purpose } = target
  const asset = image.asset && DesignDocument.asset(doc, image.asset)
  const img = image.asset && images.get(image.asset)
  if (!asset || !img) return
  const p = DesignGeometry.imagePlacement(frame, image.crop, asset.pixelWidth, asset.pixelHeight)
  ctx.save()
  ctx.beginPath()
  traceRoundedRect(ctx, frame, image.cornerRadiusMm)
  ctx.clip()
  ctx.drawImage(img, frame.x + p.x, frame.y + p.y, p.width, p.height)
  ctx.restore()
  if (purpose === 'Mask' || !image.stroke) return
  ctx.beginPath()
  traceRoundedRect(ctx, frame, image.cornerRadiusMm)
  strokePath(target, image.stroke)
}

function drawShape(target: Target, frame: Placement, shape: Case<ElementContent, 'Shape'>): void {
  const { ctx } = target
  const { x, y, width, height } = frame
  const { x: cx, y: cy } = Placement.center(frame)
  ctx.beginPath()
  switch (shape.kind) {
    case 'Rectangle':
      traceRoundedRect(ctx, frame, shape.cornerRadiusMm)
      break
    case 'Ellipse':
      ctx.ellipse(cx, cy, width / 2, height / 2, 0, 0, Math.PI * 2)
      break
    case 'Triangle':
      ctx.moveTo(cx, y)
      ctx.lineTo(x + width, y + height)
      ctx.lineTo(x, y + height)
      ctx.closePath()
      break
    case 'Line': {
      ctx.moveTo(x, cy)
      ctx.lineTo(x + width, cy)
      // Like `DesignSvg`: a line without a border has the colour of its fill.
      const { fill } = shape
      const color = fill._tag === 'Solid' ? fill.color : fill._tag === 'Gradient' ? fill.from : DesignColor.Ink
      strokePath(target, shape.stroke ?? { color, widthMm: Math.max(0.4, height), dash: 'Solid' })
      return
    }
  }
  const style = fillStyle(ctx, shape.fill, frame)
  if (style) {
    ctx.fillStyle = target.purpose === 'Mask' ? DesignColor.Black : style
    ctx.fill()
  }
  if (shape.stroke) strokePath(target, shape.stroke)
}

function drawText(target: Target, frame: Placement, { text, style }: Case<ElementContent, 'Text'>): void {
  const { ctx } = target
  const face = FontCatalog.get(style.fontKey)
  const size = Units.ptToMm(style.sizePt)
  const italic = style.italic && face.hasItalic ? 'italic ' : ''
  ctx.fillStyle = inkOf(target, style.color)
  ctx.font = `${italic}${FontFace.nearestWeight(face, style.weight)} ${size}px ${FontFace.cssFamily(face)}`
  ctx.textBaseline = 'middle'
  const lines = (style.uppercase ? text.toUpperCase() : text).split('\n')
  const lineHeight = size * style.lineHeight
  const free = frame.height - lines.length * lineHeight
  const top = frame.y + lineHeight / 2 + { Top: 0, Middle: free / 2, Bottom: free }[style.verticalAlign]
  const [x, align] = (
    {
      Left: [frame.x, 'left'],
      Justify: [frame.x, 'left'],
      Center: [Placement.centerX(frame), 'center'],
      Right: [frame.x + frame.width, 'right'],
    } as const
  )[style.align]
  ctx.textAlign = align
  lines.forEach((line, i) => {
    ctx.fillText(line, x, top + i * lineHeight, frame.width)
  })
}

/** Only the month heading: the sample shows where the grid is, not its days. */
function drawCalendar(target: Target, frame: Placement, { spec }: Case<ElementContent, 'Calendar'>): void {
  const { ctx } = target
  ctx.fillStyle = inkOf(target, spec.headerColor)
  if (target.purpose === 'Mask') {
    ctx.fillRect(frame.x, frame.y, frame.width, frame.height)
    return
  }
  ctx.font = `600 ${Math.max(2.4, frame.height * 0.08)}px sans-serif`
  ctx.fillText(`${spec.month}/${spec.year}`, frame.x + 2, frame.y + Math.max(4, frame.height * 0.1))
}

function traceRoundedRect(ctx: CanvasRenderingContext2D, { x, y, width: w, height: h }: Rect, radius: number): void {
  const r = Math.max(0, Math.min(radius, w / 2, h / 2))
  if (r <= 1e-4) {
    ctx.rect(x, y, w, h)
    return
  }
  ctx.moveTo(x + r, y)
  ctx.lineTo(x + w - r, y)
  ctx.quadraticCurveTo(x + w, y, x + w, y + r)
  ctx.lineTo(x + w, y + h - r)
  ctx.quadraticCurveTo(x + w, y + h, x + w - r, y + h)
  ctx.lineTo(x + r, y + h)
  ctx.quadraticCurveTo(x, y + h, x, y + h - r)
  ctx.lineTo(x, y + r)
  ctx.quadraticCurveTo(x, y, x + r, y)
  ctx.closePath()
}

/** Rasterizing is best effort (a broken image, no canvas): the editor works on without it. */
async function optional<A>(what: string, work: () => Promise<A | undefined>): Promise<A | undefined> {
  try {
    return await work()
  } catch (e) {
    console.warn(`${what} failed:`, e)
    return undefined
  }
}

/** Low-resolution, trim-only PNG sample (no vector cut lines) for customer previews and order proofs. */
export const previewRasterizer: PreviewRasterizer = {
  rasterizePreview: (doc, page, assetUrls, maxDimensionPx = MaxPreviewPx) =>
    optional('Preview rasterization', async () => {
      const ctx = await drawTrimBox(doc, page.elements, assetUrls, 'Preview', maxDimensionPx, 32, page.background)
      return ctx?.canvas.toDataURL('image/png')
    }),
}

const contourElements = (page: DesignPage, source: ContourSource): readonly DesignElement[] => {
  if (source._tag === 'WholePage') return page.elements
  const element = DesignPage.element(page, source.elementId)
  return element ? [element] : []
}

/** Rasterizes photos, shapes, decorations and text into the alpha mask the contour is traced from. */
export const contourExtractor: ContourExtractor = {
  extractMask: (doc, page, source, assetUrls, removeSolidBg) =>
    optional('Contour mask extraction', async (): Promise<AlphaMask | undefined> => {
      const elements = contourElements(page, source)
      if (elements.length === 0) return undefined
      const ctx = await drawTrimBox(doc, elements, assetUrls, 'Mask', MaxMaskPx, 16)
      if (!ctx) return undefined
      const { width, height } = ctx.canvas
      const { data: rgba } = ctx.getImageData(0, 0, width, height)
      const alpha = Uint8Array.from({ length: width * height }, (_, i) => rgba[i * 4 + 3]!)
      if (removeSolidBg) stripSolidCornerBackground(rgba, alpha, width, height)
      return { width, height, alpha, boundsMm: DesignFormat.trimBox(doc.format) }
    }),
}

const Opaque = 16

/** Flood-fills from the corners and knocks out connected solid-colour backgrounds (e.g. white JPG logos). Changes
 * `alpha` in place.
 */
export function stripSolidCornerBackground(
  rgba: Uint8ClampedArray,
  alpha: Uint8Array,
  w: number,
  h: number,
  tolerance = 34,
): void {
  const maxDistance = tolerance * tolerance * 3
  const visited = new Uint8Array(w * h)
  const queue = new Int32Array(w * h)
  for (const corner of [0, w - 1, (h - 1) * w, h * w - 1]) {
    if (visited[corner] || alpha[corner]! < Opaque) continue
    const [r, g, b] = [rgba[corner * 4]!, rgba[corner * 4 + 1]!, rgba[corner * 4 + 2]!]
    let tail = 0
    const visit = (i: number) => {
      if (visited[i] || alpha[i]! < Opaque) return
      const distance = (rgba[i * 4]! - r) ** 2 + (rgba[i * 4 + 1]! - g) ** 2 + (rgba[i * 4 + 2]! - b) ** 2
      if (distance > maxDistance) return
      visited[i] = 1
      queue[tail++] = i
    }
    visit(corner)
    for (let head = 0; head < tail; head++) {
      const i = queue[head]!
      const x = i % w
      alpha[i] = 0
      if (x > 0) visit(i - 1)
      if (x + 1 < w) visit(i + 1)
      if (i >= w) visit(i - w)
      if (i + w < w * h) visit(i + w)
    }
  }
}
