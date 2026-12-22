import { ChargePhase, type PriceEntry, type Pricelist } from '@mpb/pricing-core'
import { Version } from '@mpb/shared'
import {
  Badge,
  type Column,
  DataTable,
  type DataTableState,
  type FilterGroup,
  Palette,
  type Ref,
  rowBetween,
  rowWrap,
  rowXs,
  run,
  smallText,
  stackMd,
  stackXs,
} from '@mpb/ui-kit'
import { formatMoney, Languages } from '@mpb/ui-shared'
import { createMemo, For, type JSX, Show } from 'solid-js'
import type { BackofficeState } from '../../state/index.ts'
import { describeValue } from '../describe-value.ts'
import { DetailHead, type Texts, textsOf } from '../manager-parts.tsx'

/** A price entry with the pricelist it belongs to. */
type EntryRow = { key: string; pricelist: Pricelist; entry: PriceEntry }

/** `1.4` → `1.5`; a version without a trailing number gets `.1`. */
export const bumpVersion = (v: Version): Version => {
  const match = /^(.*\.)?(\d+)$/.exec(v)
  return Version.unsafe(match ? `${match[1] ?? ''}${Number(match[2]) + 1}` : `${v}.1`)
}

export const byCurrency = <A extends { currency: string }>(items: readonly A[]): A[] =>
  items.toSorted((a, b) => (a.currency < b.currency ? -1 : a.currency > b.currency ? 1 : 0))

function PhaseBadge(props: { phase: ChargePhase }): JSX.Element {
  return <Badge tone={props.phase === 'OneTimeSetup' ? 'Amber' : 'Neutral'}>{props.phase}</Badge>
}

const columns = (t: Texts): Column<EntryRow>[] => [
  {
    id: 'pricelist',
    header: t.pick('Pricelist', 'Ceník'),
    sortKey: r => `${r.pricelist.id} ${r.pricelist.currency}`,
    cell: r => (
      <div style={rowXs}>
        <span style={{ 'font-weight': '700', color: Palette.ink }}>{r.pricelist.id}</span>
        <Badge tone="Brand">{r.pricelist.currency}</Badge>
      </div>
    ),
  },
  {
    id: 'id',
    header: t.pick('Rate ID', 'ID sazby'),
    sortKey: r => r.entry.id,
    cell: r => <span style={{ 'font-weight': '600', color: Palette.inkSecondary }}>{r.entry.id}</span>,
  },
  {
    id: 'target',
    header: t.pick('Target', 'Cíl'),
    sortKey: r => describeValue(r.entry.target),
    cell: r => <span style={{ 'font-size': '12px', color: Palette.ink }}>{describeValue(r.entry.target)}</span>,
  },
  {
    id: 'phase',
    header: t.pick('Phase', 'Fáze'),
    sortKey: r => r.entry.phase,
    cell: r => <PhaseBadge phase={r.entry.phase} />,
  },
  {
    id: 'rate',
    header: t.pick('Rate Model', 'Model sazby'),
    sortKey: r => describeValue(r.entry.rate),
    cell: r => (
      <span style={{ 'font-size': '12px', 'font-weight': '700', color: Palette.ink }}>
        {describeValue(r.entry.rate)}
      </span>
    ),
  },
]

const filters = (t: Texts, pricelists: readonly Pricelist[]): FilterGroup<EntryRow>[] => [
  {
    id: 'pricelist',
    label: t.pick('Pricelist', 'Ceník'),
    options: pricelists.map(pl => ({
      id: pl.id,
      label: `${pl.id} (${pl.currency})`,
      predicate: r => r.pricelist.id === pl.id,
    })),
  },
  {
    id: 'phase',
    label: t.pick('Phase', 'Fáze'),
    options: ChargePhase.options.map(ph => ({ id: ph, label: ph, predicate: r => r.entry.phase === ph })),
  },
]

/** The active pricelists (header cards) and every rate of all of them in one table. */
export function Pricelists(props: { state: BackofficeState; table: Ref<DataTableState<string>> }): JSX.Element {
  const t = textsOf(props.state.i18n)
  const pricelists = createMemo(() => byCurrency(props.state.pricelists()))
  const rows = createMemo(() =>
    pricelists().flatMap(pricelist =>
      pricelist.entries.map((entry): EntryRow => ({ key: `${pricelist.id}:${entry.id}`, pricelist, entry })),
    ),
  )
  return (
    <div style={stackMd}>
      <div style={rowWrap}>
        <For each={pricelists()}>{pl => <PricelistCard state={props.state} pricelist={pl} />}</For>
      </div>
      <DataTable
        tableId="pricing.pricelistEntries"
        title={<span>{t.pick('Pricelist Rate Entries', 'Položky ceníků')}</span>}
        rows={rows()}
        rowKey={r => r.key}
        columns={columns(t)}
        state={props.table}
        searchPlaceholder={t.pick(
          'Search rate ID, material, method, finish, or rate...',
          'Hledat ID sazby, materiál, metodu, zušlechtění nebo sazbu...',
        )}
        matchesSearch={(r, q) =>
          [r.entry.id, r.pricelist.id, describeValue(r.entry.target), describeValue(r.entry.rate)].some(text =>
            text.toLowerCase().includes(q),
          )
        }
        filterGroups={filters(t, pricelists())}
        detailTitle={r => `${r.pricelist.id} · ${r.entry.id}`}
        renderDetail={row => (
          <div style={stackMd}>
            <DetailHead
              title={row().entry.id}
              tags={
                <>
                  <Badge tone="Brand">{`${row().pricelist.id} v${row().pricelist.version}`}</Badge>
                  <Badge>{row().pricelist.currency}</Badge>
                  <PhaseBadge phase={row().entry.phase} />
                </>
              }
            />
            <div style={stackXs}>
              <span style={{ 'font-size': '13px', color: Palette.ink }}>
                {`${t.pick('Target', 'Cíl')}: ${describeValue(row().entry.target)}`}
              </span>
              <span style={smallText}>{`${t.pick('Scope', 'Rozsah (Scope)')}: ${describeScope(row().entry, t)}`}</span>
              <span style={{ 'font-size': '13px', 'font-weight': '700', color: Palette.brand }}>
                {`${t.pick('Rate Model', 'Cenový model')}: ${describeValue(row().entry.rate)}`}
              </span>
            </div>
          </div>
        )}
        emptyMessage={t.pick('No pricelist entries match the current filter.', 'Žádné sazby neodpovídají filtru.')}
        locale={Languages.toLocale(t.lang())}
      />
    </div>
  )
}

const describeScope = ({ scope }: PriceEntry, t: Texts): string =>
  Object.values(scope).some(id => id !== undefined) ? describeValue(scope) : t.pick('all products', 'všechny produkty')

function PricelistCard(props: { state: BackofficeState; pricelist: Pricelist }): JSX.Element {
  const t = textsOf(props.state.i18n)
  const pl = () => props.pricelist
  return (
    <div class="mp-card" style={{ 'flex-grow': '1', 'min-width': '280px', gap: '8px' }}>
      <div style={{ ...rowBetween, 'flex-wrap': 'wrap' }}>
        <div style={rowXs}>
          <span style={{ 'font-weight': '800', color: Palette.ink }}>{`${pl().id} (${pl().currency})`}</span>
          <Badge tone="Brand">{`v${pl().version}`}</Badge>
        </div>
        <Show when={props.state.canManage()}>
          <button
            class="mp-btn mp-btn-secondary mp-btn-sm"
            onClick={() => run(() => props.state.savePricelist({ ...pl(), version: bumpVersion(pl().version) }))}
          >
            {t.pick('Bump Version', 'Navýšit verzi')}
          </button>
        </Show>
      </div>
      <div style={rowWrap}>
        <Badge>{`${pl().entries.length} ${t.pick('rates', 'sazeb')}`}</Badge>
        <Badge>{`VAT ${pl().taxPolicy.defaultRate}%`}</Badge>
        <Badge>{`${pl().volumeCurves.length} ${t.pick('vol. curves', 'obj. křivek')}`}</Badge>
        <Show when={pl().minimumOrderNet}>
          {min => <Badge tone="Amber">{`Min: ${formatMoney(min(), pl().currency, t.lang())}`}</Badge>}
        </Show>
      </div>
    </div>
  )
}
