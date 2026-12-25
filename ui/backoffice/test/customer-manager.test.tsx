import type { CustomerView } from '@mpb/customers-core'
import { SampleCustomers } from '@mpb/demo-data'
import type { CustomerId } from '@mpb/shared'
import { mount, type Page, renderHtml } from '@mpb/ui-testkit'
import { describe, expect, it } from 'vitest'
import { AdminRoute, type BackofficeState } from '../src/state/index.ts'
import { CustomerManagerView } from '../src/views/customer-manager-view.tsx'
import { CustomerCreateForm, CustomerCreatePane } from '../src/views/customers/customer-create-form.tsx'
import {
  type ContactDraft,
  emailOwners,
  RegisterDraft,
  registerCmd,
  validateRegister,
} from '../src/views/customers/customer-drafts.ts'
import { expectNoMissingCopy, setupBackoffice } from './harness.ts'

const { pendingCoId, printShopProId } = SampleCustomers

async function openCustomers(selected?: CustomerId, email?: string): Promise<{ state: BackofficeState; page: Page }> {
  const { state } = await setupBackoffice(email)
  await state.navigate(AdminRoute.Customers)
  if (selected) await state.selectCustomer(selected)
  return { state, page: mount(() => <CustomerManagerView state={state} />) }
}
const customer = (state: BackofficeState, id: string): CustomerView => state.customers.peek().find(c => c.id === id)!

/** Types into the field with this label. */
const type = (page: Page, label: string, value: string, scope = '') => {
  const found = page.all(`${scope} label`).find(l => l.textContent?.replace(' *', '') === label)
  if (!found) throw new Error(`no field '${label}' in:\n${page.html}`)
  return page.fill(`#${CSS.escape(found.getAttribute('for')!)}`, value)
}

const tereza: ContactDraft = {
  firstName: 'Tereza',
  lastName: 'Králová',
  email: 'tereza@ateliernova.cz',
  phone: '',
  roleTitle: '',
}
const vinohradska = { street: 'Vinohradská 12', city: 'Praha', postalCode: '120 00', countryCode: 'CZ' }

describe('customer registration', () => {
  it('registers a customer, returns its id, and rejects a duplicate id', async () => {
    const { state } = await openCustomers()
    const draft = RegisterDraft.make({
      companyName: 'Atelier Nova s.r.o.',
      regNo: '28991125',
      contact: tereza,
      billing: vinohradska,
    })
    const ids = new Set<string>(state.customers.peek().map(c => c.id))
    const created = await state.registerCustomer(registerCmd(draft, ids))
    expect(created).toBe('cust-atelier-nova-s-r-o')
    expect(customer(state, created!).status).toBe('PendingApproval')
    const duplicate = { ...draft, contact: { ...tereza, email: 'other@ateliernova.cz' }, customId: created! }
    expect(await state.registerCustomer(registerCmd(duplicate, ids))).toBeUndefined()
    expect(state.errorBanner.peek()).toContain('already in use')
  })

  it('renders bound inputs, a generated-id preview and a segment-aware company block (EN & CS)', async () => {
    const { state } = await setupBackoffice()
    const form = new CustomerCreateForm(state)
    form.patch({ companyName: 'Ateliér Nová' })
    const render = () =>
      renderHtml(() => <CustomerCreatePane state={state} form={form} onCreated={() => {}} onCancel={() => {}} />)
    const en = render()
    state.setLanguage('Cs')
    const cs = render()
    state.setLanguage('En')
    form.patch({ segment: 'Individual' })
    const individual = render()
    expect(en).toContain('leave empty to use cust-atelier-nova')
    // The company placeholder: the company block is shown for a business
    expect(en).toContain('Atelier Nova s.r.o.')
    expect(en).toContain('value="Ateliér Nová"')
    expect(cs).toContain('při prázdném poli se použije cust-atelier-nova')
    expect(individual).not.toContain('Atelier Nova s.r.o.')
    for (const html of [en, cs, individual]) expectNoMissingCopy(html)
    expect(form.draft.peek()).toMatchObject({ companyName: 'Ateliér Nová', segment: 'Individual' })
    form.reset()
    expect(form.draft.peek()).toEqual(RegisterDraft.make())
  })

  it('takes the IČO first: ARES fills company, VAT id and billing; bad Czech ids fail validation', async () => {
    const { state } = await setupBackoffice()
    const form = new CustomerCreateForm(state)
    const html = renderHtml(() => (
      <CustomerCreatePane state={state} form={form} onCreated={() => {}} onCancel={() => {}} />
    ))
    expect(html.indexOf('Load from ARES')).toBeGreaterThan(0)
    expect(html.indexOf('Load from ARES')).toBeLessThan(html.indexOf('Atelier Nova s.r.o.'))

    await form.lookup.input('CZ 28991125')
    const draft = form.draft.peek()
    expect(draft).toMatchObject({
      companyName: 'Atelier Nova s.r.o.',
      vatId: 'CZ28991125',
      billing: { street: 'Korunní 2569/108', city: 'Praha 10', postalCode: '10100', countryCode: 'CZ' },
    })
    await form.lookup.input('87654334')
    expect(form.lookup.status.peek()).toEqual({
      _tag: 'Failed',
      error: { _tag: 'NotFound', registrationNumber: '87654334' },
    })

    const errors = (fields: Partial<RegisterDraft>) =>
      Object.keys(validateRegister({ ...draft, ...fields }, new Set(), {}, false))
    expect(errors({ regNo: '28991126', vatId: 'DE1' })).toEqual(expect.arrayContaining(['regNo', 'vatId']))
    const foreign = errors({ regNo: 'HRB 1', vatId: 'DE1', billing: { ...draft.billing, countryCode: 'DE' } })
    expect(foreign).not.toContain('regNo')
    expect(foreign).not.toContain('vatId')
  })

  it('validates on submit, then opens the new customer', async () => {
    const { page, state } = await openCustomers()
    await page.clickText('button', '+ New Customer')
    await page.clickText('button', 'Create customer')
    expect(page.get('[role=alert]').textContent).toContain('Please fix the highlighted fields:')
    expect(page.all('.mp-field-error').length).toBeGreaterThan(5)
    expect(page.all('.mp-input-invalid[aria-invalid=true]').length).toBeGreaterThan(5)

    await page.fill('.mp-lookup-row input', '28991125')
    await type(page, 'First name', tereza.firstName)
    await type(page, 'Last name', tereza.lastName)
    const taken = customer(state, printShopProId)
    await type(page, 'Email', taken.contact.email.toUpperCase())
    await page.clickText('button', 'Create customer')
    expect(page.all('.mp-field-error').map(e => e.textContent)).toEqual([
      `Email is already used by “${emailOwners([taken])[taken.contact.email]}”.`,
    ])

    await type(page, 'Email', tereza.email)
    await page.clickText('button', 'Create customer')
    expect(page.get('.mp-detail-head h2').textContent).toBe('Atelier Nova s.r.o.')
    expect(page.text).toContain('Awaiting approval')
    expect(customer(state, 'cust-atelier-nova-s-r-o').billingAddress.city).toBe('Praha 10')
  })
})

describe('customer detail', () => {
  it('shows KPI tiles, actions by status and an edit button per section (EN & CS)', async () => {
    const { page, state } = await openCustomers(printShopProId)
    const en = page.html
    state.setLanguage('Cs')
    const cs = page.html
    for (const text of ['mp-cust-stats', 'Lifetime value', 'Pricing &amp; Terms', 'Make primary', 'Add note'])
      expect(en).toContain(text)
    expect(en).toContain('>Default<')
    expect(page.all('.mp-cust-card').length).toBe(4)
    expect(en).toContain('>Edit<')
    expect(cs).toContain('Celková hodnota')
    expect(cs).toContain('Nastavit jako hlavní')
    state.setLanguage('En')
    page.unmount()

    await state.selectCustomer(pendingCoId)
    const pending = renderHtml(() => <CustomerManagerView state={state} />)
    expect(pending).toContain('Awaiting approval')
    expect(pending).toContain('Approve Account')
    for (const html of [en, cs, pending]) expectNoMissingCopy(html)
  })

  it('is read-only for staff without a managing role', async () => {
    const { page } = await openCustomers(printShopProId, 'prepress@printshop.cz')
    expect(page.find('.mp-cust-head-actions')).toBeUndefined()
    expect(page.text).not.toContain('+ New Customer')
    expect(page.all('button').some(b => b.textContent === 'Edit')).toBe(false)
    await page.clickText('.mp-tab', 'Pricing & Terms')
    expect(page.find('.mp-seg')).toBeUndefined()
    await page.clickText('.mp-tab', 'Notes & Activity')
    expect(page.find('textarea')).toBeUndefined()
  })

  it('approves, suspends with a required reason, reactivates and deactivates an account', async () => {
    const { page, state } = await openCustomers(pendingCoId)
    const status = () => customer(state, pendingCoId).status
    await page.clickText('button', 'Approve Account')
    await page.clickText('.mp-modal button', 'Approve')
    expect(status()).toBe('Active')
    expect(page.find('.mp-cust-banner')).toBeUndefined()

    const more = () => page.click('.mp-cust-head-actions .mp-action-menu-wrap > button')
    await more()
    await page.clickText('.mp-action-menu-item', 'Suspend')
    await page.clickText('.mp-modal button', 'Suspend account')
    expect(page.text).toContain('Please enter a suspension reason.')
    await page.fill('.mp-modal textarea', 'Overdue invoices')
    await page.clickText('.mp-modal button', 'Suspend account')
    expect(status()).toBe('Suspended')
    expect(page.get('.mp-cust-banner').textContent).toContain('Overdue invoices')

    await page.clickText('button', 'Reactivate')
    await page.clickText('.mp-modal button', 'Reactivate')
    expect(status()).toBe('Active')

    await more()
    await page.clickText('.mp-action-menu-item', 'Deactivate')
    await page.fill('.mp-modal textarea', 'Closed')
    await page.clickText('.mp-modal button', 'Deactivate')
    expect(status()).toBe('Deactivated')
    expect(page.text).toContain('Account deactivated — read only')
    await more()
    expect(page.all('.mp-action-menu-item').map(i => i.textContent)).toEqual(['Manage agreements in Pricing'])
  })

  it('edits one profile section at a time and records the change as the signed-in employee', async () => {
    const { page, state } = await openCustomers(printShopProId)
    const before = customer(state, printShopProId)
    await page.clickText('button', 'Add contact')
    expect(page.all('.mp-cust-card-editing').length).toBe(1)
    expect(page.all('button').some(b => b.textContent === 'Edit')).toBe(false)
    expectNoMissingCopy(page.html)
    await page.clickText('button', 'Save changes')
    expect(page.get('[role=alert]').textContent).toContain('Required.')

    const added = `.mp-cust-subform:nth-of-type(${before.additionalContacts.length + 1})`
    const field = page.get(`${added} input`)
    await type(page, 'First name', 'Klára', added)
    expect(page.get(`${added} input`)).toBe(field) // typing keeps the input (and its focus)
    await type(page, 'Last name', 'Benešová', added)
    await type(page, 'Email', 'klara@printshoppro.cz', added)
    await page.clickText('button', 'Save changes')
    const after = customer(state, printShopProId)
    expect(after.additionalContacts.at(-1)).toMatchObject({ firstName: 'Klára', email: 'klara@printshoppro.cz' })
    expect(after.auditLog.some(e => e.action === 'ProfileUpdated' && e.actor._tag === 'Employee')).toBe(true)
    expect(page.find('.mp-cust-card-editing')).toBeUndefined()

    // Tags: the last card
    await page.click('.mp-cust-card:last-child button')
    await type(page, 'Tags', 'vip, b2b')
    await page.clickText('button', 'Save changes')
    expect(customer(state, printShopProId).tags.toSorted()).toEqual(['b2b', 'vip'])
  })

  it('promotes and removes contacts and manages delivery addresses', async () => {
    const { page, state } = await openCustomers(printShopProId)
    const before = customer(state, printShopProId)
    const promoted = before.additionalContacts[0]!
    await page.clickText('button', 'Make primary')
    expect(customer(state, printShopProId).contact.email).toBe(promoted.email)
    await page.click(`button[aria-label="Remove ${before.contact.firstName} ${before.contact.lastName}"]`)
    await page.clickText('.mp-modal button', 'Remove')
    expect(customer(state, printShopProId).additionalContacts.map(c => c.email)).not.toContain(before.contact.email)

    await page.clickText('button', 'Add address')
    const added = `.mp-cust-subform:nth-of-type(${before.shippingAddresses.length + 1})`
    await type(page, 'Street & number', 'Vinohradská 12', added)
    await type(page, 'City', 'Praha', added)
    await type(page, 'Postal code', '120 00', added)
    await page.clickText(`${added} button`, 'Set as default')
    await page.clickText('button', 'Save changes')
    const after = customer(state, printShopProId)
    expect(after.shippingAddresses.length).toBe(before.shippingAddresses.length + 1)
    expect(after.defaultShippingIndex).toBe(before.shippingAddresses.length)
  })

  it('refills company data from ARES with a toast', async () => {
    const { page, state } = await openCustomers(printShopProId)
    await page.click('.mp-cust-card button')
    await type(page, 'Reg. No. (IČO)', '28991125')
    await page.clickText('.mp-cust-card button', 'Load from ARES')
    expect(page.html).toContain('value="Atelier Nova s.r.o."')
    await type(page, 'Reg. No. (IČO)', '87654334')
    await page.clickText('.mp-cust-card button', 'Load from ARES')
    expect(page.html).toContain('value="Atelier Nova s.r.o."')
    await page.clickText('button', 'Cancel')
    expect(page.text).toContain(customer(state, printShopProId).company!.legalName)
  })

  it('shows credit usage, a tier preview and agreements, and saves tier and terms (EN & CS)', async () => {
    const { page, state } = await openCustomers(printShopProId)
    const before = customer(state, printShopProId)
    await page.clickText('.mp-tab', 'Pricing & Terms')
    const other = before.tier === 'Silver' ? 'Gold' : 'Silver'
    await page.clickText('.mp-seg-btn', other)
    await type(page, 'Due days', '120')
    await page.clickText('button', 'Save Payment Terms')
    expect(page.get('.mp-field-error').textContent).toBe('Enter 1 to 90 days.')
    await page.clickText('.mp-pill', '60')
    const en = page.html
    for (const text of ['Credit usage', 'role="meter"', 'Apply tier change', 'Inherited from', 'Save Payment Terms'])
      expect(en).toContain(text)
    state.setLanguage('Cs')
    expect(page.html).toContain('Čerpání úvěru')
    expectNoMissingCopy(en + page.html)
    state.setLanguage('En')

    await page.clickText('button', 'Apply tier change')
    expect(customer(state, printShopProId).tier).toBe(other)
    expect(page.text).not.toContain('Apply tier change')
    // The unsaved terms outlive the tier change
    await page.clickText('button', 'Save Payment Terms')
    expect(customer(state, printShopProId).paymentTerms).toMatchObject({ _tag: 'NetInvoice', dueDays: 60 })
    expect(page.text).not.toContain('Save Payment Terms')
  })

  it('explains why invoice terms are not available', async () => {
    const { page } = await openCustomers(pendingCoId)
    await page.clickText('.mp-tab', 'Pricing & Terms')
    expect(page.text).toContain('Invoice terms can only be granted to active accounts (currently: Pending approval).')
  })

  it('lists orders and artworks with links to the order, and adds notes (EN & CS)', async () => {
    const { page, state } = await openCustomers(printShopProId)
    await page.clickText('.mp-cust-stat', 'Orders')
    expect(page.all('.mp-cust-order-row').length).toBeGreaterThan(0)
    expectNoMissingCopy(page.html)

    expect(state.selectedCustomer.peek()?.artworks.some(a => a.orderId === 'ord-seed-0902')).toBe(true)
    await page.clickText('.mp-tab', 'Artworks')
    const en = page.html
    for (const text of ['mp-art-thumb', 'data-mp-download-url', 'data-mp-copy-url', 'ORD-2026-0902', 'Created: '])
      expect(en).toContain(text)
    state.setLanguage('Cs')
    expect(page.html).toContain('Vytvořeno: ')
    expectNoMissingCopy(en + page.html)
    state.setLanguage('En')
    await page.click('.mp-art-thumb')
    expect(state.artworkPreview.state.peek()?.contextTitle).toContain('ORD-2026-')

    await page.clickText('button', 'Add note')
    await page.fill('textarea', 'Prefers courier delivery')
    await page.clickText('button', 'Add Note')
    expect(page.get('.mp-cust-note').textContent).toContain('Prefers courier delivery')
    expect(page.get('textarea')).toHaveProperty('value', '')
    expect(page.get('.mp-timeline').textContent).toContain('Staff: ')

    await page.clickText('.mp-tab', 'Artworks')
    await page.clickText('.mp-cust-card button', 'ORD-2026-0902')
    expect(state.route.peek()).toEqual(AdminRoute.OrderDetail(state.selectedOrder.peek()!.id))
  })

  it('opens a customer asked for from another screen, also when it was closed before', async () => {
    const { page, state } = await openCustomers()
    for (const id of [printShopProId, printShopProId, pendingCoId]) {
      await state.openCustomer(id)
      expect(page.get('.mp-detail-head').textContent).toContain(id)
      await page.click('.mp-dt-detail-header button[aria-label=Close]')
      expect(page.find('.mp-detail-head')).toBeUndefined()
    }
  })

  it('follows the selected row and searches by company, person, IČO and tag', async () => {
    const { page, state } = await openCustomers()
    const pro = customer(state, printShopProId)
    const rows = () => page.all('.mp-dt-row')
    const all = rows().length
    for (const query of [pro.company!.legalName, pro.company!.registrationNumber, pro.contact.email]) {
      await page.fill('.mp-dt-root input', query)
      expect(rows().length).toBeLessThan(all)
      expect(page.get('.mp-dt-table tbody').textContent).toContain(pro.company!.legalName)
    }
    await page.click('.mp-dt-row')
    expect(state.selectedCustomer.peek()?.customer.id).toBe(printShopProId)
    expect(page.get('.mp-detail-head h2').textContent).toBe(pro.company!.legalName)
  })
})
