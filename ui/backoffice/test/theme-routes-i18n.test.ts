import { OrderId } from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import { adminI18n } from '../src/i18n/index.ts'
import { AdminRoute } from '../src/state/index.ts'
import { AdminTheme } from '../src/theme.ts'
import { expectNoMissingCopy } from './harness.ts'

describe('AdminTheme', () => {
  it('emits responsive breakpoints and backoffice layout rules', () => {
    for (const rule of [
      '@media (max-width: 960px)',
      '@media (max-width: 640px)',
      '.mp-admin-shell',
      '.mp-admin-sidebar',
      '.mp-kpi-grid',
      '.mp-timeline',
    ])
      expect(AdminTheme.pageCss).toContain(rule)
  })

  it('pins DataTable views to the viewport with an internally scrolling table', () => {
    for (const rule of [
      '.mp-admin-workspace:has(.mp-dt-root){height:100vh',
      '.mp-dt-table-scroll{flex:1 1 0;min-height:0;overflow:auto}',
      '.mp-dt-th{position:sticky;top:0',
      'max-width:2400px',
    ])
      expect(AdminTheme.documentCss).toContain(rule)
  })
})

describe('AdminRoute', () => {
  it('round-trips both unified (#/admin/...) and standalone (#/...) hashes', () => {
    const routes = [
      AdminRoute.Dashboard,
      AdminRoute.Orders,
      AdminRoute.OrderDetail(OrderId.unsafe('ord-seed-0901')),
      AdminRoute.Catalog,
      AdminRoute.Pricing,
      AdminRoute.Customers,
      AdminRoute.StaffAndSettings,
    ]
    for (const route of routes) {
      expect(AdminRoute.fromHash(AdminRoute.toHash(route, '#/admin'), { requireAdminPrefix: true })).toEqual(route)
      expect(AdminRoute.fromHash(AdminRoute.toHash(route, '#'))).toEqual(route)
    }
    expect(AdminRoute.fromHash('#/catalog', { requireAdminPrefix: true })).toBeUndefined()
    expect(AdminRoute.fromHash('#/admin', { requireAdminPrefix: true })).toEqual(AdminRoute.Dashboard)
    expect(AdminRoute.fromHash('#/nonsense')).toBeUndefined()
    expect(AdminRoute.fromHash('#/constructor')).toBeUndefined()
  })
})

describe('adminI18n', () => {
  it('has the EN & CS copy', () => {
    const i18n = adminI18n('En')
    expect(i18n.now('brand-name')).toBe('PrintCraft Studio')
    expect(i18n.now('adm-dash-title')).toBe('Operations Dashboard')
    i18n.setLanguage('Cs')
    expect(i18n.now('adm-dash-title')).toBe('Provozní přehled')
    expect(i18n.now('adm-nav-orders')).toBe('Příjem objednávek')
    expectNoMissingCopy(i18n.now('adm-dash-title'))
  })
})
