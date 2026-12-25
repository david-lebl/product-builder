import { CategoryId, OrderId, Quantity } from '@mpb/shared'
import { ref } from '@mpb/ui-kit'
import { mount } from '@mpb/ui-testkit'
import { describe, expect, it, vi } from 'vitest'
import { BackofficeApp } from '../src/backoffice-app.tsx'
import { AdminRoute, type BackofficeState } from '../src/state/index.ts'
import { expectNoMissingCopy, setupBackoffice } from './harness.ts'

const mountApp = (state: BackofficeState) => mount(() => <BackofficeApp state={state} />)

describe('Backoffice shell', () => {
  it('shows the network progress bar only while requests are in flight (EN/CS)', async () => {
    const { state, i18n } = await setupBackoffice(null)
    const inFlight = ref(0)
    const page = mount(() => <BackofficeApp state={state} networkActivity={inFlight} />)
    expect(page.find('.mp-net-bar')).toBeUndefined()
    inFlight.set(1)
    expect(page.get('.mp-net-bar').getAttribute('role')).toBe('progressbar')
    expect(page.html).toContain('Loading…')
    i18n.setLanguage('Cs')
    expect(page.html).toContain('Načítání…')
    expectNoMissingCopy(page.html)
    inFlight.set(0)
    expect(page.find('.mp-net-bar')).toBeUndefined()
  })

  it('renders the login gate, the read-only Prepress view and the full Admin views in EN/CS', async () => {
    const { state } = await setupBackoffice(null)
    const page = mountApp(state)
    expect(page.html).toContain('Staff Backoffice Sign In')
    expect(page.html).toContain('admin@printshop.cz')
    expectNoMissingCopy(page.html)

    // Prepress: read-only intake
    expect((await state.login('prepress@printshop.cz', 'staff1234')).ok).toBe(true)
    await state.navigate(AdminRoute.Orders)
    expect(page.html).toContain('Customer instructions · 1')
    expect(page.html).toContain('With instructions')
    await state.navigate(AdminRoute.OrderDetail(OrderId.unsafe('ord-seed-0902')))
    expect(page.html).toContain('Read-only Intake (Prepress)')
    // The seeded order carries customer production instructions on its line.
    expect(page.html).toContain('Customer production instructions')
    expect(page.html).toContain('Pantone 286 C')
    expectNoMissingCopy(page.html)
    await state.logout()
    expect(page.html).toContain('Staff Backoffice Sign In')

    expect((await state.login('admin@printshop.cz', 'staff1234')).ok).toBe(true)
    await state.navigate(AdminRoute.Dashboard)
    expect(page.html).toContain('Operations Dashboard')
    expect(page.html).toContain('ORD-2026-0901')
    expectNoMissingCopy(page.html)
    state.setLanguage('Cs')
    expect(page.html).toContain('Provozní přehled')
    expect(page.html).toContain('Příjem objednávek')
    expectNoMissingCopy(page.html)
  })

  it('signs in from the login form and navigates with the sidebar, the topbar and the mobile menu', async () => {
    const { state } = await setupBackoffice(null)
    const back = vi.fn()
    const page = mount(() => <BackofficeApp state={state} onBackToStorefront={back} />)
    await page.fill('input[type=password]', 'wrong')
    await page.press('input[type=password]', 'Enter')
    expect(state.auth()).toBeUndefined()
    expect(page.text).toContain('Invalid')
    await page.fill('input[type=password]', 'staff1234')
    await page.press('input[type=password]', 'Enter')
    expect(state.auth()?.employee.email).toBe('admin@printshop.cz')

    await page.clickText('nav button', 'Order Intake')
    expect(state.route()).toEqual(AdminRoute.Orders)
    expect(page.get('nav [aria-current=page]').textContent).toContain('Order Intake')
    expect(page.get('[aria-label=Breadcrumb]').textContent).toContain('Order Intake')

    await page.click('[aria-label=Menu]')
    await page.clickText('.mp-admin-mobile-nav button', 'Customers')
    expect(state.route()).toEqual(AdminRoute.Customers)
    expect(page.find('.mp-admin-mobile-nav')).toBeUndefined()

    await page.clickText('.mp-admin-profile button', 'Storefront')
    expect(back).toHaveBeenCalledTimes(1)
    await page.click('[aria-label="Sign out"]')
    expect(page.find('.mp-admin-shell')).toBeUndefined()
  })

  it('shows failures in a dismissible banner', async () => {
    const { state } = await setupBackoffice()
    const page = mountApp(state)
    await state.putOrderOnHold(OrderId.unsafe('ord-seed-0901'), ' ')
    expect(page.get('[role=alert]').textContent).toContain('Please enter a reason')
    await page.click('[role=alert] [aria-label=Dismiss]')
    expect(page.find('[role=alert]')).toBeUndefined()
  })

  it('keeps the search of a table while other screens are visited', async () => {
    const { state } = await setupBackoffice()
    await state.navigate(AdminRoute.Orders)
    const page = mountApp(state)
    const search = '.mp-dt-root input[type=search], .mp-dt-root input[type=text]'
    await page.fill(search, '0902')
    expect(page.html).not.toContain('ORD-2026-0901')
    await state.navigate(AdminRoute.Dashboard)
    await state.navigate(AdminRoute.Orders)
    expect((page.get(search) as HTMLInputElement).value).toBe('0902')
    expect(page.html).not.toContain('ORD-2026-0901')
  })

  it('renders the catalog, pricing, customers and settings screens over live data', async () => {
    const { state } = await setupBackoffice()
    const page = mountApp(state)

    await state.navigate(AdminRoute.Catalog)
    expect(page.html).toContain('Catalog &amp; Capabilities Inspector')
    expect(page.find('.mp-tabs')).toBeDefined()
    expect(page.find('.mp-dt-table')).toBeDefined()
    expectNoMissingCopy(page.html)

    await state.navigate(AdminRoute.Pricing)
    expect(page.html).toContain('Margin Simulator')
    expect(page.find('.mp-tabs')).toBeDefined()
    expectNoMissingCopy(page.html)
    const cards = state.catalog()!.categories[CategoryId.unsafe('cat-business-cards')]!
    const simulated = await state.simulateMargin({
      categoryId: cards.id,
      presetId: cards.presets[0]!.id,
      quantity: Quantity.unsafe(500),
      currency: 'CZK',
      speed: 'Standard',
    })
    expect(simulated!.quote.grossTotal.gt(0)).toBe(true)
    expect(simulated!.margin.productionCostNet.gt(0)).toBe(true)

    await state.navigate(AdminRoute.Customers)
    await state.selectCustomer(state.customers()[0]!.id)
    expect(page.html).toContain('Customer Accounts &amp; B2B Approvals')
    expect(page.find('.mp-dt-table')).toBeDefined()
    expectNoMissingCopy(page.html)

    await state.navigate(AdminRoute.StaffAndSettings)
    expect(page.html).toContain('Staff Directory &amp; Store Settings')
    expect(page.find('.mp-tabs')).toBeDefined()
    expect(page.html).toContain('admin@printshop.cz')
    expectNoMissingCopy(page.html)
  })
})

describe('Staff & settings', () => {
  const open = async (email = 'admin@printshop.cz') => {
    const { state } = await setupBackoffice(email)
    await state.navigate(AdminRoute.StaffAndSettings)
    const page = mountApp(state)
    const field = (label: string) => {
      const found = page.all('.mp-field').find(f => f.querySelector('label')?.textContent === label)
      if (!found) throw new Error(`No field '${label}'`)
      return found.querySelector<HTMLInputElement | HTMLSelectElement>('input, select')!
    }
    const type = (label: string, value: string) => {
      const input = field(label)
      input.value = value
      input.dispatchEvent(new Event('input', { bubbles: true }))
      input.dispatchEvent(new Event('change', { bubbles: true }))
    }
    return { state, page, field, type }
  }

  it('lets an admin create staff, change roles and deactivate accounts', async () => {
    const { state, page, field, type } = await open()
    await page.clickText('.mp-card button', state.i18n.now('adm-set-staff-add'))
    expect(page.find('[role=alert]')).toBeDefined()

    type('Display Name', 'Lukáš Novotný')
    type('Work Email', 'lukas@printshop.cz')
    type('Primary Role', 'Prepress')
    await page.clickText('.mp-card button', state.i18n.now('adm-set-staff-add'))
    const lukas = () => state.staffMembers().find(m => m.email === 'lukas@printshop.cz')
    expect(lukas()).toMatchObject({ employeeId: 'emp-lukas', roles: ['Prepress'], isActive: true })
    expect(field('Display Name').value).toBe('')

    const rowOf = (name: string) =>
      page.all('.mp-card div').findLast(d => d.textContent?.startsWith(name) && d.querySelector('.mp-pill'))!
    ;[...rowOf('Lukáš').querySelectorAll('button')].find(b => b.textContent === 'Operator')!.click()
    await vi.waitFor(() => expect(lukas()?.roles.toSorted()).toEqual(['Operator', 'Prepress']))
    await state.setStaffActive(lukas()!.employeeId, false)
    expect(page.html).toContain('Inactive')
    expect(await state.updateStaffRoles(lukas()!.employeeId, [])).toBe(false)
    expect(page.get('[role=alert]').textContent).toContain('at least one role')
  })

  it('lets a manager edit pickup points, couriers and bank accounts, but not staff', async () => {
    const { state, page, field, type } = await open('manager@printshop.cz')
    expect(page.html).toContain('Admin Role Required')
    expect(page.find('.mp-pill')).toBeUndefined()

    await page.clickText('.mp-tabs button', 'Pickup & Couriers')
    await page.clickText('button', state.i18n.now('adm-set-pickup-add'))
    expect(page.get('[role=alert]').textContent).toContain('Location ID, Name, and Address are required.')
    type('Location ID', 'shop-ostrava')
    type('Name (EN)', 'Ostrava Pick-Up Point')
    type('Address', 'Nádražní 15, Ostrava')
    await page.clickText('button', state.i18n.now('adm-set-pickup-add'))
    expect(state.deliverySettings()!.pickupLocations.find(l => l.id === 'shop-ostrava')).toMatchObject({
      name: { En: 'Ostrava Pick-Up Point', Cs: 'Ostrava Pick-Up Point' },
      openingHours: { En: 'Mon–Fri 8:00–17:00' },
    })
    expect(field('Location ID').value).toBe('')

    const courierCard = page.all('.mp-card')[1]!
    const courierField = (index: number, value: string) => {
      const input = courierCard.querySelectorAll<HTMLInputElement>('.mp-field input')[index]!
      input.value = value
      input.dispatchEvent(new Event('input', { bubbles: true }))
    }
    courierField(0, 'courier-ppl-czk')
    courierField(1, 'PPL Parcel CZ')
    courierField(3, 'not a number')
    courierField(4, '0')
    await page.clickText('button', state.i18n.now('adm-set-courier-add'))
    const courier = () => state.deliverySettings()!.couriersByCurrency.CZK?.find(c => c.id === 'courier-ppl-czk')
    expect(JSON.parse(JSON.stringify(courier()))).toMatchObject({ feeNet: '149', taxRate: '21' })
    expect(courier()?.freeShippingThresholdNet).toBeUndefined()
    await state.deleteCourierOption('CZK', courier()!.id)
    expect(courier()).toBeUndefined()

    await page.clickText('.mp-tabs button', 'Bank QR Accounts')
    await page.clickText('.mp-card button', 'Edit')
    expect(field('IBAN').value).not.toBe('')
    type('Account Holder', 'PrintCraft Studio s.r.o.')
    await page.clickText('button', state.i18n.now('adm-set-bank-save'))
    expect(Object.values(state.deliverySettings()!.bankAccounts).map(a => a.accountHolder)).toContain(
      'PrintCraft Studio s.r.o.',
    )
    state.setLanguage('Cs')
    expectNoMissingCopy(page.html)
  })

  it('shows Prepress staff the settings read-only', async () => {
    const { page } = await open('prepress@printshop.cz')
    expect(page.html).toContain('Staff directory is visible to Manager and Admin roles.')
    await page.clickText('.mp-tabs button', 'Pickup & Couriers')
    expect(page.find('.mp-field')).toBeUndefined()
    expect(page.find('.mp-btn-danger')).toBeUndefined()
    await page.clickText('.mp-tabs button', 'Bank QR Accounts')
    expect(page.html).toContain('IBAN: ')
    expect(page.find('.mp-field')).toBeUndefined()
  })
})
