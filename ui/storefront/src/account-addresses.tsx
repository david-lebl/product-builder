import type { CustomerView } from '@mpb/customers-core'
import { type Address, NonEmptyString, Result } from '@mpb/shared'
import {
  AlertBanner,
  Badge,
  labelStyle,
  mutedText,
  Palette,
  ref,
  rowBetween,
  rowXs,
  run,
  sectionTitle,
  smallText,
  stackMd,
  stackSm,
} from '@mpb/ui-kit'
import { For, Index, type JSX, Show } from 'solid-js'
import { formatAddress, ProfileField } from './fields.tsx'
import type { StorefrontState } from './storefront-state.ts'

/** An address being typed; its fields may still be blank. */
type AddressDraft = { street: string; city: string; postalCode: string; countryCode: string }
const emptyDraft: AddressDraft = { street: '', city: '', postalCode: '', countryCode: 'CZ' }

const toAddress = (d: AddressDraft): Address | undefined => {
  const field = NonEmptyString.of
  const address = Result.all([field(d.street), field(d.city), field(d.postalCode), field(d.countryCode)])
  if (!address.ok) return undefined
  const [street, city, postalCode, countryCode] = address.value
  return { street: street!, city: city!, postalCode: postalCode!, countryCode: countryCode! }
}

/** The open address editor. */
type Editor = { billing: AddressDraft; deliveries: AddressDraft[]; defaultIndex?: number | undefined; error?: string }

const addressBox = (isDefault: boolean): JSX.CSSProperties => ({
  'border-radius': '10px',
  'background-color': isDefault ? Palette.brandSoft : Palette.surfaceAlt,
  border: `1px solid ${isDefault ? Palette.brandBorder : Palette.edge}`,
})

/** Billing and delivery addresses with an inline editor (several delivery addresses, one of them the default). */
export function AddressesCard(props: { state: StorefrontState; customer: CustomerView }): JSX.Element {
  const { state } = props
  const t = (key: string) => state.i18n.t(key)
  const isCs = () => state.i18n.language() === 'Cs'
  const editor = ref<Editor | undefined>(undefined)
  const edit = (change: (current: Editor) => Partial<Editor>) => editor.update(e => e && { ...e, ...change(e) })

  const start = () => {
    const { billingAddress, shippingAddresses, defaultShippingIndex } = props.customer
    editor.set({ billing: billingAddress, deliveries: shippingAddresses, defaultIndex: defaultShippingIndex })
  }
  const save = async () => {
    const draft = editor.peek()
    if (!draft) return
    const billing = toAddress(draft.billing)
    const deliveries = draft.deliveries.flatMap(d => toAddress(d) ?? [])
    if (!billing || deliveries.length < draft.deliveries.length) {
      const error = isCs() ? 'Vyplňte všechna pole adresy.' : 'Please fill in all address fields.'
      edit(() => ({ error }))
      return
    }
    const chosen = draft.defaultIndex
    const valid = chosen !== undefined && chosen >= 0 && chosen < deliveries.length
    await state.updateMyAddresses(billing, deliveries, valid ? chosen : deliveries.length > 0 ? 0 : undefined)
    editor.set(undefined)
  }

  return (
    <div class="mp-card">
      <div style={rowBetween}>
        <h2 style={{ ...sectionTitle, margin: '0' }}>{t('account-addresses-title')}</h2>
        <Show
          when={editor()}
          fallback={
            <button class="mp-btn mp-btn-secondary mp-btn-sm" onClick={start}>
              {t('account-edit-addresses')}
            </button>
          }
        >
          <div style={rowXs}>
            <button class="mp-btn mp-btn-secondary mp-btn-sm" onClick={() => editor.set(undefined)}>
              {t('account-cancel-edit')}
            </button>
            <button class="mp-btn mp-btn-primary mp-btn-sm" onClick={() => run(save)}>
              {t('account-save-addresses')}
            </button>
          </div>
        </Show>
      </div>
      <Show when={editor()} fallback={<SavedAddresses customer={props.customer} isCs={isCs()} t={t} />}>
        {draft => <AddressEditor draft={draft()} edit={edit} isCs={isCs()} t={t} />}
      </Show>
    </div>
  )
}

function DefaultBadge(props: { isCs: boolean }): JSX.Element {
  return <Badge tone="Brand">{props.isCs ? 'Výchozí' : 'Default'}</Badge>
}

function SavedAddresses(props: { customer: CustomerView; isCs: boolean; t: (key: string) => string }): JSX.Element {
  const addresses = () => props.customer.shippingAddresses
  return (
    <div style={stackMd}>
      <ProfileField title={props.isCs ? 'Fakturační adresa' : 'Billing Address'}>
        {formatAddress(props.customer.billingAddress)}
      </ProfileField>
      <div style={stackSm}>
        <span style={{ ...smallText, 'font-weight': '700' }}>{props.t('account-delivery-addresses')}</span>
        <Show
          when={addresses().length > 0}
          fallback={
            <span style={mutedText}>{props.isCs ? 'Stejná jako fakturační adresa' : 'Same as billing address'}</span>
          }
        >
          <div style={stackSm}>
            <For each={addresses()}>
              {(address, index) => {
                const isDefault = () => index() === (props.customer.defaultShippingIndex ?? 0)
                return (
                  <div
                    style={{
                      ...addressBox(isDefault()),
                      'flex-direction': 'row',
                      'justify-content': 'space-between',
                      'align-items': 'center',
                      gap: '8px',
                      padding: '10px 12px',
                    }}
                  >
                    <span style={{ 'font-size': '13px', 'font-weight': '600', color: Palette.ink }}>
                      {formatAddress(address)}
                    </span>
                    <Show when={isDefault()}>
                      <DefaultBadge isCs={props.isCs} />
                    </Show>
                  </div>
                )
              }}
            </For>
          </div>
        </Show>
      </div>
    </div>
  )
}

function AddressEditor(props: {
  draft: Editor
  edit: (change: (current: Editor) => Partial<Editor>) => void
  isCs: boolean
  t: (key: string) => string
}): JSX.Element {
  const remove = (index: number) =>
    props.edit(({ deliveries, defaultIndex: current }) => {
      const remaining = deliveries.toSpliced(index, 1)
      const next = current === index ? (remaining.length > 0 ? 0 : undefined) : current
      return { deliveries: remaining, defaultIndex: next !== undefined && next > index ? next - 1 : next }
    })
  return (
    <div style={stackMd}>
      <Show when={props.draft.error}>
        {error => <AlertBanner tone="Rose" title={<span>{error()}</span>} lines={[]} />}
      </Show>
      <div style={{ ...addressBox(false), ...stackSm, padding: '12px' }}>
        <span style={labelStyle}>{props.t('account-billing-address')}</span>
        <AddressInputs
          draft={props.draft.billing}
          isCs={props.isCs}
          onChange={billing => props.edit(() => ({ billing, error: undefined }))}
        />
      </div>
      <div style={stackSm}>
        <div style={rowBetween}>
          <span style={labelStyle}>{props.t('account-delivery-addresses')}</span>
          <button
            class="mp-btn mp-btn-secondary mp-btn-sm"
            onClick={() =>
              props.edit(e => ({ deliveries: [...e.deliveries, emptyDraft], defaultIndex: e.defaultIndex ?? 0 }))
            }
          >
            {props.t('account-add-delivery')}
          </button>
        </div>
        <Show
          when={props.draft.deliveries.length > 0}
          fallback={
            <span style={mutedText}>
              {props.isCs ? 'Žádné uložené doručovací adresy.' : 'No saved delivery addresses yet.'}
            </span>
          }
        >
          <div style={stackSm}>
            {/* `Index`: typing replaces the draft but must keep its inputs (and their focus). */}
            <Index each={props.draft.deliveries}>
              {(draft, index) => {
                const isDefault = () => props.draft.defaultIndex === index
                return (
                  <div style={{ ...addressBox(isDefault()), 'flex-direction': 'column', gap: '8px', padding: '12px' }}>
                    <div style={rowBetween}>
                      <div style={rowXs}>
                        <span style={{ 'font-weight': '700', 'font-size': '13px' }}>{`#${index + 1}`}</span>
                        <Show
                          when={isDefault()}
                          fallback={
                            <button
                              class="mp-btn mp-btn-ghost mp-btn-sm"
                              onClick={() => props.edit(() => ({ defaultIndex: index }))}
                            >
                              {props.t('account-set-default')}
                            </button>
                          }
                        >
                          <DefaultBadge isCs={props.isCs} />
                        </Show>
                      </div>
                      <button class="mp-btn mp-btn-danger mp-btn-sm" onClick={() => remove(index)}>
                        {props.t('account-remove-address')}
                      </button>
                    </div>
                    <AddressInputs
                      draft={draft()}
                      isCs={props.isCs}
                      onChange={next =>
                        props.edit(e => ({ deliveries: e.deliveries.with(index, next), error: undefined }))
                      }
                    />
                  </div>
                )
              }}
            </Index>
          </div>
        </Show>
      </div>
    </div>
  )
}

function AddressInputs(props: {
  draft: AddressDraft
  isCs: boolean
  onChange: (next: AddressDraft) => void
}): JSX.Element {
  const input = (field: keyof AddressDraft, label: () => string, maxWidth?: string) => (
    <div class="mp-field" style={{ 'max-width': maxWidth }}>
      <label style={smallText}>{label()}</label>
      <input
        class="mp-input"
        value={props.draft[field]}
        onInput={ev => props.onChange({ ...props.draft, [field]: ev.currentTarget.value })}
      />
    </div>
  )
  return (
    <div class="mp-field-row">
      {input('street', () => (props.isCs ? 'Ulice a č. p.' : 'Street'))}
      {input('city', () => (props.isCs ? 'Město' : 'City'))}
      {input('postalCode', () => (props.isCs ? 'PSČ' : 'Postal Code'), '140px')}
      {input('countryCode', () => (props.isCs ? 'Země' : 'Country'), '96px')}
    </div>
  )
}
