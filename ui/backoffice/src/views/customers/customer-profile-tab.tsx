import type { CompanyLookupError, ContactPerson, CustomerView, UpdateCustomerProfileCmd } from '@mpb/customers-core'
import { type Address, absurd, CustomerSegment } from '@mpb/shared'
import {
  Avatar,
  Badge,
  type ConfirmDialogHandle,
  Icon,
  labelStyle,
  Palette,
  type Ref,
  rowBetween,
  rowSm,
  rowWrap,
  rowXs,
  run,
  smallText,
  stackMd,
  stackSm,
  stackXs,
} from '@mpb/ui-kit'
import { createMemo, For, Index, type JSX, Show } from 'solid-js'
import type { BackofficeState } from '../../state/index.ts'
import { type Texts, textsOf } from '../manager-parts.tsx'
import {
  AddressDraft,
  ContactDraft,
  defaultAfterRemoval,
  emailOwners,
  ProfileDraft,
  profileCmd,
  promoteContactCmd,
  removeContactCmd,
  removeShippingCmd,
  type Section,
  setDefaultShippingCmd,
  validateProfile,
} from './customer-drafts.ts'
import { formatAddress, personName } from './customer-format.ts'
import { CardButton, EmptyHint, ErrorSummary, FormActions, FormField, SectionCard } from './customer-ui.tsx'

type TabProps = {
  state: BackofficeState
  customer: CustomerView
  /** The one section being edited, if any. */
  draft: Ref<ProfileDraft | undefined>
  dialog: ConfirmDialogHandle
}

/** What the four cards share: the customer, the open editor and the quick actions. */
class ProfileEditing {
  readonly props: TabProps
  readonly t: Texts
  readonly tr: (key: string) => string

  constructor(props: TabProps) {
    this.props = props
    this.t = textsOf(props.state.i18n)
    this.tr = key => props.state.i18n.t(key)
  }

  readonly customer = () => this.props.customer
  readonly b2b = () => CustomerSegment.isB2b(this.customer().segment)
  readonly isEditing = (section: Section) => this.props.draft()?.section === section
  /** Whether section edits and quick actions are offered: only while no section is open. */
  readonly canStart = () =>
    this.props.state.canManage() && this.customer().status !== 'Deactivated' && this.props.draft() === undefined

  readonly start = (section: Section, change: (d: ProfileDraft) => Partial<ProfileDraft> = () => ({})) => {
    const draft = ProfileDraft.from(this.customer(), section)
    this.props.draft.set({ ...draft, ...change(draft) })
  }
  readonly patch = (change: (d: ProfileDraft) => Partial<ProfileDraft>) =>
    this.props.draft.update(d => d && { ...d, ...change(d) })
  readonly close = () => this.props.draft.set(undefined)

  readonly save = async (cmd: UpdateCustomerProfileCmd) => {
    if (await this.props.state.updateCustomerProfile(cmd)) this.close()
  }

  confirmRemoval(title: string, message: string, cmd: UpdateCustomerProfileCmd): void {
    this.props.dialog.open({
      title,
      message,
      confirmLabel: this.t.pick('Remove', 'Odebrat'),
      cancelLabel: this.t.pick('Cancel', 'Zrušit'),
      tone: 'Danger',
      onConfirm: () => this.props.state.updateCustomerProfile(cmd),
    })
  }
}

/** Profile tab: Company, Contacts, Addresses and Tags cards, each with its own Edit button and inline editor. Only one
 * section is edited at a time.
 */
export function CustomerProfileTab(props: TabProps): JSX.Element {
  const editing = new ProfileEditing(props)
  return (
    <div style={stackMd}>
      <Show when={editing.b2b()}>
        <CompanyCard editing={editing} />
      </Show>
      <ContactsCard editing={editing} />
      <AddressesCard editing={editing} />
      <TagsCard editing={editing} />
    </div>
  )
}

type CardProps = { editing: ProfileEditing }

function EditButton(props: CardProps & { section: Section }): JSX.Element {
  const { editing } = props
  return (
    <Show when={editing.canStart()}>
      <CardButton icon="Pencil" label={editing.tr('adm-cust-edit')} onClick={() => editing.start(props.section)} />
    </Show>
  )
}

type EditorContext = { draft: () => ProfileDraft; error: (key: string) => string | undefined }

/** The open form of a section: its error summary (after a failed save), fields and Save / Cancel. */
function SectionEditor(
  props: CardProps & { draft: ProfileDraft; children: (editor: EditorContext) => JSX.Element },
): JSX.Element {
  const { editing } = props
  const { state } = editing.props
  const errors = createMemo(() => {
    const c = editing.customer()
    return validateProfile(props.draft, c.segment, emailOwners(state.customers(), c.id), editing.t.isCs())
  })
  const shown = () => (props.draft.showErrors ? errors() : {})
  const save = () => {
    if (Object.keys(errors()).length > 0) return editing.patch(() => ({ showErrors: true }))
    return editing.save(profileCmd(props.draft, editing.customer()))
  }
  return (
    <div style={stackMd}>
      <ErrorSummary errors={Object.values(shown())} t={editing.t} />
      {props.children({ draft: () => props.draft, error: key => shown()[key] })}
      <FormActions
        saveLabel={editing.tr('adm-cust-save')}
        cancelLabel={editing.tr('adm-cat-cancel')}
        onSave={save}
        onCancel={editing.close}
      />
    </div>
  )
}

/** A card showing `children`, or the section's editor while it is open. */
function EditableCard(
  props: CardProps & {
    section: Section
    icon: 'Building' | 'Users' | 'Truck' | 'Tag'
    title: string
    /** Buttons in front of Edit. */
    actions?: JSX.Element
    form: (editor: EditorContext) => JSX.Element
    children: JSX.Element
  },
): JSX.Element {
  const { editing } = props
  const draft = () => (editing.isEditing(props.section) ? editing.props.draft() : undefined)
  return (
    <SectionCard
      icon={props.icon}
      title={props.title}
      editing={draft() !== undefined}
      actions={
        <>
          <Show when={editing.canStart()}>{props.actions}</Show>
          <EditButton editing={editing} section={props.section} />
        </>
      }
    >
      <Show when={draft()} fallback={props.children}>
        {d => (
          <SectionEditor editing={editing} draft={d()}>
            {props.form}
          </SectionEditor>
        )}
      </Show>
    </SectionCard>
  )
}

// ── Company ──────────────────────────────────────────────────────────────────

function KeyValue(props: { label: string; value: string }): JSX.Element {
  return (
    <div class="mp-cust-kv-item">
      <span style={smallText}>{props.label}</span>
      <span style={{ 'font-size': '13px', 'font-weight': '600', color: Palette.ink }}>{props.value}</span>
    </div>
  )
}

function CompanyCard(props: CardProps): JSX.Element {
  const { editing } = props
  const { state } = editing.props
  const { t, tr } = editing

  const lookupFailure = (e: CompanyLookupError): string => {
    switch (e._tag) {
      case 'NotFound':
        return state.i18n.t('company-lookup-not-found', { ico: e.registrationNumber })
      case 'InvalidIdentifier':
        return tr('company-lookup-invalid')
      case 'NotResolvable':
        return tr('company-lookup-person-dic')
      case 'RegistryUnavailable':
        return tr('company-lookup-unavailable')
      default:
        return absurd(e)
    }
  }
  /** Re-reads the company from ARES by the typed IČO / DIČ: fills name and VAT id (the address lives in its own
   * section), the outcome is reported as a toast.
   */
  const fillFromRegistry = async (query: string) => {
    const found = await state.lookupCompany(query)
    if (!found.ok) return state.showToast(lookupFailure(found.error))
    const { legalName, registrationNumber, vatId, active } = found.value
    editing.patch(() => ({ companyName: legalName, regNo: registrationNumber, vatId: vatId ?? '' }))
    const key = active ? 'company-lookup-found' : 'company-lookup-found-inactive'
    return state.showToast(state.i18n.t(key, { name: legalName }))
  }

  return (
    <EditableCard
      editing={editing}
      section="Company"
      icon="Building"
      title={tr('adm-cust-sec-company')}
      form={({ draft, error }) => (
        <div style={stackSm}>
          <div class="mp-field-row">
            <FormField
              label={tr('adm-cust-f-regno')}
              value={draft().regNo}
              onInput={regNo => editing.patch(() => ({ regNo }))}
              error={error('regNo')}
              required
            />
            <FormField
              label={tr('adm-cust-f-company')}
              value={draft().companyName}
              onInput={companyName => editing.patch(() => ({ companyName }))}
              error={error('companyName')}
              required
            />
            <FormField
              label={tr('adm-cust-f-vat')}
              value={draft().vatId}
              onInput={vatId => editing.patch(() => ({ vatId }))}
              error={error('vatId')}
              placeholder="CZ12345601"
            />
          </div>
          <div style={rowSm}>
            <button class="mp-btn mp-btn-ghost mp-btn-sm" onClick={() => run(() => fillFromRegistry(draft().regNo))}>
              <Icon name="Search" size={14} />
              <span>{tr('company-lookup-button')}</span>
            </button>
            <span style={smallText}>{tr('company-lookup-hint')}</span>
          </div>
        </div>
      )}
    >
      <Show
        when={editing.customer().company}
        fallback={<EmptyHint>{t.pick('Company details missing.', 'Firemní údaje chybí.')}</EmptyHint>}
      >
        {company => (
          <div class="mp-cust-kv">
            <KeyValue label={tr('adm-cust-f-company')} value={company().legalName} />
            <KeyValue label={tr('adm-cust-f-regno')} value={company().registrationNumber} />
            <KeyValue label={tr('adm-cust-f-vat')} value={company().vatId ?? '—'} />
          </div>
        )}
      </Show>
    </EditableCard>
  )
}

// ── Contacts ─────────────────────────────────────────────────────────────────

function ContactFields(props: {
  editing: ProfileEditing
  prefix: string
  contact: ContactDraft
  error: EditorContext['error']
  onChange: (contact: ContactDraft) => void
}): JSX.Element {
  const { t, tr } = props.editing
  const bind = (field: keyof ContactDraft) => ({
    get value() {
      return props.contact[field]
    },
    get error() {
      return props.error(`${props.prefix}.${field}`)
    },
    onInput: (value: string) => props.onChange({ ...props.contact, [field]: value }),
  })
  return (
    <div class="mp-field-row">
      <FormField label={tr('adm-cust-f-first')} {...bind('firstName')} required />
      <FormField label={tr('adm-cust-f-last')} {...bind('lastName')} required />
      <FormField label={tr('adm-cust-f-email')} {...bind('email')} required kind="email" />
      <FormField label={tr('adm-cust-f-phone')} {...bind('phone')} kind="tel" placeholder="+420 601 234 567" />
      <FormField
        label={tr('adm-cust-f-role')}
        {...bind('roleTitle')}
        placeholder={t.pick('e.g. Purchasing', 'Např. nákup')}
      />
    </div>
  )
}

function ContactRow(props: { contact: ContactPerson; primaryLabel?: string; children?: JSX.Element }): JSX.Element {
  return (
    <div class={props.primaryLabel ? 'mp-cust-contact mp-cust-contact-primary' : 'mp-cust-contact'}>
      <Avatar name={personName(props.contact)} size="sm" />
      <div style={{ 'flex-direction': 'column', gap: '2px', 'min-width': '0', 'flex-grow': '1' }}>
        <div style={{ ...rowXs, 'flex-wrap': 'wrap' }}>
          <span style={{ 'font-weight': '700', color: Palette.ink }}>{personName(props.contact)}</span>
          <Show when={props.primaryLabel}>
            <Badge tone="Brand">{props.primaryLabel}</Badge>
          </Show>
          <Show when={props.contact.roleTitle}>
            <Badge>{props.contact.roleTitle}</Badge>
          </Show>
        </div>
        <div style={{ ...rowXs, 'flex-wrap': 'wrap' }}>
          <span style={{ color: Palette.inkMuted }}>
            <Icon name="Mail" size={12} />
          </span>
          <span style={smallText}>{props.contact.email}</span>
          <Show when={props.contact.phone}>
            <span style={{ color: Palette.inkMuted, margin: '0 0 0 6px' }}>
              <Icon name="Phone" size={12} />
            </span>
            <span style={smallText}>{props.contact.phone}</span>
          </Show>
        </div>
      </div>
      <div style={{ ...rowXs, 'flex-shrink': '0', 'flex-wrap': 'wrap' }}>{props.children}</div>
    </div>
  )
}

function RemoveIconButton(props: { label: string; onClick: () => void }): JSX.Element {
  return (
    <button
      class="mp-icon-btn mp-icon-btn-sm mp-cust-danger"
      aria-label={props.label}
      onClick={() => run(props.onClick)}
    >
      <Icon name="Trash" size={14} />
    </button>
  )
}

const addContact = ({ extras }: ProfileDraft) => ({ extras: [...extras, ContactDraft.empty] })

function ContactsCard(props: CardProps): JSX.Element {
  const { editing } = props
  const { t, tr } = editing
  const c = editing.customer

  const confirmRemove = (contact: ContactPerson, index: number) => {
    const name = personName(contact)
    editing.confirmRemoval(
      t.pick('Remove contact person', 'Odebrat kontaktní osobu'),
      t.pick(`Remove “${name}” from this account's contacts?`, `Odebrat „${name}“ z kontaktů účtu?`),
      removeContactCmd(c(), index),
    )
  }
  const promote = (index: number) => {
    const cmd = promoteContactCmd(c(), index)
    return cmd && editing.save(cmd)
  }

  return (
    <EditableCard
      editing={editing}
      section="Contacts"
      icon="Users"
      title={tr('adm-cust-contacts-title')}
      actions={
        <Show when={editing.b2b()}>
          <CardButton
            icon="Plus"
            label={tr('adm-cust-add-contact-short')}
            onClick={() => editing.start('Contacts', addContact)}
          />
        </Show>
      }
      form={({ draft, error }) => (
        <div style={stackMd}>
          <div style={stackSm}>
            <span style={labelStyle}>{t.pick('Primary contact', 'Hlavní kontaktní osoba')}</span>
            <ContactFields
              editing={editing}
              prefix="primary"
              contact={draft().primary}
              error={error}
              onChange={primary => editing.patch(() => ({ primary }))}
            />
          </div>
          <Show
            when={editing.b2b()}
            fallback={
              <EmptyHint>
                {t.pick(
                  'Individual accounts have a single contact person.',
                  'Účet jednotlivce má jedinou kontaktní osobu.',
                )}
              </EmptyHint>
            }
          >
            <div style={stackSm}>
              <Index each={draft().extras}>
                {(contact, i) => (
                  <div class="mp-cust-subform">
                    <div style={rowBetween}>
                      <span style={labelStyle}>{`${t.pick('Contact', 'Další kontakt')} #${i + 2}`}</span>
                      <CardButton
                        icon="Trash"
                        label={tr('adm-cust-remove')}
                        tone="mp-btn-ghost mp-cust-danger"
                        onClick={() => editing.patch(d => ({ extras: d.extras.toSpliced(i, 1) }))}
                      />
                    </div>
                    <ContactFields
                      editing={editing}
                      prefix={`extras.${i}`}
                      contact={contact()}
                      error={error}
                      onChange={changed => editing.patch(d => ({ extras: d.extras.with(i, changed) }))}
                    />
                  </div>
                )}
              </Index>
              <div style={rowSm}>
                <CardButton
                  icon="Plus"
                  label={tr('adm-cust-add-contact-short')}
                  tone="mp-btn-secondary"
                  onClick={() => editing.patch(addContact)}
                />
              </div>
            </div>
          </Show>
        </div>
      )}
    >
      <div style={stackSm}>
        <ContactRow contact={c().contact} primaryLabel={t.pick('Primary', 'Hlavní kontakt')} />
        <For each={c().additionalContacts}>
          {(contact, i) => (
            <ContactRow contact={contact}>
              <Show when={editing.canStart()}>
                <CardButton icon="Star" label={tr('adm-cust-make-primary')} onClick={() => promote(i())} />
                <RemoveIconButton
                  label={t.pick(`Remove ${personName(contact)}`, `Odebrat ${personName(contact)}`)}
                  onClick={() => confirmRemove(contact, i())}
                />
              </Show>
            </ContactRow>
          )}
        </For>
        <Show when={editing.b2b() && c().additionalContacts.length === 0}>
          <EmptyHint>{t.pick('No additional contact persons yet.', 'Žádné další kontaktní osoby.')}</EmptyHint>
        </Show>
      </div>
    </EditableCard>
  )
}

// ── Addresses ────────────────────────────────────────────────────────────────

function AddressFields(props: {
  editing: ProfileEditing
  prefix: string
  address: AddressDraft
  error: EditorContext['error']
  onChange: (address: AddressDraft) => void
}): JSX.Element {
  const { tr } = props.editing
  const bind = (field: keyof AddressDraft) => ({
    get value() {
      return props.address[field]
    },
    get error() {
      return props.error(`${props.prefix}.${field}`)
    },
    onInput: (value: string) => props.onChange({ ...props.address, [field]: value }),
  })
  return (
    <div class="mp-field-row">
      <FormField label={tr('adm-cust-f-street')} {...bind('street')} required />
      <FormField label={tr('adm-cust-f-city')} {...bind('city')} required />
      <FormField label={tr('adm-cust-f-postal')} {...bind('postalCode')} required />
      <FormField label={tr('adm-cust-f-country')} {...bind('countryCode')} required placeholder="CZ" />
    </div>
  )
}

const addAddress = ({ shipping }: ProfileDraft) => ({ shipping: [...shipping, AddressDraft.empty] })
const addressText: JSX.CSSProperties = { 'font-size': '13px', color: Palette.ink }

function AddressesCard(props: CardProps): JSX.Element {
  const { editing } = props
  const { t, tr } = editing
  const c = editing.customer
  const DefaultBadge = () => <Badge tone="Emerald">{t.pick('Default', 'Výchozí')}</Badge>

  const confirmRemove = (address: Address, index: number) => {
    const text = formatAddress(address)
    editing.confirmRemoval(
      t.pick('Remove delivery address', 'Odebrat doručovací adresu'),
      t.pick(`Remove address “${text}”?`, `Odebrat adresu „${text}“?`),
      removeShippingCmd(c(), index),
    )
  }

  return (
    <EditableCard
      editing={editing}
      section="Addresses"
      icon="Truck"
      title={tr('adm-cust-sec-addresses')}
      actions={
        <CardButton
          icon="Plus"
          label={tr('adm-cust-add-address')}
          onClick={() => editing.start('Addresses', addAddress)}
        />
      }
      form={({ draft, error }) => (
        <div style={stackMd}>
          <div style={stackSm}>
            <span style={labelStyle}>{tr('adm-cust-billing')}</span>
            <AddressFields
              editing={editing}
              prefix="billing"
              address={draft().billing}
              error={error}
              onChange={billing => editing.patch(() => ({ billing }))}
            />
          </div>
          <div style={stackSm}>
            <span style={labelStyle}>{tr('adm-cust-shipping')}</span>
            <Index each={draft().shipping}>
              {(address, i) => (
                <div class="mp-cust-subform">
                  <div style={{ ...rowBetween, 'flex-wrap': 'wrap' }}>
                    <div style={rowXs}>
                      <span style={labelStyle}>{`#${i + 1}`}</span>
                      <Show
                        when={draft().defaultShipping === i}
                        fallback={
                          <CardButton
                            label={tr('adm-cust-set-default')}
                            onClick={() => editing.patch(() => ({ defaultShipping: i }))}
                          />
                        }
                      >
                        <DefaultBadge />
                      </Show>
                    </div>
                    <CardButton
                      icon="Trash"
                      label={tr('adm-cust-remove')}
                      tone="mp-btn-ghost mp-cust-danger"
                      onClick={() =>
                        editing.patch(d => ({
                          shipping: d.shipping.toSpliced(i, 1),
                          defaultShipping: defaultAfterRemoval(d.defaultShipping, i),
                        }))
                      }
                    />
                  </div>
                  <AddressFields
                    editing={editing}
                    prefix={`shipping.${i}`}
                    address={address()}
                    error={error}
                    onChange={changed => editing.patch(d => ({ shipping: d.shipping.with(i, changed) }))}
                  />
                </div>
              )}
            </Index>
            <div style={rowSm}>
              <CardButton
                icon="Plus"
                label={tr('adm-cust-add-address')}
                tone="mp-btn-secondary"
                onClick={() => editing.patch(addAddress)}
              />
              <Show when={draft().shipping.length === 0}>
                <span style={smallText}>
                  {t.pick(
                    'Without a delivery address, the billing address is used.',
                    'Bez doručovací adresy se použije fakturační.',
                  )}
                </span>
              </Show>
            </div>
          </div>
        </div>
      )}
    >
      <div style={stackSm}>
        <div class="mp-cust-address">
          <span style={labelStyle}>{tr('adm-cust-billing')}</span>
          <span style={addressText}>{formatAddress(c().billingAddress)}</span>
        </div>
        <div style={stackXs}>
          <span style={labelStyle}>{tr('adm-cust-shipping')}</span>
          <For
            each={c().shippingAddresses}
            fallback={
              <EmptyHint>
                {t.pick(
                  'No delivery addresses — billing address is used.',
                  'Žádné doručovací adresy — použije se fakturační adresa.',
                )}
              </EmptyHint>
            }
          >
            {(address, i) => (
              <div class="mp-cust-address-row">
                <span style={{ ...addressText, 'flex-grow': '1', 'min-width': '0' }}>{formatAddress(address)}</span>
                <div style={{ ...rowXs, 'flex-shrink': '0' }}>
                  <Show
                    when={(c().defaultShippingIndex ?? 0) === i()}
                    fallback={
                      <Show when={editing.canStart()}>
                        <CardButton
                          label={tr('adm-cust-set-default')}
                          onClick={() => editing.save(setDefaultShippingCmd(c(), i()))}
                        />
                      </Show>
                    }
                  >
                    <DefaultBadge />
                  </Show>
                  <Show when={editing.canStart()}>
                    <RemoveIconButton
                      label={t.pick('Remove address', 'Odebrat adresu')}
                      onClick={() => confirmRemove(address, i())}
                    />
                  </Show>
                </div>
              </div>
            )}
          </For>
        </div>
      </div>
    </EditableCard>
  )
}

// ── Tags ─────────────────────────────────────────────────────────────────────

function TagsCard(props: CardProps): JSX.Element {
  const { editing } = props
  const { t, tr } = editing
  const tags = () => editing.customer().tags
  return (
    <EditableCard
      editing={editing}
      section="Tags"
      icon="Tag"
      title={tr('adm-cust-sec-tags')}
      form={({ draft }) => (
        <FormField
          label={tr('adm-cust-f-tags')}
          value={draft().tags}
          onInput={value => editing.patch(() => ({ tags: value }))}
          placeholder={t.pick('vip, recurring, reseller', 'vip, pravidelný, agentura')}
          hint={t.pick('Separate tags with commas.', 'Oddělte štítky čárkou.')}
        />
      )}
    >
      <Show when={tags().length > 0} fallback={<EmptyHint>{t.pick('No tags.', 'Bez štítků.')}</EmptyHint>}>
        <div style={rowWrap}>
          <For each={tags().toSorted()}>{tag => <Badge>{tag}</Badge>}</For>
        </div>
      </Show>
    </EditableCard>
  )
}
