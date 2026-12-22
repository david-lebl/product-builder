import { type Brand, type Newtype, stringType } from './newtype.ts'
import { err, ok } from './result.ts'

/** A lowercase `type/subtype` media type without parameters. */
export type MediaType = Brand<string, 'MediaType'>
const mediaType: Newtype<MediaType, string> = stringType<MediaType>(raw => {
  const normalized = raw.trim().toLowerCase().split(';')[0]!.trim()
  return /^[a-z0-9][a-z0-9!#$&^_.+-]*\/[a-z0-9][a-z0-9!#$&^_.+-]*$/.test(normalized)
    ? ok(normalized)
    : err(`Invalid media type: '${raw}'`)
})
export const MediaType = Object.assign(mediaType, {
  OctetStream: mediaType.unsafe('application/octet-stream'),
  Pdf: mediaType.unsafe('application/pdf'),
  Tiff: mediaType.unsafe('image/tiff'),
  Png: mediaType.unsafe('image/png'),
  Jpeg: mediaType.unsafe('image/jpeg'),
  Webp: mediaType.unsafe('image/webp'),
  Svg: mediaType.unsafe('image/svg+xml'),
  PostScript: mediaType.unsafe('application/postscript'),
  Photoshop: mediaType.unsafe('image/vnd.adobe.photoshop'),
})
