import { CustomerStatus, type CustomerView } from '@mpb/customers-core'
import { type CustomerId, CustomerSegment, CustomerTier } from '@mpb/shared'
import {
  ActionMenuHandle,
  Badge,
  type Column,
  ConfirmDialog,
  ConfirmDialogHandle,
  DataTable,
  type FilterGroup,
  makeTableState,
  Palette,
  ref,
  smallText,
} from '@mpb/ui-kit'
import { formatMoney, Languages, TierBadge } from '@mpb/ui-shared'
import { batch, createEffect, type JSX } from 'solid-js'
import type { BackofficeState } from '../state/index.ts'
import { CustomerCreateForm, CustomerCreatePane } from './customers/customer-create-form.tsx'
import { CustomerDetail, type DetailTab } from './customers/customer-detail.tsx'
import { displayName, personName, segmentLabel, statusLabel, statusTone } from './customers/customer-format.ts'
import { type Texts, textsOf } from './manager-parts.tsx'

const columns = (t: Texts): Column<CustomerView>[] => [
  {
    id: 'name',
    header: t.pick('Customer / Company', 'Zákazník / Firma'),
    sortKey: displayName,
    cell: c => (
      <div style={{ 'flex-direction': 'column', gap: '2px' }}>
        <span style={{ 'font-weight': '700', color: Palette.ink }}>{displayName(c)}</span>
        <span style={smallText}>{`${personName(c.contact)} · ${c.contact.email}`}</span>
      </div>
    ),
  },
  {
    id: 'segment',
    header: 'Segment',
    sortKey: c => c.segment,
    cell: c => <Badge>{segmentLabel(c.segment, t.lang())}</Badge>,
  },
  {
    id: 'tier',
    header: t.pick('Tier', 'Cenová hladina'),
    numericSortKey: c => CustomerTier.options.indexOf(c.tier),
    cell: c => <TierBadge tier={c.tier} />,
  },
  {
    id: 'status',
    header: t.pick('Status', 'Stav'),
    sortKey: c => c.status,
    cell: c => <Badge tone={statusTone[c.status]}>{statusLabel(c.status, t.lang())}</Badge>,
  },
  {
    id: 'terms',
    header: t.pick('Payment Terms', 'Platební podmínky'),
    // Invoice customers by due days, then the prepaid ones.
    numericSortKey: ({ paymentTerms }) =>
      paymentTerms._tag === 'NetInvoice' ? paymentTerms.dueDays : Number.MAX_SAFE_INTEGER,
    cell: ({ paymentTerms }) =>
      paymentTerms._tag === 'NetInvoice' ? (
        <div style={{ 'flex-direction': 'column', gap: '1px' }}>
          <Badge tone="Emerald">{`Net-${paymentTerms.dueDays}`}</Badge>
          <span style={smallText}>
            {formatMoney(paymentTerms.creditLimit.amount, paymentTerms.creditLimit.currency, t.lang())}
          </span>
        </div>
      ) : (
        <Badge>{t.pick('Prepaid', 'Předem')}</Badge>
      ),
  },
  {
    id: 'contacts',
    header: t.pick('Contacts', 'Kontakty'),
    numericSortKey: c => 1 + c.additionalContacts.length,
    alignRight: true,
    cell: c => (
      <span style={{ 'font-weight': '700', color: Palette.inkSecondary }}>{1 + c.additionalContacts.length}</span>
    ),
  },
]

const filters = (t: Texts): FilterGroup<CustomerView>[] => [
  {
    id: 'status',
    label: t.pick('Status', 'Stav účtu'),
    options: CustomerStatus.options.map(status => ({
      id: status,
      label: statusLabel(status, t.lang()),
      predicate: c => c.status === status,
    })),
  },
  {
    id: 'tier',
    label: t.pick('Tier', 'Cenová hladina'),
    options: CustomerTier.options.map(tier => ({ id: tier, label: tier, predicate: c => c.tier === tier })),
  },
  {
    id: 'segment',
    label: 'Segment',
    options: CustomerSegment.options.map(segment => ({
      id: segment,
      label: segmentLabel(segment, t.lang()),
      predicate: c => c.segment === segment,
    })),
  },
]

const matchesSearch = (c: CustomerView, query: string): boolean =>
  [
    c.id,
    c.company?.legalName,
    c.company?.registrationNumber,
    ...c.tags,
    ...[c.contact, ...c.additionalContacts].flatMap(cp => [cp.firstName, cp.lastName, personName(cp), cp.email]),
  ].some(text => text?.toLowerCase().includes(query))

/** Customer accounts & B2B approvals: a master/detail table whose create pane holds the registration form. */
export function CustomerManagerView(props: { state: BackofficeState }): JSX.Element {
  const { state } = props
  const t = textsOf(state.i18n)
  const dialog = new ConfirmDialogHandle()
  const menu = new ActionMenuHandle()
  const tab = ref<DetailTab>('Profile')
  const createForm = new CustomerCreateForm(state)
  const table = makeTableState<CustomerId>({ defaultSort: { columnId: 'name', ascending: true } })
  const open = (id: CustomerId | undefined) => table.update(s => ({ ...s, isCreating: false, selectedKey: id }))
  open(state.selectedCustomer.peek()?.customer.id)
  // Arriving from elsewhere, e.g. the dashboard approval queue. The screen outlives its visits, so this may come later.
  createEffect(() => {
    const id = state.customerToOpen()
    if (id === undefined) return
    open(id)
    state.customerToOpen.set(undefined)
  })

  return (
    <>
      <DataTable
        tableId="customers"
        title={<span>{state.i18n.t('adm-cust-title')}</span>}
        subtitle={<span>{state.i18n.t('adm-cust-subtitle')}</span>}
        rows={state.customers()}
        rowKey={c => c.id}
        columns={columns(t)}
        state={table}
        searchPlaceholder={t.pick(
          'Search name, email, company, IČO, or contact person...',
          'Hledat jméno, e-mail, firmu, IČO nebo kontaktní osobu...',
        )}
        matchesSearch={matchesSearch}
        filterGroups={filters(t)}
        onRowSelect={c => {
          menu.close()
          return state.selectCustomer(c.id)
        }}
        renderDetail={customer => (
          <CustomerDetail state={state} customer={customer()} tab={tab} dialog={dialog} menu={menu} />
        )}
        detailTitle={c => `${t.pick('Customer', 'Zákazník')} · ${c.id}`}
        createConfig={
          state.canManage()
            ? {
                buttonLabel: <span>{state.i18n.t('adm-cust-register-new')}</span>,
                title: <span>{state.i18n.t('adm-cust-register-title')}</span>,
                renderForm: close => (
                  <CustomerCreatePane
                    state={state}
                    form={createForm}
                    onCreated={id =>
                      batch(() => {
                        tab.set('Profile')
                        open(id)
                      })
                    }
                    onCancel={close}
                  />
                ),
              }
            : undefined
        }
        emptyMessage={t.pick(
          'No customers match the current filters.',
          'Aktuálním filtrům neodpovídají žádní zákazníci.',
        )}
        locale={Languages.toLocale(t.lang())}
      />
      <ConfirmDialog handle={dialog} />
    </>
  )
}
