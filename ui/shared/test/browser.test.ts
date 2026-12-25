import { SessionToken } from '@mpb/identity-core'
import { BlobKey, ByteSize, Bytes, MediaType, Result } from '@mpb/shared'
import type { BrowserPickedFile } from '@mpb/ui-files'
import { idle, SplitRatio } from '@mpb/ui-kit'
import { beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { BrowserGlue, createBrowserBlobStore, FileDropRegistry, PickedFileRegistry } from '../src/index.ts'

// jsdom has neither object URLs nor layout.
let urls = 0
const revoked: string[] = []
beforeAll(() => {
  URL.createObjectURL = () => `blob:test/${++urls}`
  URL.revokeObjectURL = url => void revoked.push(url)
  localStorage.setItem(`${BrowserGlue.SplitRatioStoragePrefix}orders`, '40')
  localStorage.setItem(`${BrowserGlue.SplitRatioStoragePrefix}broken`, 'NaN')
  BrowserGlue.installMasterDetailSplitter()
  BrowserGlue.installArtworkFileBridge()
})
beforeEach(() => {
  revoked.length = 0
  document.body.innerHTML = ''
})

const text = (value: string) => new TextEncoder().encode(value)

describe('createBrowserBlobStore', () => {
  const a = BlobKey.unsafe('a/1')
  const b = BlobKey.unsafe('b/1')
  const read = async (store: ReturnType<typeof createBrowserBlobStore>, key: BlobKey) => {
    const opened = await store.open(key)
    if (!opened.ok || !opened.value) return undefined
    return new TextDecoder().decode(await Bytes.collect(opened.value.body))
  }

  it('links stored objects and revokes the links of replaced and deleted ones', async () => {
    const store = createBrowserBlobStore()
    expect(await store.put(a, MediaType.unsafe('text/plain'), Bytes.streamOf(text('one')))).toMatchObject({
      ok: true,
      value: { size: 3 },
    })
    const first = store.url(a)!
    expect(first).toMatch(/^blob:/)
    await store.put(a, MediaType.unsafe('text/plain'), Bytes.streamOf(text('two')))
    expect(revoked).toEqual([first])
    expect(await read(store, a)).toBe('two')
    await store.delete(a)
    expect(store.url(a)).toBeUndefined()
    expect(revoked).toHaveLength(2)
  })

  it('copies and moves, re-typing on a move', async () => {
    const store = createBrowserBlobStore()
    await store.put(a, MediaType.unsafe('text/plain'), Bytes.streamOf(text('x')))
    await store.copy(a, b)
    expect([await read(store, a), await read(store, b)]).toEqual(['x', 'x'])
    await store.delete(b)
    expect(await store.move(a, b, MediaType.unsafe('image/png'))).toMatchObject({
      ok: true,
      value: { contentType: 'image/png' },
    })
    expect(store.url(a)).toBeUndefined()
    expect(await read(store, b)).toBe('x')
    // Moving an object onto itself keeps it.
    await store.move(b, b, MediaType.unsafe('image/png'))
    expect(await read(store, b)).toBe('x')
    expect(await store.copy(a, b)).toEqual({ ok: false, error: { _tag: 'NotFound', key: a } })
  })
})

describe('PickedFileRegistry', () => {
  it('reads ranges of the current file of a zone and lets go of the previous one', async () => {
    const first = PickedFileRegistry.register('z', new File(['hello world'], 'a.txt'))
    const range = (handle: typeof first.handle) =>
      PickedFileRegistry.slicer.slice({ _tag: 'Picked', handle }, 6, ByteSize.bytes(5))
    const read = await range(first.handle)
    expect(new TextDecoder().decode(Result.toOption(read))).toBe('world')
    PickedFileRegistry.register('z', new File(['next'], 'b.txt'))
    expect(revoked).toEqual([first.previewUrl])
    expect(await range(first.handle)).toEqual({ ok: false, error: { _tag: 'Unreadable' } })
  })
})

describe('artwork file bridge', () => {
  const zone = (attributes = '') => {
    document.body.innerHTML = `<div data-mp-dropzone="zone-1" ${attributes}><span id="inner">drop</span></div>`
    return document.getElementById('inner')!
  }
  const drop = (target: Element, file: File) => {
    const ev = new Event('drop', { bubbles: true, cancelable: true })
    Object.assign(ev, { dataTransfer: { files: [file] } })
    target.dispatchEvent(ev)
    return ev
  }

  it('hands a dropped file to its zone, described but not read', async () => {
    const picked: BrowserPickedFile[] = []
    FileDropRegistry.register('zone-1', f => void picked.push(f))
    const ev = drop(zone(), new File(['%PDF'], 'Card.PDF'))
    await idle()
    expect(ev.defaultPrevented).toBe(true)
    expect(picked).toEqual([
      expect.objectContaining({ fileName: 'Card.PDF', size: 4, mediaTypeHint: 'application/pdf', pixels: undefined }),
    ])
    expect(picked[0]?.source._tag).toBe('Picked')
  })

  it('ignores disabled zones and highlights enabled ones while dragging', async () => {
    const handler = vi.fn()
    FileDropRegistry.register('zone-1', handler)
    drop(zone('data-mp-dropzone-disabled="true"'), new File(['x'], 'a.pdf'))
    await idle()
    expect(handler).not.toHaveBeenCalled()
    const inner = zone()
    inner.dispatchEvent(new Event('dragover', { bubbles: true, cancelable: true }))
    expect(inner.parentElement?.className).toBe('mp-dropzone-active')
    inner.dispatchEvent(new Event('dragleave', { bubbles: true }))
    expect(inner.parentElement?.className).toBe('')
  })
})

describe('master-detail splitter', () => {
  const table = () => {
    document.body.innerHTML = `
      <div data-mp-dt-split-root><div data-mp-dt-master></div><div data-mp-dt-splitter="orders"><i></i></div></div>`
    const root = document.querySelector<HTMLElement>('[data-mp-dt-split-root]')!
    root.getBoundingClientRect = () => new DOMRect(100, 0, 1000, 500)
    return { handle: document.querySelector('i')!, master: document.querySelector<HTMLElement>('[data-mp-dt-master]')! }
  }
  const pointer = (type: string, target: EventTarget, clientX = 0) =>
    target.dispatchEvent(new MouseEvent(type, { bubbles: true, cancelable: true, clientX }))
  const saved = () => localStorage.getItem(`${BrowserGlue.SplitRatioStoragePrefix}orders`)

  it('restores saved ratios, ignoring broken ones', () => {
    expect(SplitRatio.current('orders')).toBe(40)
    expect(SplitRatio.current('broken')).toBe(SplitRatio.DefaultPct)
  })

  it('moves the master pane while dragging and saves the ratio on release only', () => {
    const { handle, master } = table()
    const before = saved()
    pointer('pointermove', window, 700)
    expect(master.style.flexBasis).toBe('')
    pointer('pointerdown', handle)
    expect(document.body.style.cursor).toBe('col-resize')
    pointer('pointermove', window, 703)
    expect(master.style.flexBasis).toBe('60.3%')
    expect(saved()).toBe(before)
    pointer('pointerup', window)
    expect(SplitRatio.current('orders')).toBe(60)
    expect(saved()).toBe('60')
    expect(document.body.style.cursor).toBe('')
    pointer('pointermove', window, 400)
    expect(master.style.flexBasis).toBe('60.3%')
  })

  it('clamps the drag, keeps the ratio on a mere click and resets on a double click', () => {
    const { handle, master } = table()
    pointer('pointerdown', handle)
    pointer('pointermove', window, 5000)
    pointer('pointercancel', window)
    expect(master.style.flexBasis).toBe(`${SplitRatio.MaxPct}%`)
    pointer('pointerdown', handle)
    pointer('pointerup', window)
    expect(SplitRatio.current('orders')).toBe(SplitRatio.MaxPct)
    pointer('dblclick', handle)
    expect(saved()).toBe(String(SplitRatio.DefaultPct))
  })
})

describe('BrowserGlue', () => {
  it('remembers the language and the admin session', () => {
    BrowserGlue.persistLanguage('Cs')
    expect(BrowserGlue.detectInitialLanguage()).toBe('Cs')
    BrowserGlue.persistLanguage('En')
    expect(BrowserGlue.detectInitialLanguage()).toBe('En')
    BrowserGlue.persistAdminSession(SessionToken.unsafe('admin-token'))
    expect(BrowserGlue.savedAdminSession()).toBe('admin-token')
    BrowserGlue.persistAdminSession(undefined)
    expect(BrowserGlue.savedAdminSession()).toBeUndefined()
  })

  it('shows the boot splash’s failure message when an app cannot start', async () => {
    const logged = vi.spyOn(console, 'error').mockImplementation(() => {})
    window.__mpBootFailed = vi.fn()
    await BrowserGlue.guardBoot(() => Promise.reject(new Error('no API')))
    expect(window.__mpBootFailed).toHaveBeenCalledOnce()
    await BrowserGlue.guardBoot(async () => {})
    expect(window.__mpBootFailed).toHaveBeenCalledOnce()
    logged.mockRestore()
    delete window.__mpBootFailed
  })
})
