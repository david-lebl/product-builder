import { z } from 'zod'
import { MediaType } from './media-type.ts'
import { err, ok, type Result } from './result.ts'

/** File formats the platform can recognise from their leading bytes (never from the client's MIME claim). Which of
 * them are accepted is configuration (`ArtworkStoragePolicy`); a format missing here can never be accepted.
 */
const schema = z.enum(['pdf', 'tiff', 'png', 'jpeg', 'webp', 'svg', 'eps', 'psd'])
export type FileFormat = z.infer<typeof schema>

type Info = {
  /** The canonical media type we store and serve, so a client cannot make us serve e.g. `text/html`. */
  readonly mediaType: MediaType
  readonly extension: string
  /** May be displayed inline when served with this exact type. */
  readonly inlineSafe: boolean
}

const infos: Record<FileFormat, Info> = {
  pdf: { mediaType: MediaType.Pdf, extension: 'pdf', inlineSafe: true },
  tiff: { mediaType: MediaType.Tiff, extension: 'tif', inlineSafe: false },
  png: { mediaType: MediaType.Png, extension: 'png', inlineSafe: true },
  jpeg: { mediaType: MediaType.Jpeg, extension: 'jpg', inlineSafe: true },
  webp: { mediaType: MediaType.Webp, extension: 'webp', inlineSafe: true },
  // Scriptable, so it is content-checked on ingest and never served inline.
  svg: { mediaType: MediaType.Svg, extension: 'svg', inlineSafe: false },
  eps: { mediaType: MediaType.PostScript, extension: 'eps', inlineSafe: false },
  psd: { mediaType: MediaType.Photoshop, extension: 'psd', inlineSafe: false },
}

const aliases: Record<string, FileFormat> = { jpg: 'jpeg', tif: 'tiff', ps: 'eps' }

/** Bytes [[FileFormat.sniff]] needs to recognise every format. */
const SNIFF_BYTES = 4096

const latin1 = (bytes: Uint8Array): string => {
  let s = ''
  for (const b of bytes) s += String.fromCharCode(b)
  return s
}

const looksLikeSvg = (bytes: Uint8Array): boolean => {
  const head = new TextDecoder().decode(bytes.subarray(0, SNIFF_BYTES)).trim().toLowerCase()
  return ['<svg', '<?xml', '<!--', '<!doctype svg'].some(p => head.startsWith(p)) && head.includes('<svg')
}

// Attribute checks only look inside tags (`<…>`): escaped user text (`&lt;`) never matches them.
const scriptPatterns: [RegExp, string][] = [
  [/<script/, 'contains a <script> element'],
  [/<!entity/, 'declares XML entities'],
  [/<(iframe|embed|object)[\s>/]/, 'embeds external documents'],
  [/<[a-z][^>]*javascript:/, 'contains a javascript: URL'],
  [/<[a-z][^>]*[\s/"']on[a-z]+\s*=/, 'contains an inline event handler'],
  [/<[a-z][^>]*=\s*["']?\s*data:text\//, 'references a text/html data URL'],
]

export const FileFormat = Object.assign(schema, {
  values: schema.options as readonly FileFormat[],
  info: (f: FileFormat): Info => infos[f],
  mimeType: (f: FileFormat): string => infos[f].mediaType,
  SniffBytes: SNIFF_BYTES,
  fromId: (raw: string): FileFormat | undefined => {
    const id = raw.trim().toLowerCase()
    return aliases[id] ?? schema.options.find(o => o === id)
  },
  fromMediaType: (m: MediaType): FileFormat | undefined => schema.options.find(f => infos[f].mediaType === m),
  /** Detects the format from magic bytes; `undefined` = unknown. */
  sniff: (bytes: Uint8Array): FileFormat | undefined => {
    const at = (offset: number, ...sig: number[]) => sig.every((b, i) => bytes[offset + i] === b)
    const ascii = (offset: number, s: string) => at(offset, ...Array.from(s, c => c.charCodeAt(0)))
    if (at(0, 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)) return 'png'
    if (at(0, 0xff, 0xd8, 0xff)) return 'jpeg'
    if (ascii(0, 'II*\0') || ascii(0, 'MM\0*')) return 'tiff'
    if (ascii(0, 'RIFF') && ascii(8, 'WEBP')) return 'webp'
    if (ascii(0, '8BPS')) return 'psd'
    if (ascii(0, '%!PS-Adobe') || at(0, 0xc5, 0xd0, 0xd3, 0xc6)) return 'eps'
    // PDF readers accept the header anywhere in the first 1 KiB.
    if (latin1(bytes.subarray(0, 1024)).includes('%PDF-')) return 'pdf'
    if (looksLikeSvg(bytes)) return 'svg'
    return undefined
  },
  /** Rejects SVG documents that could execute script when opened directly (defence in depth: blobs are also served as
   * attachments with a sandboxing CSP).
   */
  checkSvgSafety: (bytes: Uint8Array): Result<void, string> => {
    const text = new TextDecoder().decode(bytes).toLowerCase()
    const hit = scriptPatterns.find(([re]) => re.test(text))
    return hit ? err(hit[1]) : ok()
  },
})
