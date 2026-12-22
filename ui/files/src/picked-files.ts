import { type AsyncResult, type Brand, ByteSize, err, NonEmptyString, ok, Result } from '@mpb/shared'
import type { UploadIssue } from './upload-issue.ts'

/** Opaque reference to a file the browser glue holds on to (a `File` registered when the user picked it), so the UI can
 * carry it around and the [[FileSlicer]] can later read its bytes range by range.
 */
export type PickedFileHandle = Brand<number, 'PickedFileHandle'>
export const PickedFileHandle = { of: (raw: number): PickedFileHandle => raw as PickedFileHandle }

/** Where the bytes of a file to upload come from. */
export type UploadSource =
  /** Bytes already in memory (demo files, Design Studio proofs, tests). */
  | { _tag: 'InMemory'; bytes: Uint8Array<ArrayBuffer> }
  /** A file the user picked in the browser; its bytes are only read part by part while uploading. */
  | { _tag: 'Picked'; handle: PickedFileHandle }

/** Pixel dimensions of a picked raster image (used to infer its print resolution). */
export type PixelSize = { width: number; height: number }

/** A file the user picked (drag & drop, file picker, demo preset): a description plus an [[UploadSource]], never its
 * bytes as a whole or a `data:` URL.
 */
export type BrowserPickedFile = {
  fileName: string
  /** Exact size, announced to the server before any byte is sent. */
  size: ByteSize
  /** The browser's guess (display & spec inference only; the server detects the real format from the content). */
  mediaTypeHint?: string | undefined
  pixels?: PixelSize | undefined
  /** A browser-local URL (`blob:`) showing the file instantly while it uploads. */
  localPreviewUrl?: string | undefined
  source: UploadSource
}

export const BrowserPickedFile = {
  isImage: (f: BrowserPickedFile): boolean => f.mediaTypeHint?.startsWith('image/') ?? false,
  /** The name announced when uploading the file (`"upload"` for a nameless one). */
  uploadName: (f: BrowserPickedFile): NonEmptyString =>
    Result.getOrElse(NonEmptyString.of(f.fileName), NonEmptyString.unsafe('upload')),
  /** A file whose bytes are already in memory. */
  inMemory: (fileName: string, bytes: Uint8Array<ArrayBuffer>, mediaTypeHint?: string): BrowserPickedFile => ({
    fileName,
    size: ByteSize.bytes(bytes.length),
    mediaTypeHint,
    source: { _tag: 'InMemory', bytes },
  }),
}

/** Reads byte ranges of an [[UploadSource]]: one upload part at a time, never the whole file at once. */
export type FileSlicer = {
  /** The `length` bytes of `source` starting at `offset`; `Unreadable` when they cannot be read. */
  slice(source: UploadSource, offset: number, length: number): AsyncResult<Uint8Array<ArrayBuffer>, UploadIssue>
}

const unreadable = err<UploadIssue>({ _tag: 'Unreadable' })

/** Slices in-memory sources itself and reads picked files with `readPicked` (the browser glue's `File.slice`). */
const slicer = (
  readPicked: (
    handle: PickedFileHandle,
    offset: number,
    length: number,
  ) => AsyncResult<Uint8Array<ArrayBuffer>, UploadIssue>,
): FileSlicer => ({
  slice: async (source, offset, length) => {
    if (source._tag === 'Picked') return readPicked(source.handle, offset, length)
    const { bytes } = source
    if (offset < 0 || length < 0 || offset + length > bytes.length) return unreadable
    return ok(bytes.subarray(offset, offset + length))
  },
})

export const FileSlicer = {
  make: slicer,
  /** For hosts without picked files (Node, tests): only in-memory sources are readable. */
  inMemory: slicer(async () => unreadable),
}
