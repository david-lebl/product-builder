import { DesignElement, DesignPage } from '@mpb/design-core'
import { idle, mount } from '@mpb/ui-testkit'
import { afterEach, beforeAll, describe, expect, it } from 'vitest'
import { stripSolidCornerBackground } from '../src/browser/canvas-raster.ts'
import { BrowserEditor, EditorApp, EditorBridge, type EditorController } from '../src/index.ts'
import { boot, photo } from './harness.tsx'

let attached: EditorController | undefined
beforeAll(() => BrowserEditor.install())
afterEach(() => {
  if (attached) EditorBridge.detach(attached)
})

async function open(kind: 'Flyer' | 'Sticker' | 'Custom' = 'Flyer') {
  const { ctrl } = await boot()
  await ctrl.createFromTemplate(undefined, kind)
  EditorBridge.attach(ctrl)
  attached = ctrl
  return { ctrl, page: mount(() => <EditorApp ctrl={ctrl} />) }
}

const nextFrame = () => new Promise(resolve => requestAnimationFrame(resolve))
const pointer = (target: EventTarget, type: string, clientX: number, clientY: number) =>
  target.dispatchEvent(new PointerEvent(type, { bubbles: true, cancelable: true, button: 0, clientX, clientY }))

describe('inspector', () => {
  it('typing keeps the same text box and updates the page', async () => {
    const { ctrl, page } = await open()
    ctrl.addText('Heading')
    const box = page.get('textarea.ve-textarea')
    await page.fill('textarea.ve-textarea', 'Ahoj')
    await page.fill('textarea.ve-textarea', 'Ahoj světe')
    expect(page.get('textarea.ve-textarea')).toBe(box)
    expect(page.get('.ve-page-art').textContent).toContain('Ahoj světe')
  })

  it('numbers commit on change, ignore nonsense and show the rounded value', async () => {
    const { ctrl, page } = await open()
    ctrl.addShape('Rectangle')
    const x = () => ctrl.selectedElements()[0]!.frame.x
    await page.fill('.ve-num', '12')
    expect(x()).toBe(12)
    await page.fill('.ve-num', '12.04')
    expect(x()).toBe(12.04)
    expect((page.get('.ve-num') as HTMLInputElement).value).toBe('12')
    await page.fill('.ve-num', '')
    expect(x()).toBe(12.04)
  })

  it('a locked element can only be unlocked', async () => {
    const { ctrl, page } = await open()
    ctrl.addText('Body')
    await page.click('[aria-label="Lock"]')
    await page.click('[aria-label="Bold"]')
    expect(ctrl.selectedElements()[0]).toMatchObject({ locked: true, content: { style: { weight: 400 } } })
    expect(page.find('.ve-handle')).toBeUndefined()
    await page.click('[aria-label="Unlock"]')
    expect(ctrl.selectedElements()[0]!.locked).toBe(false)
  })

  it('follows the selection: kind, several elements, page', async () => {
    const { ctrl, page } = await open()
    ctrl.addText('Body')
    ctrl.addShape('Line')
    expect(page.all('.ve-handle')).toHaveLength(3) // a line has only its two ends and rotation
    expect(page.get('.ve-inspector').textContent).toContain('Shape')
    ctrl.run({ _tag: 'SelectAll' })
    expect(page.get('.ve-inspector').textContent).toContain('2 elements selected')
    ctrl.clearSelection()
    expect(page.get('.ve-inspector').textContent).toContain('Trim size')
  })

  it('undoing a template change shows the element that had the selected id before', async () => {
    const { ctrl, page } = await open('Custom')
    ctrl.addText('Body')
    const [element] = ctrl.selectedElements()
    ctrl.commit(d => ({
      ...d,
      pages: d.pages.map(p => ({
        ...p,
        elements: p.elements.map(e =>
          e.id === element!.id
            ? DesignElement.make(e.id, e.frame, { _tag: 'Clipart', art: 'Heart', color: '#000000' as never })
            : e,
        ),
      })),
    }))
    expect(page.find('.ve-textarea')).toBeUndefined()
    ctrl.undo()
    expect(page.find('.ve-textarea')).toBeDefined()
  })
})

describe('panels', () => {
  it('cut panel changes kind and shape', async () => {
    const { ctrl, page } = await open('Sticker')
    await page.clickText('.ve-seg-btn', 'Kiss-cut')
    expect(ctrl.doc().format.cut?.kind).toBe('KissCut')
    await page.fill('.ve-shape-select-row select', String(5)) // Star
    expect(ctrl.doc().format.cut?.shape).toEqual({ _tag: 'Star', points: 5, innerRatio: 0.5 })
    expect(page.text).toContain('Star points')
    await page.clickText('.ve-seg-btn', 'Straight')
    expect(ctrl.doc().format.cut).toBeUndefined()
    expect(page.text).not.toContain('Star points')
  })

  it('a template is applied only after confirmation and can be undone', async () => {
    const { ctrl, page } = await open('Flyer')
    const before = ctrl.doc()
    await page.clickText('.ve-rail-btn', 'Templates')
    await page.click('.ve-template-card')
    expect(ctrl.doc()).toBe(before)
    await page.clickText('.ve-confirm button', 'Apply')
    expect(ctrl.doc()).not.toEqual(before)
    expect(page.find('.ve-confirm')).toBeUndefined()
    await page.click('[aria-label="Undo (Ctrl+Z)"]')
    expect(ctrl.doc()).toEqual(before)
  })

  it('pages are added up to the product limit', async () => {
    const { ctrl, page } = await open('Flyer')
    expect(ctrl.doc().pages).toHaveLength(1)
    await page.click('[aria-label="Add page"]')
    expect(page.all('.ve-thumb')).toHaveLength(2)
    expect((page.get('[aria-label="Add page"]') as HTMLButtonElement).disabled).toBe(true)
    await page.click('[aria-label="Delete page"]')
    expect(page.all('.ve-thumb')).toHaveLength(1)
  })
})

describe('browser glue', () => {
  // jsdom has no layout: every element is 0×0 at the origin, so one client pixel is one page width.
  it('drags an element with a live transform and commits on release', async () => {
    const { ctrl, page } = await open()
    ctrl.addShape('Rectangle')
    const { id, frame } = ctrl.selectedElements()[0]!
    const node = page.get(`[data-ve-el="${id}"]`)
    pointer(node, 'pointerdown', 0, 0)
    pointer(node, 'pointermove', 1, 0)
    await nextFrame()
    expect(node.getAttribute('transform')).toContain('translate')
    expect(ctrl.selectedElements()[0]!.frame).toEqual(frame)
    pointer(node, 'pointerup', 1, 0)
    expect(ctrl.selectedElements()[0]!.frame.x).toBeGreaterThan(frame.x + 100)
    expect(ctrl.preview()).toEqual([])
  })

  it('a cancelled drag puts the element back', async () => {
    const { ctrl, page } = await open()
    ctrl.addShape('Rectangle')
    const { id, frame } = ctrl.selectedElements()[0]!
    const node = page.get(`[data-ve-el="${id}"]`)
    const before = node.getAttribute('transform')
    pointer(node, 'pointerdown', 0, 0)
    pointer(node, 'pointermove', 1, 0)
    await nextFrame()
    pointer(node, 'pointercancel', 1, 0)
    expect(node.getAttribute('transform')).toBe(before)
    expect(ctrl.selectedElements()[0]!.frame).toEqual(frame)
  })

  it('shortcuts work on the page but not while typing', async () => {
    const { ctrl, page } = await open()
    ctrl.addText('Body')
    await page.press('.ve-textarea', 'Delete')
    expect(ctrl.currentPage().elements).toHaveLength(1)
    await page.press('.ve-canvas', 'Delete')
    expect(ctrl.currentPage().elements).toHaveLength(0)
    ctrl.undo()
    expect(ctrl.currentPage().elements).toHaveLength(1)
  })

  it('ctrl+wheel zooms the canvas', async () => {
    const { ctrl, page } = await open()
    const zoom = ctrl.zoom()
    page.get('.ve-canvas').dispatchEvent(new WheelEvent('wheel', { bubbles: true, ctrlKey: true, deltaY: -1 }))
    await idle()
    expect(ctrl.zoom()).toBeCloseTo(zoom * 1.1)
    expect(ctrl.zoomMode()).toBe('Manual')
  })

  it('photos of the tray can be placed again by a click', async () => {
    const { ctrl, page } = await open()
    ctrl.addPhoto(photo('img-a'), 'blob:a')
    await page.clickText('.ve-rail-btn', 'Photos')
    expect(page.find('.ve-photo-used')).toBeDefined()
    ctrl.clearSelection()
    await page.click('[data-ve-photo="img-a"]')
    const [first, second] = ctrl.currentPage().elements
    expect(DesignPage.element(ctrl.currentPage(), ctrl.selection()[0]!)).toBe(second)
    expect(second!.content).toEqual(first!.content)
  })
})

it('background removal clears only the connected corner colour', () => {
  // 5×5 white image with a dark ring enclosing a white centre.
  const dark = new Set([6, 7, 8, 11, 13, 16, 17, 18])
  const rgba = Uint8ClampedArray.from({ length: 100 }, (_, i) =>
    i % 4 === 3 || !dark.has(Math.floor(i / 4)) ? 255 : 0,
  )
  const alpha = new Uint8Array(25).fill(255)
  stripSolidCornerBackground(rgba, alpha, 5, 5)
  const kept = [...alpha.keys()].filter(i => alpha[i] === 255)
  expect(kept).toEqual([6, 7, 8, 11, 12, 13, 16, 17, 18])
})
