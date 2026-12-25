import { type CompatibilityRule, type RuleId, RuleSeverity } from '@mpb/catalog-core'
import { LocalizedString } from '@mpb/shared'
import {
  Badge,
  type Column,
  DataTable,
  type DataTableState,
  type FilterGroup,
  Palette,
  type Ref,
  smallText,
  stackMd,
  stackXs,
} from '@mpb/ui-kit'
import { Languages } from '@mpb/ui-shared'
import { type JSX, Show } from 'solid-js'
import type { BackofficeState } from '../../state/index.ts'
import { describeValue } from '../describe-value.ts'
import { AmberHint, DetailHead, type Texts, textsOf } from '../manager-parts.tsx'
import {
  AvailabilityBadge,
  AvailabilityToggle,
  anyContains,
  availabilityColumn,
  availabilityFilter,
} from './catalog-parts.tsx'

function SeverityBadge(props: { severity: RuleSeverity }): JSX.Element {
  return <Badge tone={props.severity === 'Error' ? 'Rose' : 'Amber'}>{props.severity}</Badge>
}

const columns = (t: Texts): Column<CompatibilityRule>[] => [
  {
    id: 'id',
    header: t.pick('Rule ID', 'ID pravidla'),
    sortKey: r => r.id,
    cell: r => <span style={{ 'font-weight': '700', color: Palette.ink }}>{r.id}</span>,
  },
  availabilityColumn(t),
  {
    id: 'severity',
    header: t.pick('Severity', 'Závažnost'),
    sortKey: r => r.severity,
    cell: r => <SeverityBadge severity={r.severity} />,
  },
  {
    id: 'scope',
    header: t.pick('Scope', 'Rozsah'),
    sortKey: r => describeValue(r.scope),
    cell: r => <Badge>{describeValue(r.scope)}</Badge>,
  },
  {
    id: 'reason',
    header: t.pick('Reason', 'Důvod / Zpráva'),
    sortKey: r => LocalizedString.text(r.reason, t.lang()),
    cell: r => (
      <span style={{ 'font-size': '12px', color: Palette.inkSecondary }}>
        {LocalizedString.text(r.reason, t.lang())}
      </span>
    ),
  },
]

const filters = (t: Texts): FilterGroup<CompatibilityRule>[] => [
  availabilityFilter(t),
  {
    id: 'severity',
    label: t.pick('Severity', 'Závažnost'),
    options: RuleSeverity.options.map(s => ({ id: s, label: s, predicate: r => r.severity === s })),
  },
]

export function RulesTable(props: { state: BackofficeState; table: Ref<DataTableState<RuleId>> }): JSX.Element {
  const t = textsOf(props.state.i18n)
  return (
    <DataTable
      tableId="catalog.rules"
      title={<span>{t.pick('Compatibility Rules', 'Pravidla kompatibility')}</span>}
      rows={props.state.ruleset()?.rules ?? []}
      rowKey={r => r.id}
      columns={columns(t)}
      state={props.table}
      searchPlaceholder={t.pick('Search rule ID, scope, or reason...', 'Hledat pravidlo nebo důvod...')}
      matchesSearch={(r, q) => anyContains(q, r.id, r.reason, describeValue(r.scope))}
      filterGroups={filters(t)}
      detailTitle={r => r.id}
      renderDetail={rule => (
        <div style={stackMd}>
          <DetailHead
            title={rule().id}
            action={
              <AvailabilityToggle
                state={props.state}
                enabled={rule().enabled}
                onToggle={() => props.state.upsertRule({ ...rule(), enabled: !rule().enabled })}
              />
            }
            tags={
              <>
                <AvailabilityBadge enabled={rule().enabled} texts={t} />
                <SeverityBadge severity={rule().severity} />
                <Badge>{describeValue(rule().scope)}</Badge>
              </>
            }
          />
          <Show when={!rule().enabled}>
            <AmberHint>{props.state.i18n.t('adm-cat-rule-disabled-hint')}</AmberHint>
          </Show>
          <div style={stackXs}>
            <span style={{ 'font-size': '13px', color: Palette.ink }}>
              {`EN: ${LocalizedString.text(rule().reason, 'En')}`}
            </span>
            <span style={smallText}>{`CS: ${LocalizedString.text(rule().reason, 'Cs')}`}</span>
          </div>
          <div
            style={{
              padding: '10px 12px',
              'border-radius': '8px',
              'background-color': Palette.surface,
              border: `1px solid ${Palette.edge}`,
              'font-size': '12px',
              color: Palette.inkSecondary,
            }}
          >
            {`WHEN: ${describeValue(rule().when)}  ⟹  MUST HOLD: ${describeValue(rule().mustHold)}`}
          </div>
        </div>
      )}
      emptyMessage={t.pick('No compatibility rules match the current filter.', 'Žádná pravidla neodpovídají filtru.')}
      locale={Languages.toLocale(t.lang())}
    />
  )
}
