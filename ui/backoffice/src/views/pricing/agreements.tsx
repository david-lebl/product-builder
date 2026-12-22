import type { AgreementTarget, CustomerPriceAgreement } from '@mpb/pricing-core'
import { type Currency, type CustomerId, deepEqual } from '@mpb/shared'
import {
  ActionMenu,
  type ActionMenuHandle,
  type ActionMenuItem,
  Badge,
  type Column,
  type ConfirmDialogHandle,
  DataTable,
  type DataTableState,
  type FilterGroup,
  labelStyle,
  Palette,
  type Ref,
  ref,
  rowBetween,
  rowXs,
  smallText,
  stackMd,
  stackSm,
} from '@mpb/ui-kit'
import { formatMoney, Languages, TierBadge } from '@mpb/ui-shared'
import { type Accessor, createEffect, createMemo, type JSX, Show } from 'solid-js'
import { AgreementDraft } from '../../pricing/agreement-draft.ts'
import type { BackofficeState } from '../../state/index.ts'
import { AgreementSession } from '../agreement/agreement-session.ts'
import { AgreementSummary } from '../agreement/agreement-summary.tsx'
import { AgreementEditorView } from '../agreement-editor-view.tsx'
import { displayName } from '../customers/customer-format.ts'
import { DetailHead, type Texts, textsOf } from '../manager-parts.tsx'

/** Editor state of the agreements tab; owned by the manager, so unsaved edits survive switching tabs. */
export const makeAgreementEditors = (state: BackofficeState) => {
  let blank = newDraft(state.pricingFocusCustomerId.peek())
  const create = new AgreementSession(blank)
  // An untouched new agreement follows the customer the screen is focused on.
  createEffect(() => {
    const next = newDraft(state.pricingFocusCustomerId())
    if (deepEqual(create.draft.peek(), blank) && create.mode.peek() === 'Form') create.load(next)
    blank = next
  })
  return {
    create,
    clearCreate: () => create.load(blank),
    edit: new AgreementSession(),
    /** Key of the agreement being edited in the detail pane. */
    editingKey: ref<string | undefined>(undefined),
  }
}
export type AgreementEditors = ReturnType<typeof makeAgreementEditors>

/** A new agreement: for the given customer, otherwise for a tier. */
const newDraft = (customerId: CustomerId | undefined): AgreementDraft =>
  AgreementDraft.make(customerId ? { targetKind: 'Customer', customerId } : {})

const isEditing = (editors: AgreementEditors, a: CustomerPriceAgreement) =>
  editors.editingKey() === AgreementDraft.keyOf(a)

const scopedCount = (a: CustomerPriceAgreement): number =>
  [a.categoryDiscounts, a.materialDiscounts, a.finishDiscounts, a.fixedMaterialRates].reduce(
    (count, rules) => count + Object.keys(rules).length,
    a.customVolumeCurves?.length ?? 0,
  )

const columns = (t: Texts, targetName: (target: AgreementTarget) => string): Column<CustomerPriceAgreement>[] => [
  {
    id: 'target',
    header: t.pick('Target', 'Cíl smlouvy'),
    sortKey: a => targetName(a.target),
    cell: ({ target }) => (
      <div style={rowXs}>
        {target._tag === 'TierDefault' ? (
          <>
            <TierBadge tier={target.tier} />
            <span style={smallText}>{t.pick('Tier Default', 'Výchozí pro hladinu')}</span>
          </>
        ) : (
          <>
            <Badge tone="Brand">{t.pick('Customer', 'Zákazník')}</Badge>
            <span style={{ 'font-weight': '700', color: Palette.ink }}>{targetName(target)}</span>
          </>
        )}
      </div>
    ),
  },
  {
    id: 'currency',
    header: t.pick('Currency', 'Měna'),
    sortKey: a => a.currency,
    cell: a => <Badge>{a.currency}</Badge>,
  },
  {
    id: 'global',
    header: t.pick('Global Discount', 'Globální sleva'),
    numericSortKey: a => a.globalDiscount ?? 0,
    cell: a =>
      a.globalDiscount ? <Badge tone="Emerald">{`${a.globalDiscount}%`}</Badge> : <span style={smallText}>—</span>,
  },
  {
    id: 'minOrder',
    header: t.pick('Min Order Override', 'Min. objednávka'),
    numericSortKey: a => a.minimumOrderOverride ?? 0,
    cell: a =>
      a.minimumOrderOverride ? (
        <span style={{ 'font-weight': '600', color: Palette.ink }}>
          {formatMoney(a.minimumOrderOverride, a.currency, t.lang())}
        </span>
      ) : (
        <span style={smallText}>—</span>
      ),
  },
  {
    id: 'scoped',
    header: t.pick('Scoped Discounts', 'Položkové slevy'),
    numericSortKey: scopedCount,
    alignRight: true,
    cell: a => (scopedCount(a) > 0 ? <Badge tone="Brand">{scopedCount(a)}</Badge> : <span style={smallText}>0</span>),
  },
]

const currencies: readonly Currency[] = ['CZK', 'USD']
const filters = (t: Texts): FilterGroup<CustomerPriceAgreement>[] => [
  {
    id: 'targetType',
    label: t.pick('Target Type', 'Typ cíle'),
    options: [
      {
        id: 'Customer',
        label: t.pick('Customer', 'Zákazník'),
        predicate: a => a.target._tag === 'SpecificCustomer',
      },
      { id: 'Tier', label: t.pick('Tier', 'Hladina'), predicate: a => a.target._tag === 'TierDefault' },
    ],
  },
  {
    id: 'currency',
    label: t.pick('Currency', 'Měna'),
    options: currencies.map(c => ({ id: c, label: c, predicate: a => a.currency === c })),
  },
]

type AgreementsProps = {
  state: BackofficeState
  table: Ref<DataTableState<string>>
  editors: AgreementEditors
  dialog: ConfirmDialogHandle
  menu: ActionMenuHandle
}

/** B2B price agreements, optionally narrowed to those that apply to one customer (deep link from the customer screen). */
export function Agreements(props: AgreementsProps): JSX.Element {
  const { editors, state } = props
  const t = textsOf(state.i18n)
  const customer = (id: string) => state.customers().find(c => c.id === id)
  const targetName = (target: AgreementTarget): string => {
    if (target._tag === 'TierDefault') return `Tier: ${target.tier}`
    const c = customer(target.customerId)
    return c ? `${displayName(c)} (${c.id})` : `Customer: ${target.customerId}`
  }
  const focused = () => state.pricingFocusCustomerId()
  const rows = createMemo(() => {
    const id = focused()
    if (!id) return state.agreements()
    const tier = customer(id)?.tier
    return state
      .agreements()
      .filter(({ target }) => (target._tag === 'TierDefault' ? target.tier === tier : target.customerId === id))
  })

  return (
    <div style={stackMd}>
      <Show when={focused()}>
        {id => (
          <div
            style={{
              ...rowBetween,
              'flex-wrap': 'wrap',
              padding: '10px 14px',
              'border-radius': '12px',
              'background-color': Palette.brandSoft,
              border: `1px solid ${Palette.brandBorder}`,
            }}
          >
            <span style={{ 'font-size': '13px', 'font-weight': '700', color: Palette.brandDark }}>
              {`${t.pick('Filtered for customer', 'Filtrováno pro zákazníka')}: ${targetName({ _tag: 'SpecificCustomer', customerId: id() })}`}
            </span>
            <button
              class="mp-btn mp-btn-secondary mp-btn-sm"
              onClick={() => state.pricingFocusCustomerId.set(undefined)}
            >
              {t.pick('Show All Agreements', 'Zobrazit všechny smlouvy')}
            </button>
          </div>
        )}
      </Show>
      <DataTable
        tableId="pricing.agreements"
        title={<span>{t.pick('B2B Price Agreements', 'B2B cenové smlouvy')}</span>}
        rows={rows()}
        rowKey={AgreementDraft.keyOf}
        columns={columns(t, targetName)}
        state={props.table}
        searchPlaceholder={t.pick('Search customer, tier, or currency...', 'Hledat zákazníka, hladinu nebo měnu...')}
        matchesSearch={(a, q) => [targetName(a.target), a.currency].some(text => text.toLowerCase().includes(q))}
        filterGroups={filters(t)}
        detailTitle={a => `${targetName(a.target)} (${a.currency})`}
        createConfig={
          state.canManage()
            ? {
                buttonLabel: <span>{`+ ${state.i18n.t('adm-pri-agr-create')}`}</span>,
                title: <span>{state.i18n.t('adm-pri-agr-create')}</span>,
                renderForm: close => (
                  <AgreementEditorView
                    state={state}
                    session={editors.create}
                    defaultCustomerId={focused()}
                    onDone={() => {
                      editors.clearCreate()
                      close()
                    }}
                  />
                ),
              }
            : undefined
        }
        renderDetail={agreement => <AgreementDetail {...props} agreement={agreement} targetName={targetName} />}
        emptyMessage={t.pick('No B2B agreements match the current filter.', 'Žádné B2B smlouvy neodpovídají filtru.')}
        locale={Languages.toLocale(t.lang())}
      />
    </div>
  )
}

function AgreementDetail(
  props: AgreementsProps & {
    agreement: Accessor<CustomerPriceAgreement>
    targetName: (target: AgreementTarget) => string
  },
): JSX.Element {
  const { editors, state } = props
  const t = textsOf(state.i18n)
  const a = () => props.agreement()
  const editing = () => isEditing(editors, a()) && state.canManage()

  const startEdit = () => {
    editors.edit.load(AgreementDraft.from(a()))
    editors.editingKey.set(AgreementDraft.keyOf(a()))
  }
  const startJsonEdit = () => {
    editors.edit.loadJson(a())
    editors.editingKey.set(AgreementDraft.keyOf(a()))
  }
  const confirmDelete = () => {
    const { target, currency } = a()
    const name = `${props.targetName(target)} (${currency})`
    props.dialog.open({
      title: t.pick('Delete Price Agreement', 'Smazat cenovou smlouvu'),
      message: t.pick(`Delete agreement for ${name}?`, `Smazat smlouvu pro ${name}?`),
      confirmLabel: t.pick('Delete', 'Smazat'),
      cancelLabel: t.pick('Cancel', 'Zrušit'),
      tone: 'Danger',
      onConfirm: () => state.deleteAgreement(target, currency),
    })
  }
  const menuItems = (): ActionMenuItem[] => [
    ...(editing()
      ? []
      : [{ label: state.i18n.t('adm-pri-agr-edit'), onClick: startEdit, tone: 'Primary' } satisfies ActionMenuItem]),
    { label: state.i18n.t('adm-pri-agr-edit-json'), onClick: startJsonEdit },
    { label: state.i18n.t('adm-cat-delete'), onClick: confirmDelete, tone: 'Danger', dividerBefore: true },
  ]
  const tier = () => {
    const { target } = a()
    return target._tag === 'TierDefault' ? target.tier : undefined
  }

  return (
    <div style={stackMd}>
      <DetailHead
        title={props.targetName(a().target)}
        action={
          <Show when={state.canManage()}>
            <ActionMenu
              handle={props.menu}
              key={`agr-${AgreementDraft.keyOf(a())}`}
              label={<span>{t.pick('Actions', 'Akce')}</span>}
              items={menuItems()}
            />
          </Show>
        }
        tags={
          <>
            <Show when={tier()} fallback={<Badge tone="Brand">{t.pick('Customer', 'Zákazník')}</Badge>}>
              {value => <TierBadge tier={value()} />}
            </Show>
            <Badge>{a().currency}</Badge>
            <Show when={a().globalDiscount}>
              {d => <Badge tone="Emerald">{`${t.pick('Global', 'Globální')} −${d()}%`}</Badge>}
            </Show>
            <Show when={a().minimumOrderOverride}>
              {min => <Badge tone="Amber">{`Min: ${formatMoney(min(), a().currency, t.lang())}`}</Badge>}
            </Show>
          </>
        }
      />
      <Show
        when={editing()}
        fallback={
          <div style={stackSm}>
            <span style={labelStyle}>{state.i18n.t('adm-pri-agr-rules')}</span>
            <AgreementSummary agreement={a()} catalog={state.catalog()} lang={t.lang()} />
            <Show when={state.canManage()}>
              <div>
                <button class="mp-btn mp-btn-secondary mp-btn-sm" onClick={startEdit}>
                  {state.i18n.t('adm-pri-agr-edit')}
                </button>
              </div>
            </Show>
          </div>
        }
      >
        <AgreementEditorView
          state={state}
          session={editors.edit}
          original={a()}
          onDone={() => editors.editingKey.set(undefined)}
        />
      </Show>
    </div>
  )
}
