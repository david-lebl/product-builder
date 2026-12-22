import { createShowcaseRuntime } from '@mpb/showcase'
import { BrowserGlue } from '@mpb/ui-shared'
import { idle } from '@mpb/ui-testkit'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { BackofficeBoot } from '../src/backoffice-boot.tsx'
import { TestFiles } from './harness.ts'

/** jsdom fires `hashchange` asynchronously. */
const goTo = async (hash: string) => {
  const changed = new Promise(resolve => window.addEventListener('hashchange', resolve, { once: true }))
  location.hash = hash
  await changed
  await idle()
}

describe('The standalone backoffice page', () => {
  beforeEach(() => {
    window.scrollTo = vi.fn()
    localStorage.clear()
    document.body.innerHTML = '<div id="app-root"><p>Loading…</p></div>'
  })

  it('resumes the session, replaces the splash and follows and writes the location hash', async () => {
    const { backoffice: facade } = await createShowcaseRuntime()
    const listOrders = vi.spyOn(facade, 'listOrders')
    location.hash = '#/orders'
    const login = await facade.loginStaff('manager@printshop.cz' as never, 'staff1234' as never)
    BrowserGlue.persistAdminSession(login.ok ? login.value.session.token : undefined)
    BrowserGlue.persistLanguage('Cs')

    await BackofficeBoot.run({ facade, uploads: TestFiles.staff(facade), blobLinks: TestFiles.links }, '../')
    const root = document.querySelector('#app-root')!
    const section = () => root.querySelector('[aria-label=Breadcrumb]')?.textContent
    expect(root.textContent).not.toContain('Loading…')
    expect(section()).toContain('Příjem objednávek')
    expect(root.textContent).toContain('ORD-2026-0901')

    await goTo('#/settings')
    expect(section()).toContain('Zaměstnanci a nastavení')
    expect(root.textContent).toContain('manager@printshop.cz')

    // The app's own navigation loads its data once, though it also changes the hash.
    listOrders.mockClear()
    const changed = new Promise(resolve => window.addEventListener('hashchange', resolve, { once: true }))
    ;[...root.querySelectorAll<HTMLElement>('nav button')][1]!.click()
    await changed
    await idle()
    expect(location.hash).toBe('#/orders')
    expect(listOrders).toHaveBeenCalledTimes(1)

    root.querySelector<HTMLElement>('.mp-admin-profile [aria-label="Sign out"]')!.click()
    await idle()
    expect(BrowserGlue.savedAdminSession()).toBeUndefined()
  })
})
