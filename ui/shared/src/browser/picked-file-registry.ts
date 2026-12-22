import { err, ok } from '@mpb/shared'
import { FileSlicer, PickedFileHandle, type UploadIssue } from '@mpb/ui-files'

type Picked = { handle: PickedFileHandle; file: File; previewUrl: string }

const byZone = new Map<string, Picked>()
let lastId = 0

const lookup = (handle: PickedFileHandle): File | undefined => [...byZone.values()].find(p => p.handle === handle)?.file

/** The `File`s the user picked, behind the [[PickedFileHandle]]s the UI carries, plus their local preview object URLs.
 * Each drop zone keeps only its latest file: picking another one in the same zone releases the previous file and
 * revokes its preview URL.
 */
export const PickedFileRegistry = {
  /** Registers `file` as `zoneId`'s current file; returns its handle and a `blob:` preview URL. */
  register(zoneId: string, file: File): { handle: PickedFileHandle; previewUrl: string } {
    const previous = byZone.get(zoneId)
    if (previous) URL.revokeObjectURL(previous.previewUrl)
    const picked = { handle: PickedFileHandle.of(++lastId), file, previewUrl: URL.createObjectURL(file) }
    byZone.set(zoneId, picked)
    return { handle: picked.handle, previewUrl: picked.previewUrl }
  },

  /** Reads picked files range by range with `File.slice(…).arrayBuffer()`, never the whole file at once. */
  slicer: FileSlicer.make(async (handle, offset, length) => {
    const unreadable = err<UploadIssue>({ _tag: 'Unreadable' })
    const file = lookup(handle)
    if (!file) return unreadable
    try {
      return ok(new Uint8Array(await file.slice(offset, offset + length).arrayBuffer()))
    } catch {
      return unreadable
    }
  }),
}
