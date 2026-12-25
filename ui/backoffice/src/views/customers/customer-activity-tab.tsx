import type { CustomerActor, CustomerView } from '@mpb/customers-core'
import { absurd } from '@mpb/shared'
import { Badge, Icon, Palette, type Ref, rowSm, run, smallText, stackMd, stackSm, stackXs } from '@mpb/ui-kit'
import { formatInstant } from '@mpb/ui-shared'
import { createMemo, For, type JSX, Show } from 'solid-js'
import type { BackofficeState } from '../../state/index.ts'
import { type Texts, textsOf } from '../manager-parts.tsx'
import { newestFirst } from './customer-format.ts'
import { EmptyHint, SectionCard } from './customer-ui.tsx'

const actorLabel = (actor: CustomerActor, t: Texts): string => {
  switch (actor._tag) {
    case 'System':
      return t.pick('System', 'Systém')
    case 'CustomerSelf':
      return `${t.pick('Customer', 'Zákazník')}: ${actor.name}`
    case 'Employee':
      return `${t.pick('Staff', 'Zaměstnanec')}: ${actor.name ?? actor.employeeId}`
    default:
      return absurd(actor)
  }
}

/** Internal notes and the audit trail, both newest first. */
export function CustomerActivityTab(props: {
  state: BackofficeState
  customer: CustomerView
  /** The unsaved note. */
  note: Ref<string>
}): JSX.Element {
  const { note, state } = props
  const t = textsOf(state.i18n)
  const notes = createMemo(() => newestFirst(props.customer.notes, n => n.createdAt))
  const audit = createMemo(() => newestFirst(props.customer.auditLog, e => e.occurredAt))
  const addNote = async () => {
    if (await state.addCustomerNote(props.customer.id, note.peek())) note.set('')
  }

  return (
    <div style={stackMd}>
      <SectionCard icon="Message" title={state.i18n.t('adm-cust-notes-title')}>
        <Show when={state.canManage()}>
          <div style={stackSm}>
            <textarea
              class="mp-input"
              style={{ 'min-height': '72px' }}
              placeholder={t.pick(
                'Internal note (never shown to the customer) — e.g. prefers courier delivery...',
                'Interní poznámka (zákazník ji neuvidí) — např. preferuje doručení kurýrem...',
              )}
              value={note()}
              onInput={ev => note.set(ev.currentTarget.value)}
            />
            <div style={rowSm}>
              <button class="mp-btn mp-btn-primary mp-btn-sm" onClick={() => run(addNote)}>
                <Icon name="Plus" size={14} />
                <span>{state.i18n.t('adm-od-notes-add')}</span>
              </button>
            </div>
          </div>
        </Show>
        <Show
          when={notes().length > 0}
          fallback={<EmptyHint>{t.pick('No account notes yet.', 'Žádné poznámky.')}</EmptyHint>}
        >
          <div style={stackXs}>
            <For each={notes()}>
              {n => (
                <div class="mp-cust-note">
                  <span style={{ 'font-size': '13px', color: Palette.ink }}>{n.text}</span>
                  <span style={smallText}>{[formatInstant(n.createdAt), n.authorId].filter(Boolean).join(' · ')}</span>
                </div>
              )}
            </For>
          </div>
        </Show>
      </SectionCard>
      <SectionCard icon="Clock" title={state.i18n.t('adm-cust-audit-title')} actions={<Badge>{audit().length}</Badge>}>
        <Show
          when={audit().length > 0}
          fallback={<EmptyHint>{t.pick('No audit entries recorded.', 'Žádné auditní záznamy.')}</EmptyHint>}
        >
          <div class="mp-timeline">
            <For each={audit()}>
              {entry => (
                <div style={stackXs}>
                  <div style={{ ...rowSm, 'flex-wrap': 'wrap' }}>
                    <Badge>{entry.action}</Badge>
                    <span style={{ 'font-size': '12px', 'font-weight': '600', color: Palette.ink }}>
                      {entry.summary}
                    </span>
                  </div>
                  <span style={smallText}>{`${actorLabel(entry.actor, t)} · ${formatInstant(entry.occurredAt)}`}</span>
                </div>
              )}
            </For>
          </div>
        </Show>
      </SectionCard>
    </div>
  )
}
