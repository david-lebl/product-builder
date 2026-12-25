import { EmployeeRole, type StaffMemberView } from '@mpb/identity-core'
import { EmailAddress, EmployeeId, NonEmptyString } from '@mpb/shared'
import {
  AlertBanner,
  Badge,
  mutedText,
  ref,
  rowSm,
  rowWrap,
  run,
  sectionTitle,
  smallText,
  stackMd,
  stackSm,
  stackXs,
} from '@mpb/ui-kit'
import { For, type JSX, Show } from 'solid-js'
import type { BackofficeState } from '../../state/index.ts'
import { Field, plainOptions, Select } from '../manager-parts.tsx'
import { ForKeyed, inlineCopy } from '../view-helpers.tsx'
import { RowTitle, SettingRow, TextField } from './settings-parts.tsx'

const roles = EmployeeRole.options

export const makeStaffForm = () => ({
  name: ref(''),
  email: ref(''),
  password: ref('staff1234'),
  role: ref<EmployeeRole>('Operator'),
})
type StaffForm = ReturnType<typeof makeStaffForm>

/** The employees with their roles; an Admin adds, (de)activates and re-assigns them. */
export function StaffDirectory(props: { state: BackofficeState; form: StaffForm }): JSX.Element {
  const { state } = props
  const tr = inlineCopy(state.i18n)
  const byId = () => [...state.staffMembers()].sort((a, b) => (a.employeeId < b.employeeId ? -1 : 1))
  return (
    <div style={stackMd}>
      <Show
        when={state.isAdmin()}
        fallback={
          <AlertBanner
            tone="Amber"
            title={<span>Admin Role Required</span>}
            lines={[
              tr(
                'Staff creation and role management require the Admin role.',
                'Zakládání zaměstnanců a změna rolí vyžaduje roli Admin.',
              ),
            ]}
          />
        }
      >
        <CreateStaff state={state} form={props.form} />
      </Show>
      <div class="mp-card">
        <Show
          when={byId().length > 0}
          fallback={
            <span style={mutedText}>
              {tr(
                'Staff directory is visible to Manager and Admin roles.',
                'Seznam zaměstnanců je dostupný pro role Manager a Admin.',
              )}
            </span>
          }
        >
          <div style={stackSm}>
            <ForKeyed each={byId()} by={member => member.employeeId}>
              {member => <StaffRow state={state} member={member()} />}
            </ForKeyed>
          </div>
        </Show>
      </div>
    </div>
  )
}

function CreateStaff(props: { state: BackofficeState; form: StaffForm }): JSX.Element {
  const { state, form } = props
  const submit = async () => {
    const email = EmailAddress.of(form.email.peek().trim())
    if (!email.ok) return state.errorBanner.set(email.error)
    const displayName = NonEmptyString.of(form.name.peek().trim())
    if (!displayName.ok) return state.errorBanner.set(displayName.error)
    const initialPassword = NonEmptyString.of(form.password.peek())
    if (!initialPassword.ok) return state.errorBanner.set(initialPassword.error)
    const created = await state.createStaffMember({
      employeeId: EmployeeId.unsafe(`emp-${email.value.split('@', 1)[0]?.toLowerCase()}`),
      displayName: displayName.value,
      email: email.value,
      roles: [form.role.peek()],
      initialPassword: initialPassword.value,
    })
    if (!created) return
    form.name.set('')
    form.email.set('')
  }
  return (
    <div class="mp-card">
      <h2 style={{ ...sectionTitle, margin: '0' }}>{state.i18n.t('adm-set-staff-add')}</h2>
      <div class="mp-field-row">
        <TextField label="Display Name" placeholder="Lukáš Novotný" field={form.name} />
        <TextField label="Work Email" placeholder="lukas@printshop.cz" type="email" field={form.email} />
        <TextField label="Initial Password" field={form.password} />
        <Field label="Primary Role">
          <Select value={form.role()} options={plainOptions(roles)} onChange={form.role.set} />
        </Field>
      </div>
      <div style={rowSm}>
        <button class="mp-btn mp-btn-primary mp-btn-sm" onClick={() => run(submit)}>
          {state.i18n.t('adm-set-staff-add')}
        </button>
      </div>
    </div>
  )
}

function StaffRow(props: { state: BackofficeState; member: StaffMemberView }): JSX.Element {
  const { state } = props
  const member = () => props.member
  const has = (role: EmployeeRole) => member().roles.includes(role)
  const toggleRole = (role: EmployeeRole) =>
    state.updateStaffRoles(
      member().employeeId,
      has(role) ? member().roles.filter(r => r !== role) : [...member().roles, role],
    )
  return (
    <SettingRow>
      <div style={stackXs}>
        <div style={{ ...rowSm, 'flex-wrap': 'wrap' }}>
          <RowTitle>{member().displayName}</RowTitle>
          <Badge>{member().employeeId}</Badge>
          <Badge tone={member().isActive ? 'Emerald' : 'Rose'}>{member().isActive ? 'Active' : 'Inactive'}</Badge>
        </div>
        <span style={smallText}>{member().email}</span>
        <div style={rowWrap}>
          <For each={roles}>
            {role => (
              <Show
                when={state.isAdmin()}
                fallback={
                  <Show when={has(role)}>
                    <Badge tone="Brand">{role}</Badge>
                  </Show>
                }
              >
                <button
                  class={has(role) ? 'mp-pill-active' : 'mp-pill'}
                  style={{ padding: '3px 10px', 'font-size': '11px' }}
                  onClick={() => run(() => toggleRole(role))}
                >
                  {role}
                </button>
              </Show>
            )}
          </For>
        </div>
      </div>
      <Show when={state.isAdmin()}>
        <button
          class={member().isActive ? 'mp-btn mp-btn-danger mp-btn-sm' : 'mp-btn mp-btn-primary mp-btn-sm'}
          onClick={() => run(() => state.setStaffActive(member().employeeId, !member().isActive))}
        >
          {state.i18n.t(member().isActive ? 'adm-set-staff-deactivate' : 'adm-set-staff-activate')}
        </button>
      </Show>
    </SettingRow>
  )
}
