import { type ArtworkRevision, AssetFileMetadata, type ColorSpace, type UploadId } from '@mpb/artwork-core'
import { type ComponentKey, Decimals, type Dimension2D, FileFormat } from '@mpb/shared'
import { ArtworkUploadPayload } from '@mpb/storefront-api'
import { type BlobLinks, BrowserPickedFile } from '@mpb/ui-files'
import { DropZoneRegistry } from '@mpb/ui-kit'
import { formatFileSize } from './formatting.ts'

/** Drop-zone registry of picked artwork files: the delegated browser listener (`BrowserGlue.installArtworkFileBridge`)
 * dispatches drag-and-drop and file-picker events into the upload zones by zone id.
 */
export const FileDropRegistry = new DropZoneRegistry<BrowserPickedFile>()

const escapeXml = (s: string): string => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
const utf8 = (text: string) => new TextEncoder().encode(text)

/** A self-contained SVG print proof (crop marks, bleed box, trim box and technical readout): the placeholder shown for
 * files the browser cannot display (or link), and the content of the demo sample files.
 */
export function generateProofSvg(proof: {
  fileName: string
  subtitle: string
  accentHex: string
  trimSize: Dimension2D
  dpi: number
  colorSpace: ColorSpace
  bleedMm: number
}): string {
  const font = 'font-family="system-ui,-apple-system,sans-serif"'
  const mark = (x1: number, y1: number, x2: number, y2: number) =>
    `<line x1="${x1}" y1="${y1}" x2="${x2}" y2="${y2}" stroke="#0F172A" stroke-width="1"/>`
  const swatch = (x: number, fill: string, stroke = '') =>
    `<rect x="${x}" y="294" width="44" height="16" rx="3" fill="${fill}"${stroke}/>`
  const width = Decimals.round(proof.trimSize.width, 0)
  const height = Decimals.round(proof.trimSize.height, 0)
  return `<svg xmlns="http://www.w3.org/2000/svg" width="640" height="420" viewBox="0 0 640 420">
  <rect width="640" height="420" fill="#F1F5F9"/>
  <rect x="44" y="34" width="552" height="352" fill="#FFFFFF" stroke="#CBD5E1" stroke-width="1.5" stroke-dasharray="6 4"/>
  <rect x="64" y="54" width="512" height="312" fill="#FFFFFF" stroke="#0F172A" stroke-width="1.5"/>
  ${mark(64, 24, 64, 46)}
  ${mark(34, 54, 56, 54)}
  ${mark(576, 24, 576, 46)}
  ${mark(584, 54, 606, 54)}
  ${mark(64, 374, 64, 396)}
  ${mark(34, 366, 56, 366)}
  ${mark(576, 374, 576, 396)}
  ${mark(584, 366, 606, 366)}
  <rect x="64" y="54" width="512" height="72" fill="${proof.accentHex}"/>
  <text x="92" y="96" ${font} font-size="20" font-weight="700" fill="#FFFFFF">${escapeXml(proof.fileName.slice(0, 42))}</text>
  <text x="92" y="158" ${font} font-size="14" font-weight="600" fill="#1E293B">${escapeXml(proof.subtitle.slice(0, 54))}</text>
  <rect x="92" y="184" width="456" height="84" rx="8" fill="#F8FAFC" stroke="#E2E8F0"/>
  <text x="112" y="214" font-family="monospace" font-size="13" fill="#334155">TRIM: ${width} × ${height} mm   |   BLEED: ${proof.bleedMm} mm</text>
  <text x="112" y="242" font-family="monospace" font-size="13" fill="#334155">RESOLUTION: ${proof.dpi} DPI   |   COLOR: ${proof.colorSpace}</text>
  ${swatch(92, '#00AEEF')}
  ${swatch(142, '#EC008C')}
  ${swatch(192, '#FFF200', ' stroke="#CBD5E1"')}
  ${swatch(242, '#111827')}
  <text x="92" y="338" ${font} font-size="11" fill="#64748B">PRINTCRAFT PROOF · SOLID = TRIM BOX · DASHED = BLEED</text>
</svg>`
}

/** The proof placeholder of a revision, as an inline image. */
function proofImage(rev: ArtworkRevision): string {
  const { fileName, original } = rev.file
  const svg = generateProofSvg({
    fileName,
    subtitle: `${formatFileSize(original.size)} · ${original.format.toUpperCase()}`,
    accentHex: '#4F46E5',
    trimSize: rev.extractedSpecs.trimSize,
    dpi: rev.extractedSpecs.resolutionDpi,
    colorSpace: rev.extractedSpecs.colorSpace,
    bleedMm: Math.trunc(rev.extractedSpecs.bleed.toNumber()),
  })
  return `data:${FileFormat.mimeType('svg')};base64,${btoa(String.fromCharCode(...utf8(svg)))}`
}

/** Builds the artwork submission for a finished upload, with print specs inferred from the picked file (real DPI from
 * pixel dimensions when known, otherwise from naming conventions such as `cmyk` / `draft` / `nobleed`).
 */
export function toUploadPayload(
  file: BrowserPickedFile,
  upload: UploadId,
  expectedTrim: Dimension2D,
  expectedPages?: number,
): ArtworkUploadPayload {
  const name = file.fileName.toLowerCase()
  const named = (...hints: string[]) => hints.some(h => name.includes(h))

  const resolutionDpi = (): number => {
    const { width: pw, height: ph } = file.pixels ?? { width: 0, height: 0 }
    if (pw <= 0 || ph <= 0) return named('lowres', 'draft', 'web') ? 150 : 300
    const inches = (mm: Dimension2D['width']) => Math.max(0.5, mm.toNumber() / 25.4)
    const [w, h] = [inches(expectedTrim.width), inches(expectedTrim.height)]
    // The image may be rotated against the trim size.
    const dpi = Math.max(Math.min(pw / w, ph / h), Math.min(ph / w, pw / h))
    return Math.max(72, Math.min(600, Math.round(dpi)))
  }
  const colorSpace = (): ColorSpace => {
    if (named('cmyk', 'print', 'press')) return 'CMYK'
    return BrowserPickedFile.isImage(file) || named('rgb', 'web') ? 'RGB' : 'CMYK'
  }
  return ArtworkUploadPayload.make({
    file: { original: upload },
    resolutionDpi: resolutionDpi(),
    bleedMm: named('nobleed', 'draft') ? 0 : 3,
    colorSpace: colorSpace(),
    pageCount: expectedPages,
    hasUnflattenedTransparency: named('draft'),
  })
}

/** A press-ready sample PDF for one-click demo testing. */
export function demoPrintReadyFile(componentKey: ComponentKey, trimSize: Dimension2D): BrowserPickedFile {
  const points = (mm: Dimension2D['width']) => Decimals.round(mm.times(72).dividedBy('25.4'), 0)
  const pdf = `%PDF-1.4
1 0 obj <</Type /Catalog /Pages 2 0 R>> endobj
2 0 obj <</Type /Pages /Kids [3 0 R] /Count 1>> endobj
3 0 obj <</Type /Page /Parent 2 0 R /MediaBox [0 0 ${points(trimSize.width)} ${points(trimSize.height)}]>> endobj
trailer <</Root 1 0 R>>
%%EOF
`
  const name = `${componentKey.toLowerCase()}-press-ready-cmyk.pdf`
  return BrowserPickedFile.inMemory(name, utf8(pdf), FileFormat.mimeType('pdf'))
}

/** A low-DPI RGB draft (an SVG proof) to demonstrate preflight warnings / failures. */
export function demoDraftRgbFile(componentKey: ComponentKey, trimSize: Dimension2D): BrowserPickedFile {
  const fileName = `${componentKey.toLowerCase()}-web-draft-rgb.svg`
  const svg = generateProofSvg({
    fileName,
    subtitle: 'Web Draft RGB · 150 DPI · 0mm bleed (Preflight Check)',
    accentHex: '#D97706',
    trimSize,
    dpi: 150,
    colorSpace: 'RGB',
    bleedMm: 0,
  })
  return BrowserPickedFile.inMemory(fileName, utf8(svg), FileFormat.mimeType('svg'))
}

/** Formats a browser can show in an `<img>` (TIFF, PDF, EPS, PSD cannot). */
const BROWSER_IMAGES: readonly FileFormat[] = ['png', 'jpeg', 'webp', 'svg']

/** A URL as an `<img>` / `<iframe>` source, when it is one the page may load (`blob:`, http(s), same-origin path). */
export const imageSrcFor = (url: string): string | undefined =>
  /^(blob:|https?:\/\/|\/(?!\/))/.test(url) ? url : undefined

/** The thumbnail / preview image of a revision: its linked preview (or original) when the browser can show it, otherwise
 * the generated proof placeholder.
 */
export function previewImage(rev: ArtworkRevision, links: BlobLinks): string {
  const shown = AssetFileMetadata.previewOrOriginal(rev.file)
  const url = BROWSER_IMAGES.includes(shown.format) ? links.url(shown.key) : undefined
  return (url && imageSrcFor(url)) ?? proofImage(rev)
}
