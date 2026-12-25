import { PromoCode, type PromoLifecycleStatus } from '@mpb/pricing-core'
import { type DiscountCodeId, Instant } from '@mpb/shared'
import {
  ActionMenu,
  type ActionMenuHandle,
  type ActionMenuItem,
  Badge,
  type BadgeTone,
  type Column,
  type ConfirmDialogHandle,
  DataTable,
  type DataTableState,
  type FilterGroup,
  Palette,
  type Ref,
  rowWrap,
  smallText,
  stackMd,
  stackXs,
} from '@mpb/ui-kit'
import { formatInstant, formatMoney, Languages } from '@mpb/ui-shared'
import { type JSX, Show } from 'solid-js'
import type { BackofficeState } from '../../state/index.ts'
import { DetailHead, type Texts, textsOf } from '../manager-parts.tsx'
import { PromoCreateForm, type PromoForm } from './promo-create-form.tsx'

const statusNow = (p: PromoCode): PromoLifecycleStatus => PromoCode.lifecycleStatus(p, Instant.now())

const statusTones: Record<PromoLifecycleStatus, BadgeTone> = {
  Active: 'Emerald',
  Expired: 'Rose',
  Exhausted: 'Amber',
  Inactive: 'Neutral',
}
const statusCs: Record<PromoLifecycleStatus, { one: string; many: string }> = {
  Active: { one: 'Aktivní', many: 'Aktivní' },
  Expired: { one: 'Expirovaný', many: 'Expirované' },
  Exhausted: { one: 'Vyčerpaný', many: 'Vyčerpané' },
  Inactive: { one: 'Neaktivní', many: 'Neaktivní' },
}

function StatusBadge(props: { promo: PromoCode; texts: Texts }): JSX.Element {
  const status = () => statusNow(props.promo)
  return <Badge tone={statusTones[status()]}>{props.texts.pick(status(), statusCs[status()].one)}</Badge>
}

const benefitLabel = ({ benefit: b }: PromoCode, t: Texts): string => {
  switch (b._tag) {
    case 'PercentageOff':
      return `${b.percent}% OFF`
    case 'FixedAmountOff':
      return `−${formatMoney(b.amount.amount, b.amount.currency, t.lang())}`
    case 'FreeDelivery':
      return t.pick('Free Delivery', 'Doprava zdarma')
  }
}

const usage = ({ constraints: c }: PromoCode): string => `${c.currentUses} / ${c.maxUses ?? '∞'}`

const columns = (t: Texts): Column<PromoCode>[] => [
  {
    id: 'code',
    header: t.pick('Code', 'Kód'),
    sortKey: p => p.code,
    cell: p => <span style={{ 'font-weight': '800', color: Palette.ink }}>{p.code}</span>,
  },
  {
    id: 'benefit',
    header: t.pick('Benefit', 'Sleva'),
    sortKey: p => benefitLabel(p, t),
    cell: p => <Badge tone="Brand">{benefitLabel(p, t)}</Badge>,
  },
  {
    id: 'lifecycle',
    header: t.pick('Status', 'Stav'),
    sortKey: statusNow,
    cell: p => <StatusBadge promo={p} texts={t} />,
  },
  {
    id: 'uses',
    header: t.pick('Uses', 'Využití'),
    numericSortKey: p => p.constraints.currentUses,
    cell: p => <span style={smallText}>{usage(p)}</span>,
  },
  {
    id: 'createdAt',
    header: t.pick('Created At', 'Vytvořeno'),
    sortKey: p => p.createdAt,
    cell: p => <span style={smallText}>{formatInstant(p.createdAt)}</span>,
  },
  {
    id: 'expiresAt',
    header: t.pick('Expires At', 'Platnost do'),
    sortKey: p => p.constraints.validUntil ?? '9999',
    cell: ({ constraints: { validUntil } }) => (
      <span style={smallText}>{validUntil ? formatInstant(validUntil) : t.pick('No expiry', 'Bez omezení')}</span>
    ),
  },
]

const lifecycles: readonly PromoLifecycleStatus[] = ['Active', 'Expired', 'Exhausted', 'Inactive']
const filters = (t: Texts): FilterGroup<PromoCode>[] => [
  {
    id: 'lifecycle',
    label: t.pick('Lifecycle', 'Stav kódu'),
    options: lifecycles.map(s => ({
      id: s,
      label: t.pick(s, statusCs[s].many),
      predicate: p => statusNow(p) === s,
    })),
  },
]

export function PromoCodes(props: {
  state: BackofficeState
  table: Ref<DataTableState<DiscountCodeId>>
  form: PromoForm
  dialog: ConfirmDialogHandle
  menu: ActionMenuHandle
}): JSX.Element {
  const { i18n } = props.state
  const t = textsOf(i18n)

  const confirmDelete = (p: PromoCode) =>
    props.dialog.open({
      title: t.pick('Delete Promo Code', 'Smazat slevový kód'),
      message: t.pick(`Delete promo code “${p.code}”?`, `Opravdu chcete smazat slevový kód „${p.code}“?`),
      confirmLabel: t.pick('Delete', 'Smazat'),
      cancelLabel: t.pick('Cancel', 'Zrušit'),
      tone: 'Danger',
      onConfirm: () => props.state.deletePromoCode(p.id),
    })
  const menuItems = (p: PromoCode): ActionMenuItem[] => [
    {
      label: i18n.t(p.isActive ? 'adm-pri-promo-deactivate' : 'adm-pri-promo-activate'),
      onClick: () => props.state.togglePromoActive(p.id, !p.isActive),
      tone: p.isActive ? 'Amber' : 'Primary',
    },
    { label: i18n.t('adm-cat-delete'), onClick: () => confirmDelete(p), tone: 'Danger', dividerBefore: true },
  ]

  return (
    <DataTable
      tableId="pricing.promoCodes"
      title={<span>{t.pick('Promo Codes', 'Slevové kódy')}</span>}
      rows={props.state.promoCodes()}
      rowKey={p => p.id}
      columns={columns(t)}
      state={props.table}
      searchPlaceholder={t.pick('Search promo code or benefit...', 'Hledat kód nebo typ slevy...')}
      matchesSearch={(p, q) => [p.code, p.id, benefitLabel(p, t)].some(text => text.toLowerCase().includes(q))}
      filterGroups={filters(t)}
      detailTitle={p => p.code}
      createConfig={
        props.state.canManage()
          ? {
              buttonLabel: <span>{`+ ${i18n.t('adm-pri-promo-create')}`}</span>,
              title: <span>{i18n.t('adm-pri-promo-create')}</span>,
              renderForm: close => <PromoCreateForm state={props.state} form={props.form} onClose={close} />,
            }
          : undefined
      }
      renderDetail={promo => {
        const constraints = () => promo().constraints
        const listed = (label: string, values: readonly string[]) => (
          <Show when={values.length > 0}>
            <Badge>{`${label}: ${values.join(', ')}`}</Badge>
          </Show>
        )
        return (
          <div style={stackMd}>
            <DetailHead
              title={promo().code}
              action={
                <Show when={props.state.canManage()}>
                  <ActionMenu
                    handle={props.menu}
                    key={`promo-${promo().id}`}
                    label={<span>{t.pick('Actions', 'Akce')}</span>}
                    items={menuItems(promo())}
                  />
                </Show>
              }
              tags={
                <>
                  <Badge tone="Brand">{benefitLabel(promo(), t)}</Badge>
                  <StatusBadge promo={promo()} texts={t} />
                  <Badge>{promo().id}</Badge>
                </>
              }
            />
            <div style={stackXs}>
              <span style={smallText}>{`${t.pick('Created', 'Vytvořeno')}: ${formatInstant(promo().createdAt)}`}</span>
              <span style={smallText}>{`${t.pick('Usage', 'Využití')}: ${usage(promo())}`}</span>
              <Show when={constraints().validFrom}>
                {at => (
                  <span style={smallText}>{`${t.pick('Valid From', 'Platnost od')}: ${formatInstant(at())}`}</span>
                )}
              </Show>
              <Show when={constraints().validUntil}>
                {at => (
                  <span style={smallText}>{`${t.pick('Valid Until', 'Platnost do')}: ${formatInstant(at())}`}</span>
                )}
              </Show>
            </div>
            <div style={rowWrap}>
              <Show when={constraints().minimumOrderNet}>
                {min => <Badge tone="Amber">{`Min net: ${min()}`}</Badge>}
              </Show>
              {listed('Segments', constraints().allowedSegments)}
              {listed('Categories', constraints().allowedCategories)}
            </div>
          </div>
        )
      }}
      emptyMessage={t.pick('No promo codes match the current filter.', 'Žádné slevové kódy neodpovídají filtru.')}
      locale={Languages.toLocale(t.lang())}
    />
  )
}
