import { CategoryId, Dimension2D, FinishId } from '@mpb/shared'
import { createShowcaseRuntime } from '@mpb/showcase'
import type { DesignOnlineRequest } from '@mpb/ui-configurator'
import { FileSlicer, UploadTransport } from '@mpb/ui-files'
import { ThemeController } from '@mpb/ui-kit'
import { mount } from '@mpb/ui-testkit'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { AppRoute, openDesignStudio, StorefrontBoot, type StorefrontPorts, storefrontI18n } from '../src/index.ts'
import { expectTranslated, flyersId, links, Main, storefront } from './support.ts'

const clean = () => {
  localStorage.clear()
  history.replaceState(null, '', '/')
  for (const frame of document.querySelectorAll('body > iframe')) frame.remove()
}
beforeEach(clean)
afterEach(clean)

describe('StorefrontBoot', () => {
  it('opens the route in the hash, mirrors navigation into it and resumes the session after a reload', async () => {
    const { storefront: facade } = await createShowcaseRuntime()
    const uploads = UploadTransport.ofStorefront(facade, FileSlicer.inMemory)
    const ports: StorefrontPorts = { facade, uploads, blobLinks: links }
    const i18n = storefrontI18n('En')
    const boot = () => StorefrontBoot.state(ports, i18n, new ThemeController(), StorefrontBoot.initialRoute())

    expect(StorefrontBoot.initialRoute()).toEqual(AppRoute.Catalog)
    location.hash = AppRoute.toHash(AppRoute.Builder(flyersId))
    const state = await boot()
    expect(state.route()).toEqual(AppRoute.Builder(flyersId))
    await state.addDraftToCart(state.configurator.draft())
    await state.openAccount()
    expect(location.hash).toBe(AppRoute.toHash(AppRoute.Account))

    await StorefrontBoot.followHash(state, '#/admin/orders')
    expect(state.route()).toEqual(AppRoute.Account)
    await StorefrontBoot.followHash(state, AppRoute.toHash(AppRoute.ProductDetail(flyersId)))
    expect(state.route()).toEqual(AppRoute.ProductDetail(flyersId))
    state.close()

    const reloaded = await boot()
    expect(reloaded.sessionToken()).toBe(state.sessionToken())
    expect(reloaded.cart()?.lines).toHaveLength(1)
    const page = mount(() => StorefrontBoot.view(reloaded, ports, i18n, { adminHref: 'admin/' }))
    expect(page.find('a[href="admin/"]')).toBeDefined()
    expectTranslated(page.html)
    reloaded.close()
  })
})

describe('openDesignStudio', () => {
  const request: DesignOnlineRequest = {
    componentKey: Main,
    componentLabel: 'Main',
    categoryId: CategoryId.unsafe('cat-stickers'),
    categoryName: 'Stickers & Labels',
    trimSize: Dimension2D.A5,
    pageCount: 1,
    finishIds: [FinishId.unsafe('fin-kiss-cut')],
    designId: undefined,
  }
  const frame = () => document.querySelector<HTMLIFrameElement>('body > iframe')
  const post = (data: unknown, origin = location.origin, source = frame()!.contentWindow) =>
    window.dispatchEvent(new MessageEvent('message', { data, origin, source }))
  const svg = `data:image/svg+xml;base64,${btoa('<svg xmlns="http://www.w3.org/2000/svg"/>')}`
  const complete = (proofDataUrl: string) => ({
    type: 'mpbuilder.editor.complete',
    design: { id: 'dsg-9', name: 'Round', proofDataUrl, minimumDpi: null, bleedMm: 3, pageCount: 1 },
  })

  it('opens the studio with the component to design and closes it on request', async () => {
    const { state, i18n } = await storefront({ lang: 'Cs' })
    openDesignStudio(state, i18n, 'https://api.test')(request)
    const url = new URL(frame()!.src, 'https://shop.test/')
    expect(url.pathname).toBe('/editor/index.html')
    expect(Object.fromEntries(url.searchParams)).toMatchObject({
      embed: '1',
      v: '1',
      lang: 'cs',
      category: 'cat-stickers',
      component: 'main',
      title: 'Stickers & Labels · Main',
      w: '148',
      h: '210',
      pages: '1',
      cut: 'kiss-cut',
      api: 'https://api.test',
    })
    expect(url.searchParams.has('design')).toBe(false)
    // Only messages of this very frame count.
    post({ type: 'mpbuilder.editor.close' }, 'https://evil.test')
    post({ type: 'mpbuilder.editor.close' }, location.origin, window)
    expect(frame()).not.toBeNull()
    post({ type: 'mpbuilder.editor.close' })
    expect(frame()).toBeNull()
    expect(document.body.style.overflow).toBe('')
  })

  it('attaches a confirmed design, and reports one without a readable proof', async () => {
    const { state, i18n } = await storefront({ initialRoute: AppRoute.Builder(flyersId) })
    const open = openDesignStudio(state, i18n, undefined)
    open(request)
    post(complete(svg))
    expect(frame()).toBeNull()
    await state.settled()
    expect(state.configurator.draft().artworks[Main]?.latestRevision.file.fileName).toBe('Round.design.svg')

    open(request)
    post(complete('nonsense'))
    await state.settled()
    expect(state.toast.message()).toBe(i18n.now('cfg-design-attach-failed'))
  })
})
