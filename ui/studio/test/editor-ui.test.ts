import {
  CutGeometry,
  DesignAssetArea,
  DesignAssetRecord,
  DesignDocument,
  DesignElement,
  DesignFormat,
  DesignOps,
  DesignPage,
  type DesignProject,
  DesignStatus,
  DesignTemplates,
  type ElementContent,
  Placement,
  DesignProject as Project,
  VectorPath,
} from '@mpb/design-core'
import {
  type AsyncResult,
  ByteSize,
  CategoryId,
  CustomerId,
  DesignId,
  err,
  Instant,
  NonEmptyString,
  ok,
  Result,
  Sha256,
  Shopper,
} from '@mpb/shared'
import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  type AssetUploader,
  type ContourExtractor,
  type DesignSync,
  EditorBridge,
  type EditorController,
  type EditorResult,
  EditorShortcuts,
  EditorTheme,
  type LocalDesign,
} from '../src/index.ts'
import { boot, html, photo } from './harness.tsx'

const texts = (d: DesignDocument) =>
  DesignDocument.allElements(d).flatMap(e => (e.content._tag === 'Text' ? [e.content.text] : []))
const type = (ctrl: EditorController, text: string) =>
  ctrl.updateSelectedContent((c: ElementContent) => (c._tag === 'Text' ? { ...c, text } : c), 'text')
const frame = (ctrl: EditorController) => ctrl.selectedElements()[0]!.frame

afterEach(() => vi.useRealTimers())

describe('Visual Editor', () => {
  it('home screen lists templates and renders cleanly in EN and CS', async () => {
    const { ctrl } = await boot()
    const en = html(ctrl)
    ctrl.i18n.setLanguage('Cs')
    const cs = html(ctrl)
    expect(en).toContain('Design Studio')
    expect(en).toContain('Start a new design')
    expect(en).toContain('<svg') // live template previews
    expect(cs).toContain('Návrhové studio')
    expect(cs).toContain('Nový návrh')
  })

  it("launching for a configured product creates a design in the product's format and autosaves it", async () => {
    const format = DesignFormat.make(90, 50, { bleedMm: 2 })
    const { ctrl, store } = await boot({
      product: { kind: 'BusinessCard', categoryId: CategoryId.unsafe('cat-business-cards') },
      format,
      pageCount: 2,
      title: 'Business Cards',
    })
    await ctrl.createFromTemplate('bc-classic', 'BusinessCard')
    const saved = await store.list()
    const ui = html(ctrl)
    expect(ctrl.screen()).toBe('Editing')
    expect(ctrl.doc().format).toEqual(format)
    expect(ctrl.doc().pages).toHaveLength(2)
    expect(saved.map(d => d.project.name)).toEqual(['Business Cards'])
    for (const part of ['data-ve-canvas', 'data-ve-el=', 've-overlay']) expect(ui).toContain(part)
  })

  it('adding, editing, undo and redo work as single history steps', async () => {
    const { ctrl } = await boot()
    await ctrl.createFromTemplate(undefined, 'Poster')
    ctrl.addText('Heading')
    expect(ctrl.selection()).toHaveLength(1)
    type(ctrl, 'Hello')
    type(ctrl, 'Hello world')
    expect(texts(ctrl.doc())).toEqual(['Hello world'])
    ctrl.undo()
    expect(texts(ctrl.doc())).toEqual(['Heading']) // both keystrokes coalesced into one step
    ctrl.undo()
    expect(texts(ctrl.doc())).toEqual([])
    ctrl.redo()
    expect(texts(ctrl.doc())).toEqual(['Heading'])
  })

  it('pointer gestures move with snapping, resize via handles and commit once', async () => {
    const { ctrl } = await boot()
    await ctrl.createFromTemplate(undefined, 'Flyer')
    ctrl.addShape('Rectangle')
    const id = ctrl.selection()[0]!
    const start = frame(ctrl)
    const center = Placement.center(start)
    const target = { x: center.x + 10.3, y: center.y }
    ctrl.pointerDown({ _tag: 'Element', id }, center, false)
    const previews = ctrl.pointerMove(target, false, true)
    expect(previews).toHaveLength(1)
    expect(previews[0]!.current.x).toBeCloseTo(start.x + 10.3, 1)
    const before = ctrl.history().past.length
    ctrl.pointerUp(target, false, true)
    expect(ctrl.history().past).toHaveLength(before + 1) // nothing committed until pointer up
    const moved = frame(ctrl)
    expect(Math.abs(moved.x - (start.x + 10.3))).toBeLessThan(0.011)

    const corner = { x: moved.x + moved.width, y: moved.y + moved.height }
    ctrl.pointerDown({ _tag: 'ResizeHandle', handle: 'SE' }, corner, false)
    ctrl.pointerUp({ x: corner.x + 5, y: corner.y + 7 }, false, false)
    expect(Math.abs(frame(ctrl).width - (moved.width + 5))).toBeLessThan(0.01)
    expect(Math.abs(frame(ctrl).height - (moved.height + 7))).toBeLessThan(0.01)

    ctrl.pointerDown({ _tag: 'Background' }, { x: 1, y: 1 }, false)
    expect(ctrl.selection()).toEqual([])
  })

  it('photos land in empty slots, drop points pick the slot under the pointer', async () => {
    const asset = photo('img-a')
    const { ctrl } = await boot()
    await ctrl.createFromTemplate('photobook-classic', 'PhotoBook')
    const page = ctrl.doc().pages[3]! // Grid4 page
    ctrl.selectPage(page.id)
    const target = page.elements.filter(DesignElement.isImage)[3]!
    ctrl.addPhoto(asset, 'blob:a', Placement.center(target.frame))
    const placed = DesignPage.element(ctrl.currentPage(), target.id)!
    expect(placed.content).toMatchObject({ _tag: 'Image', asset: asset.id })
    expect(ctrl.assetUrls()[asset.id]).toBe('blob:a')
    expect(html(ctrl)).toContain('blob:a')
  })

  it('keyboard shortcuts map to commands', () => {
    expect(EditorShortcuts.resolve('z', true, false)).toEqual({ _tag: 'Undo' })
    expect(EditorShortcuts.resolve('Z', true, true)).toEqual({ _tag: 'Redo' })
    expect(EditorShortcuts.resolve('ArrowLeft', false, true)).toEqual({ _tag: 'Nudge', dx: -10, dy: 0 })
    expect(EditorShortcuts.resolve('Delete', false, false)).toEqual({ _tag: 'Delete' })
    expect(EditorShortcuts.resolve('q', false, false)).toBeUndefined()
  })

  it('completing hands the host a proof and preflight summary', async () => {
    let result: EditorResult | undefined
    const onComplete = (r: EditorResult) => {
      result = r
    }
    const { ctrl } = await boot({ product: { kind: 'WallCalendar' } }, { onComplete }, 'Cs')
    await ctrl.createFromTemplate('wall-calendar-photo', 'WallCalendar')
    await ctrl.openReview()
    expect(html(ctrl)).toContain('Zkontrolujte svůj návrh')
    await ctrl.complete()
    expect(result?.proofDataUrl).toMatch(/^data:image\/svg\+xml;base64,/)
    expect(result?.project.document.pages).toHaveLength(13)
    expect(result?.issues.map(i => i.kind)).toContainEqual({ _tag: 'EmptyPhotoSlot' })
  })

  it('reopening a stored design restores it, inspector renders for every element kind', async () => {
    const { ctrl, store } = await boot()
    await ctrl.createFromTemplate('desk-calendar', 'DeskCalendar')
    ctrl.addClipart('Heart')
    ctrl.addShape('Ellipse')
    await ctrl.saveNow()
    const doc = ctrl.doc()
    const id = ctrl.session()!.id
    expect((await store.load(id))?.project.document).toEqual(doc)
    const renders = [doc.pages[1]!, doc.pages[0]!].flatMap(page =>
      page.elements.map(el => {
        ctrl.selectPage(page.id)
        ctrl.select([el.id])
        return html(ctrl)
      }),
    )
    expect(renders.some(r => r.includes('ve-textarea') || r.includes('Month grid'))).toBe(true)

    await ctrl.goHome()
    expect(html(ctrl)).toContain('My designs')
    await ctrl.openDesign(id)
    expect(ctrl.doc()).toEqual(doc)
  })

  it('editor stylesheet covers the workspace and responsive breakpoints', () => {
    const parts = ['.ve-canvas', '.ve-handle-rotate', '@media (max-width:640px)']
    for (const part of [...parts, '.ve-auto-cta', '.ve-auto-box', '.ve-page-wrap-cut'])
      expect(EditorTheme.css).toContain(part)
  })

  it('sticker cut panel, auto-contour tracing and cut preview render cleanly in EN and CS', async () => {
    // Synthetic 80×80 px alpha mask (1 px/mm) with a centered 40×40 mm opaque square.
    const alpha = Uint8Array.from({ length: 80 * 80 }, (_, i) => {
      const x = i % 80
      const y = Math.floor(i / 80)
      return x >= 20 && x < 60 && y >= 20 && y < 60 ? 255 : 0
    })
    const contourExtractor: ContourExtractor = {
      extractMask: async doc => ({ width: 80, height: 80, alpha, boundsMm: DesignFormat.trimBox(doc.format) }),
    }
    const { ctrl } = await boot({}, { contourExtractor })
    await ctrl.createFromTemplate('sticker-circle-badge', 'Sticker')
    expect(ctrl.panel()).toBe('Cut')
    const cutEn = html(ctrl)
    expect(cutEn).toContain('Auto-contour from artwork')
    expect(cutEn).toContain('Standard shape')

    await ctrl.enableAutoContour()
    expect(ctrl.autoContourStatus()).toEqual({ _tag: 'Ready', islandCount: 1, holeCount: 0, hasTransparency: true })
    const path1 = CutGeometry.resolvePath(ctrl.doc().format)!
    await ctrl.updateAutoContour(c => ({ ...c, offsetMm: 5 }), { coalesce: 'ac-offset' })
    const path2 = CutGeometry.resolvePath(ctrl.doc().format)!
    expect(VectorPath.isEmpty(path1) || VectorPath.isEmpty(path2)).toBe(false)
    expect(CutGeometry.area(path2.contours[0]!)).toBeGreaterThan(CutGeometry.area(path1.contours[0]!))

    ctrl.togglePreviewCut()
    expect(html(ctrl)).toContain('ve-page-wrap-cut')
    ctrl.i18n.setLanguage('Cs')
    const cutCs = html(ctrl)
    expect(cutCs).toContain('Tvar výseku')
    expect(cutCs).toContain('Přepočítat obrys')
    await ctrl.openReview()
    const review = html(ctrl)
    expect(review).toContain('data-ve-download-preview')
    expect(review).not.toContain('sticker-cutcontour.svg')
  })

  it('server sync pushes designs on save and pulls designs created on another device', async () => {
    const { sync, server } = fakeServer(remoteDesign)
    const { ctrl } = await boot({}, { sync, customerId: CustomerId.unsafe('c-1') })
    expect(ctrl.designs().map(d => d.project.id)).toEqual([remoteDesign.id])
    await ctrl.openDesign(remoteDesign.id)
    ctrl.rename('Edited on Tablet')
    await ctrl.saveNow()
    expect(server.get(remoteDesign.id)).toMatchObject({ name: 'Edited on Tablet', revision: 4 })
  })

  it('background asset uploader uploads used photos only and lets a complete design through', async () => {
    const uploaded: string[] = []
    const { a1, a2, uploader } = uploads(id => {
      uploaded.push(id)
      return true
    })
    let result: EditorResult | undefined
    const { ctrl } = await boot(
      {},
      {
        assetUploader: uploader,
        onComplete: r => {
          result = r
        },
      },
    )
    await ctrl.createFromTemplate('poster-photo', 'Poster')
    ctrl.addPhoto(a1, 'blob:1') // lands in the empty photo slot
    ctrl.commit(d => DesignOps.addAsset(d, a2)) // library only
    await ctrl.uploadPendingUsedAssets(true)
    expect(uploaded).toEqual([a1.id])
    expect(DesignDocument.asset(ctrl.doc(), a1.id)?.storage._tag).toBe('Uploaded')
    expect(DesignDocument.asset(ctrl.doc(), a2.id)?.storage._tag).toBe('DeviceOnly')
    expect(ctrl.uploadStatus()).toEqual({ _tag: 'Synced' })
    await ctrl.complete()
    expect(result).toBeDefined()
  })
})

const remoteDesign: DesignProject = {
  id: DesignId.unsafe('design-remote-1'),
  name: 'From Laptop',
  owner: Shopper.Customer(CustomerId.unsafe('c-1')),
  document: DesignTemplates.instantiate(DesignTemplates.find('bc-classic')!, { language: 'En', year: 2027 }),
  revision: 3,
  status: DesignStatus.Draft,
  createdAt: Instant.unsafe('2026-12-08T10:00:00Z'),
  updatedAt: Instant.unsafe('2026-12-08T10:00:00Z'),
}

/** A design server; `gate` can hold a push back before it is answered. */
function fakeServer(initial: DesignProject, gate: () => Promise<void> = async () => {}) {
  const server = new Map([[initial.id, initial]])
  const sync: DesignSync = {
    push: async ({ project, syncedRevision }: LocalDesign) => {
      await gate()
      const current = server.get(project.id)
      if (current && syncedRevision !== undefined && syncedRevision !== current.revision)
        return ok({ _tag: 'Conflict' as const, remote: current })
      const stored = { ...project, revision: (current?.revision ?? 0) + 1 }
      server.set(project.id, stored)
      return ok({ _tag: 'Synced' as const, project: stored })
    },
    list: async () => ok([...server.values()].map(Project.summary)),
    pull: async id => {
      const found = server.get(id)
      return found ? ok(found) : err({ _tag: 'NotFound' as const, id })
    },
    delete: async id => {
      server.delete(id)
      return ok()
    },
  }
  return { server, sync }
}

/** Two photos with digests, and an uploader whose uploads succeed while `accept` says so. */
function uploads(accept: (id: string) => boolean) {
  const asset = (content: string, fileName: string) => {
    const sha256 = Sha256.ofText(content)
    const id = DesignAssetRecord.idForSha256(sha256)
    return photo(id, { fileName, mimeType: 'image/png', pixelWidth: 1600, pixelHeight: 1200, sizeBytes: 4096, sha256 })
  }
  const uploader: AssetUploader = {
    check: async () => ok({}),
    upload: async (a): AsyncResult<DesignAssetRecord, string> => {
      if (!accept(a.id)) return err('refused')
      const sha256 = Sha256.ofText('used-photo-1')
      return ok({
        id: a.id,
        sha256,
        storageKey: Result.orThrow(DesignAssetArea.assetKey(sha256)),
        fileName: NonEmptyString.unsafe(a.fileName),
        format: 'png',
        pixelWidth: a.pixelWidth,
        pixelHeight: a.pixelHeight,
        size: ByteSize.bytes(a.sizeBytes),
        createdAt: Instant.fromMillis(0),
      })
    },
  }
  return { a1: asset('used-photo-1', 'used.png'), a2: asset('unused-photo-2', 'unused.png'), uploader }
}

describe('saving', () => {
  it('keeps both versions when the design changed on another device', async () => {
    const { sync, server } = fakeServer(remoteDesign)
    const { ctrl, store } = await boot({ designId: remoteDesign.id }, { sync })
    server.set(remoteDesign.id, { ...remoteDesign, name: 'From Phone', revision: 7 })
    ctrl.rename('Mine')
    await ctrl.saveNow()
    expect((await store.load(remoteDesign.id))?.project.name).toBe('From Phone')
    expect(ctrl.session()).toMatchObject({ name: 'Mine (conflict)', revision: 1 })
    expect(ctrl.toast.message()).toBe('ve-toast-sync-conflict')
    await ctrl.saveNow()
    expect(server.get(ctrl.session()!.id)?.name).toBe('Mine (conflict)')
  })

  it('edits made during a slow push neither conflict nor get lost', async () => {
    let release = () => {}
    const { sync, server } = fakeServer(remoteDesign, () => new Promise(resolve => (release = resolve)))
    const { ctrl } = await boot({ designId: remoteDesign.id }, { sync })
    ctrl.rename('First')
    const first = ctrl.saveNow()
    await vi.waitFor(() => expect(ctrl.saveStatus()._tag).toBe('Saving'))
    await new Promise(resolve => setTimeout(resolve))
    ctrl.rename('Second')
    const second = ctrl.saveNow()
    release()
    await first
    expect(ctrl.session()?.name).toBe('Second')
    expect(ctrl.toast.message()).toBeUndefined()
    await new Promise(resolve => setTimeout(resolve))
    release()
    await second
    expect(server.get(remoteDesign.id)).toMatchObject({ name: 'Second', revision: 5 })
  })

  it('an unreachable server leaves the design on this device and reports the failure', async () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
    const down = async () => {
      throw new Error('offline')
    }
    const { ctrl, store } = await boot({}, { sync: { push: down, list: down, pull: down, delete: down } })
    await ctrl.createFromTemplate('bc-classic', 'BusinessCard')
    expect(ctrl.saveStatus()._tag).toBe('Failed')
    expect(await store.list()).toHaveLength(1)
    expect(html(ctrl)).toContain('Saving failed')
    warn.mockRestore()
  })

  it('autosaves shortly after the last edit', async () => {
    const { ctrl, store } = await boot()
    await ctrl.createFromTemplate(undefined, 'Flyer')
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    ctrl.addText('Body')
    expect(ctrl.saveStatus()._tag).toBe('Dirty')
    await vi.advanceTimersByTimeAsync(899)
    expect(ctrl.saveStatus()._tag).toBe('Dirty')
    await vi.advanceTimersByTimeAsync(1)
    expect(ctrl.saveStatus()._tag).toBe('Saved')
    expect((await store.list())[0]!.project.document).toEqual(ctrl.doc())
  })
})

it('a photo that cannot be uploaded blocks completing until a retry succeeds', async () => {
  let online = false
  const { a1, uploader } = uploads(() => online)
  const onComplete = vi.fn()
  const { ctrl } = await boot({}, { assetUploader: uploader, onComplete })
  await ctrl.createFromTemplate('poster-photo', 'Poster')
  ctrl.addPhoto(a1, 'blob:1')
  await ctrl.complete()
  expect(onComplete).not.toHaveBeenCalled()
  expect(ctrl.toast.message()).toBe('ve-toast-asset-upload-required')
  expect(html(ctrl)).toContain('1 photo(s) failed to upload')
  online = true
  await ctrl.retryFailedAssetUploads()
  await ctrl.complete()
  expect(onComplete).toHaveBeenCalledOnce()
})

it('the bridge only forgets the controller that is attached', async () => {
  const { ctrl: a } = await boot()
  const { ctrl: b } = await boot()
  EditorBridge.attach(a)
  EditorBridge.attach(b)
  EditorBridge.detach(a)
  expect(EditorBridge.current()).toBe(b)
  EditorBridge.detach(b)
  expect(EditorBridge.current()).toBeUndefined()
})
