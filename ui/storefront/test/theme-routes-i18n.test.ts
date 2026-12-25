import { PresetId } from '@mpb/catalog-core'
import { OrderAccessKey } from '@mpb/ordering-core'
import { describe, expect, it } from 'vitest'
import { AppRoute, StorefrontTheme, storefrontI18n } from '../src/index.ts'
import { cardsId, expectTranslated } from './support.ts'

/** The declarations of the first rule for `selector`, without spaces. */
function rule(css: string, selector: string): string {
  const at = css.search(new RegExp(`${selector.replaceAll('.', '\\.')}\\s*\\{`))
  expect(at, selector).toBeGreaterThanOrEqual(0)
  return css.slice(at, css.indexOf('}', at)).replaceAll(' ', '')
}

describe('StorefrontTheme', () => {
  const css = StorefrontTheme.pageCss

  it('emits responsive tablet (960px) and mobile (640px) media queries', () => {
    for (const part of ['@media (max-width: 960px)', '@media (max-width: 640px)', '.mp-split-layout', '.mp-header'])
      expect(css).toContain(part)
    // Compact desktop: the header nav collapses to icon-only buttons.
    expect(css).toContain('@media (max-width: 1200px)')
    expect(css).toContain('.mp-nav-label')
  })

  it('on tablets keeps generic asides, hides docked ones and pins the dock & the cart drawer footer', () => {
    // Every UI library contributes its own tablet block: check all of them together.
    const tablet = css
      .split('@media')
      .filter(block => block.startsWith(' (max-width: 960px)'))
      .join('@media')
    expect(rule(tablet, '.mp-split-aside')).not.toContain('display:none')
    expect(rule(tablet, '.mp-dock-aside')).toContain('display:none')
    expect(rule(tablet, '.mp-dock')).toContain('position:sticky')

    expect(rule(css, '.mp-drawer')).toContain('overflow:hidden')
    expect(rule(css, '.mp-drawer-body')).toContain('overflow-y:auto')
    expect(rule(css, '.mp-drawer-footer')).toContain('flex-shrink:0')
  })

  it('includes the styles of the kit and the shared components', () => {
    for (const selector of [
      '.mp-tab-active',
      '.mp-tabs-sm',
      '.mp-dt-splitter',
      '.mp-detail-head-row',
      '.mp-detail-tags-row',
      '.mp-action-menu-panel',
      '.mp-dropzone',
      '.mp-art-preview-modal',
    ])
      expect(css).toContain(selector)
  })

  it('fades the network bar in late (no flicker on fast calls) and respects reduced motion', () => {
    expect(css.replaceAll(' ', '')).toContain('animation-delay:150ms')
    const page = StorefrontTheme.pageDocumentCss
    expect(page).toContain('@keyframes mp-net-sweep')
    expect(page).toContain('@keyframes mp-skel-shimmer')
    expect(page).toContain('prefers-reduced-motion: reduce){.mp-skel{animation:none')
  })
})

describe('AppRoute', () => {
  it('round-trips every primary route through its hash', () => {
    const routes = [
      AppRoute.Catalog,
      AppRoute.ProductDetail(cardsId),
      AppRoute.Builder(),
      AppRoute.Builder(cardsId),
      AppRoute.Builder(cardsId, PresetId.unsafe('bc-standard')),
      AppRoute.Account,
      AppRoute.OrderLink(OrderAccessKey.unsafe('demo-guest-order-0901')),
    ]
    for (const route of routes) expect(AppRoute.fromHash(AppRoute.toHash(route))).toEqual(route)
    expect(AppRoute.fromHash('')).toEqual(AppRoute.Catalog)
    expect(AppRoute.fromHash('#/')).toEqual(AppRoute.Catalog)
  })

  it('has no route for a malformed order key, an unknown page or a checkout without its source', () => {
    for (const hash of ['#/order/short', '#/admin', '#/checkout', '#/product/a/b/c'])
      expect(AppRoute.fromHash(hash), hash).toBeUndefined()
  })
})

describe('storefront translations', () => {
  it('render in EN and CS without missing keys and switch reactively', () => {
    const i18n = storefrontI18n('En')
    expect(i18n.t('brand-name')).toBe('PrintCraft Studio')
    const en = i18n.t('catalog-hero-title')
    i18n.setLanguage('Cs')
    const cs = i18n.t('catalog-hero-title')
    expect(en).not.toBe('')
    expect(cs).not.toBe(en)
    expectTranslated(en, cs)
    expect(i18n.t('nav-cart')).toBe('Košík')
    expect(i18n.language()).toBe('Cs')
  })
})
