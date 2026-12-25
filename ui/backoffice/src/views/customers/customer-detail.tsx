import type { CustomerView } from '@mpb/customers-core'
import { CustomerSegment } from '@mpb/shared'
import {
  ActionMenu,
  type ActionMenuHandle,
  type ActionMenuItem,
  Avatar,
  Badge,
  type ConfirmDialogHandle,
  Icon,
  type IconName,
  Palette,
  type Ref,
  ref,
  rowMd,
  run,
  smallText,
  stackMd,
  stackXs,
  TabBar,
  type TabItem,
} from '@mpb/ui-kit'
import { formatMoney, TierBadge } from '@mpb/ui-shared'
import { batch, createMemo, type JSX, Match, Show, Switch } from 'solid-js'
import type { BackofficeState } from '../../state/index.ts'
import { type Texts, textsOf } from '../manager-parts.tsx'
import { CustomerActivityTab } from './customer-activity-tab.tsx'
import { CustomerArtworksTab } from './customer-artworks-tab.tsx'
import { CustomerCommercialTab, makeCommercialEdits } from './customer-commercial-tab.tsx'
import { approveDialog, deactivateDialog, suspendDialog } from './customer-dialogs.ts'
import { ProfileDraft, type Section } from './customer-drafts.ts'
import {
  displayName,
  formatAmounts,
  formatDate,
  latestAudit,
  newestFirst,
  type OrderStats,
  orderStats,
  personName,
  segmentLabel,
  statusLabel,
  statusTone,
} from './customer-format.ts'
import { CustomerOrdersTab } from './customer-orders-tab.tsx'
import { CustomerProfileTab } from './customer-profile-tab.tsx'

export type DetailTab = 'Profile' | 'Commercial' | 'Orders' | 'Artworks' | 'Activity'

/** Detail of one customer. Unsaved edits (section draft, tier, terms, note) belong to it, so they end with the
 * selection; the open tab stays when another customer is selected.
 *
 *   - Header: identity and badges, buttons by status (Approve / Reactivate / Add note) and an overflow menu for rarer
 *     or destructive actions; a status banner; KPI tiles that jump to the tab with the details.
 *   - Tabs: Profile, Pricing & Terms, Orders, Artworks, Notes & Activity.
 */
export function CustomerDetail(props: {
  state: BackofficeState
  customer: CustomerView
  tab: Ref<DetailTab>
  dialog: ConfirmDialogHandle
  menu: ActionMenuHandle
}): JSX.Element {
  const { dialog, menu, state, tab } = props
  const t = textsOf(state.i18n)
  const tr = (key: string) => state.i18n.t(key)
  const c = () => props.customer
  const title = () => displayName(c())
  const profileDraft = ref<ProfileDraft | undefined>(undefined)
  const commercialEdits = makeCommercialEdits()
  const note = ref('')

  const orders = createMemo(() =>
    newestFirst(
      state.orders().filter(o => o.customer.customerId === c().id),
      o => o.placedAt,
    ),
  )
  const stats = createMemo(() => orderStats(orders()))
  const artworks = () => {
    const selected = state.selectedCustomer()
    return selected?.customer.id === c().id ? selected.artworks : []
  }

  const goTab = (next: DetailTab) => {
    menu.close()
    tab.set(next)
  }
  const openEdit = (section: Section) =>
    batch(() => {
      goTab('Profile')
      profileDraft.set(ProfileDraft.from(c(), section))
    })

  /** Editing shortcuts, the pricing deep link and lifecycle actions. */
  const menuItems = (): ActionMenuItem[] => {
    const isOpen = c().status !== 'Deactivated'
    const isActive = c().status === 'Active'
    const edit = (key: string, section: Section): ActionMenuItem => ({
      label: tr(key),
      onClick: () => openEdit(section),
    })
    const items: (ActionMenuItem | false)[] = [
      isOpen && CustomerSegment.isB2b(c().segment) && edit('adm-cust-menu-edit-company', 'Company'),
      isOpen && edit('adm-cust-menu-edit-contacts', 'Contacts'),
      isOpen && edit('adm-cust-menu-edit-addresses', 'Addresses'),
      isOpen && { label: tr('adm-cust-menu-terms'), onClick: () => goTab('Commercial') },
      {
        label: tr('adm-cust-manage-pricing'),
        onClick: () => state.openCustomerPricing(c().id),
        dividerBefore: isOpen,
      },
      isActive && {
        label: tr('adm-cust-suspend'),
        onClick: () => dialog.open(suspendDialog(state, c(), t)),
        tone: 'Amber',
        dividerBefore: true,
      },
      isOpen && {
        label: tr('adm-cust-deactivate'),
        onClick: () => dialog.open(deactivateDialog(state, c(), t)),
        tone: 'Danger',
        dividerBefore: !isActive,
      },
    ]
    return items.filter(item => item !== false)
  }

  const tabs = (): TabItem<DetailTab>[] => [
    { value: 'Profile', label: t.pick('Profile', 'Profil'), count: 1 + c().additionalContacts.length },
    { value: 'Commercial', label: t.pick('Pricing & Terms', 'Ceny a podmínky') },
    { value: 'Orders', label: t.pick('Orders', 'Objednávky'), count: orders().length },
    { value: 'Artworks', label: t.pick('Artworks', 'Tisková data'), count: artworks().length },
    { value: 'Activity', label: t.pick('Notes & Activity', 'Poznámky a aktivita'), count: c().notes.length },
  ]

  const ActivateButton = (p: { icon: IconName; label: string }) => (
    <button class="mp-btn mp-btn-primary mp-btn-sm" onClick={() => dialog.open(approveDialog(state, c(), t))}>
      <Icon name={p.icon} size={14} />
      <span>{p.label}</span>
    </button>
  )

  return (
    <div style={{ ...stackMd, width: '100%' }}>
      <div class="mp-detail-head">
        <div class="mp-detail-head-row">
          <div style={{ ...rowMd, 'min-width': '0', 'flex-grow': '1' }}>
            <Avatar name={title()} size="lg" />
            <div style={{ 'flex-direction': 'column', gap: '2px', 'min-width': '0' }}>
              <h2 style={{ margin: '0', 'font-size': '19px', 'font-weight': '800', color: Palette.ink }}>{title()}</h2>
              <span style={smallText}>{`${personName(c().contact)} · ${c().contact.email}`}</span>
            </div>
          </div>
        </div>
        <div class="mp-detail-tags-row">
          <Badge tone={statusTone[c().status]}>{statusLabel(c().status, t.lang())}</Badge>
          <TierBadge tier={c().tier} />
          <Badge>{segmentLabel(c().segment, t.lang())}</Badge>
          <Show when={c().company}>{company => <Badge>{`IČO ${company().registrationNumber}`}</Badge>}</Show>
          <span style={{ ...smallText, 'font-family': 'monospace' }}>
            {`${c().id} · ${t.pick('since', 'od')} ${formatDate(c().createdAt)}`}
          </span>
        </div>
        <Show when={state.canManage()}>
          <div class="mp-cust-head-actions">
            <Switch>
              <Match when={c().status === 'PendingApproval'}>
                <ActivateButton icon="Check" label={tr('adm-cust-approve')} />
              </Match>
              <Match when={c().status === 'Suspended'}>
                <ActivateButton icon="Play" label={tr('adm-cust-reactivate')} />
              </Match>
            </Switch>
            <button class="mp-btn mp-btn-secondary mp-btn-sm" onClick={() => goTab('Activity')}>
              <Icon name="Message" size={14} />
              <span>{tr('adm-cust-add-note')}</span>
            </button>
            <ActionMenu
              handle={menu}
              key={`cust-${c().id}`}
              label={<span>{tr('adm-cust-more')}</span>}
              items={menuItems()}
            />
          </div>
        </Show>
      </div>
      <StatusBanner customer={c()} t={t} />
      <StatTiles state={state} customer={c()} stats={stats()} t={t} onOpen={goTab} />
      <TabBar items={tabs()} active={tab()} onSelect={goTab} compact />
      <Switch>
        <Match when={tab() === 'Profile'}>
          <CustomerProfileTab state={state} customer={c()} draft={profileDraft} dialog={dialog} />
        </Match>
        <Match when={tab() === 'Commercial'}>
          <CustomerCommercialTab state={state} customer={c()} stats={stats()} edits={commercialEdits} />
        </Match>
        <Match when={tab() === 'Orders'}>
          <CustomerOrdersTab state={state} orders={orders()} stats={stats()} />
        </Match>
        <Match when={tab() === 'Artworks'}>
          <CustomerArtworksTab state={state} artworks={artworks()} />
        </Match>
        <Match when={tab() === 'Activity'}>
          <CustomerActivityTab state={state} customer={c()} note={note} />
        </Match>
      </Switch>
    </div>
  )
}

/** What the status means for staff: awaiting approval, or since when and why the account is suspended / deactivated. */
function StatusBanner(props: { customer: CustomerView; t: Texts }): JSX.Element {
  const { t } = props
  const lastEntry = (action: string): string | undefined => {
    const entry = latestAudit(props.customer, action)
    return entry && `${entry.summary} · ${formatDate(entry.occurredAt)}`
  }
  const banner = (): { tone: string; icon: IconName; title: string; detail: string | undefined } | undefined => {
    switch (props.customer.status) {
      case 'PendingApproval':
        return {
          tone: 'amber',
          icon: 'Clock',
          title: t.pick('Awaiting approval', 'Čeká na schválení'),
          detail: t.pick(
            'Verify company details (Reg. No., VAT ID). Invoice terms can only be granted after approval.',
            'Ověřte firemní údaje (IČO, DIČ). Fakturu se splatností lze povolit až po schválení.',
          ),
        }
      case 'Suspended':
        return {
          tone: 'rose',
          icon: 'Pause',
          title: t.pick('Account suspended', 'Účet je pozastaven'),
          detail: lastEntry('Suspended'),
        }
      case 'Deactivated':
        return {
          tone: 'neutral',
          icon: 'Lock',
          title: t.pick('Account deactivated — read only', 'Účet je deaktivován — pouze pro čtení'),
          detail: lastEntry('Deactivated'),
        }
      default:
        return undefined
    }
  }
  return (
    <Show when={banner()}>
      {b => (
        <div class={`mp-cust-banner mp-cust-banner-${b().tone}`}>
          <Icon name={b().icon} size={16} />
          <div style={{ ...stackXs, 'flex-grow': '1', 'min-width': '0' }}>
            <span style={{ 'font-weight': '800' }}>{b().title}</span>
            <Show when={b().detail}>
              <span style={{ 'font-size': '12px' }}>{b().detail}</span>
            </Show>
          </div>
        </div>
      )}
    </Show>
  )
}

function StatTiles(props: {
  state: BackofficeState
  customer: CustomerView
  stats: OrderStats
  t: Texts
  onOpen: (tab: DetailTab) => void
}): JSX.Element {
  const { t } = props
  const tr = (key: string) => props.state.i18n.t(key)
  const lastOrder = () => {
    const order = props.stats.lastOrder
    return order
      ? `${t.pick('Last', 'Poslední')}: ${formatDate(order.placedAt)}`
      : t.pick('No orders yet', 'Zatím bez objednávek')
  }
  const terms = (): { value: string; detail: string } => {
    const { paymentTerms, tier } = props.customer
    if (paymentTerms._tag === 'PrepaidOnly')
      return { value: t.pick('Prepaid', 'Předem'), detail: `${t.pick('Tier', 'Hladina')} ${tier}` }
    const { amount, currency } = paymentTerms.creditLimit
    return { value: `Net ${paymentTerms.dueDays}`, detail: `Limit ${formatMoney(amount, currency, t.lang())}` }
  }
  const Tile = (p: { label: string; value: string; detail: string; tab: DetailTab }) => (
    <button class="mp-cust-stat" onClick={() => run(() => props.onOpen(p.tab))}>
      <span class="mp-cust-stat-label">{p.label}</span>
      <span class="mp-cust-stat-value mp-num">{p.value}</span>
      <span class="mp-cust-stat-sub">{p.detail}</span>
    </button>
  )
  return (
    <div class="mp-cust-stats">
      <Tile
        label={tr('adm-cust-kpi-orders')}
        value={`${props.stats.count}`}
        detail={`${props.stats.openCount} ${t.pick('in progress', 'rozpracovaných')}`}
        tab="Orders"
      />
      <Tile
        label={tr('adm-cust-kpi-ltv')}
        value={formatAmounts(props.stats.lifetime, t.lang())}
        detail={lastOrder()}
        tab="Orders"
      />
      <Tile
        label={tr('adm-cust-kpi-unpaid')}
        value={formatAmounts(props.stats.unpaid, t.lang())}
        detail={t.pick('Unpaid active orders', 'Neuhrazené aktivní objednávky')}
        tab="Orders"
      />
      <Tile label={tr('adm-cust-terms-label')} value={terms().value} detail={terms().detail} tab="Commercial" />
    </div>
  )
}
