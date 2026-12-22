import { type CustomerId, CustomerSegment } from '@mpb/shared'
import { labelStyle, type Ref, ref, Segmented, smallText, stackMd, stackSm } from '@mpb/ui-kit'
import { CompanyLookupController, CompanyLookupField } from '@mpb/ui-shared'
import { batch, createMemo, type JSX, Show } from 'solid-js'
import type { BackofficeState } from '../../state/index.ts'
import { textsOf } from '../manager-parts.tsx'
import {
  type AddressDraft,
  type ContactDraft,
  type Errors,
  emailOwners,
  RegisterDraft,
  registerCmd,
  suggestedId,
  validateRegister,
} from './customer-drafts.ts'
import { segmentLabel } from './customer-format.ts'
import { ErrorSummary, type FieldKind, FormActions, FormField, InlineNote } from './customer-ui.tsx'

/** State of the registration form; owned by the manager, so a closed form can be continued. */
export class CustomerCreateForm {
  /** Everything but the registration number, which the company lookup holds. */
  readonly draft: Ref<RegisterDraft> = ref(RegisterDraft.make())
  readonly errors = ref<Errors>({})
  readonly lookup: CompanyLookupController
  readonly #state: BackofficeState
  #busy = false

  constructor(state: BackofficeState) {
    this.#state = state
    this.lookup = new CompanyLookupController(
      query => state.lookupCompany(query),
      ({ legalName, vatId, address }) =>
        this.patch({
          companyName: legalName,
          vatId: vatId ?? '',
          ...(address && {
            billing: {
              street: address.street,
              city: address.city,
              postalCode: address.postalCode,
              countryCode: address.countryCode,
            },
          }),
        }),
    )
  }

  patch(fields: Partial<RegisterDraft>): void {
    this.draft.update(d => ({ ...d, ...fields }))
  }

  reset(): void {
    batch(() => {
      this.draft.set(RegisterDraft.make())
      this.lookup.reset()
      this.errors.set({})
    })
  }

  /** Validates against the customers loaded now, then registers; the new id on success. */
  async submit(isCs: boolean): Promise<CustomerId | undefined> {
    if (this.#busy) return undefined
    const customers = this.#state.customers.peek()
    const ids = new Set<string>(customers.map(c => c.id))
    const draft = { ...this.draft.peek(), regNo: this.lookup.query.peek() }
    const errors = validateRegister(draft, ids, emailOwners(customers), isCs)
    this.errors.set(errors)
    if (Object.keys(errors).length > 0) return undefined
    this.#busy = true
    try {
      const id = await this.#state.registerCustomer(registerCmd(draft, ids))
      if (id !== undefined) this.reset()
      return id
    } finally {
      this.#busy = false
    }
  }
}

const segments: readonly CustomerSegment[] = ['Business', 'Agency', 'Individual']

/** Customer registration form of the create pane: type, company (with ARES autofill), contact, billing address and id.
 * Validation runs on submit and shows inline and in a summary box.
 */
export function CustomerCreatePane(props: {
  state: BackofficeState
  form: CustomerCreateForm
  onCreated: (id: CustomerId) => unknown
  onCancel: () => unknown
}): JSX.Element {
  const { form, state } = props
  const t = textsOf(state.i18n)
  const tr = (key: string) => state.i18n.t(key)
  const draft = () => form.draft()
  const b2b = createMemo(() => CustomerSegment.isB2b(draft().segment))
  const patchContact = (fields: Partial<ContactDraft>) => form.patch({ contact: { ...draft().contact, ...fields } })
  const patchBilling = (fields: Partial<AddressDraft>) => form.patch({ billing: { ...draft().billing, ...fields } })
  const previewId = createMemo(() => suggestedId(draft(), new Set<string>(state.customers().map(c => c.id))))

  type InputProps = { label: string; required?: boolean; placeholder: string; kind?: FieldKind }
  const ContactInput = (p: InputProps & { field: keyof ContactDraft }) => (
    <FormField
      {...p}
      value={draft().contact[p.field]}
      onInput={value => patchContact({ [p.field]: value })}
      error={form.errors()[`contact.${p.field}`]}
    />
  )
  const BillingInput = (p: InputProps & { field: keyof AddressDraft }) => (
    <FormField
      {...p}
      value={draft().billing[p.field]}
      onInput={value => patchBilling({ [p.field]: value })}
      error={form.errors()[`billing.${p.field}`]}
    />
  )
  const DraftInput = (p: InputProps & { field: 'companyName' | 'vatId' | 'customId' }) => (
    <FormField
      {...p}
      value={draft()[p.field]}
      onInput={value => form.patch({ [p.field]: value })}
      error={form.errors()[p.field]}
    />
  )

  return (
    <div style={stackMd}>
      <div style={stackSm}>
        <span style={labelStyle}>{tr('adm-cust-f-segment')}</span>
        <Segmented
          options={segments.map(value => ({ value, label: <span>{segmentLabel(value, t.lang())}</span> }))}
          current={draft().segment}
          onSelect={segment => form.patch({ segment })}
          fullWidth
          ariaLabel={t.pick('Customer type', 'Typ zákazníka')}
        />
        <InlineNote>
          <span>
            {b2b()
              ? t.pick(
                  'Business accounts start as Pending approval. Once approved you can grant invoice terms.',
                  'Firemní účet začíná ve stavu „Čeká na schválení“. Po schválení lze nastavit fakturu se splatností.',
                )
              : t.pick(
                  'Individual accounts are active immediately and always pay upfront.',
                  'Účet jednotlivce je aktivní ihned, platí vždy předem.',
                )}
          </span>
        </InlineNote>
      </div>
      <ErrorSummary errors={Object.values(form.errors())} t={t} />

      <Show when={b2b()}>
        <div class="mp-cust-form-group">
          <span class="mp-cust-form-legend">{tr('adm-cust-sec-company')}</span>
          {/* IČO first: a registry hit fills the name, VAT id and billing address (all still editable). */}
          <CompanyLookupField
            i18n={state.i18n}
            controller={form.lookup}
            label={<span>{tr('adm-cust-f-regno')}</span>}
            placeholder="28991125"
            required
            error={form.errors().regNo}
          />
          <div class="mp-field-row">
            <DraftInput
              field="companyName"
              label={tr('adm-cust-f-company')}
              required
              placeholder="Atelier Nova s.r.o."
            />
            <DraftInput field="vatId" label={tr('adm-cust-f-vat')} placeholder="CZ28991125" />
          </div>
        </div>
      </Show>

      <div class="mp-cust-form-group">
        <span class="mp-cust-form-legend">{t.pick('Primary contact', 'Hlavní kontaktní osoba')}</span>
        <div class="mp-field-row">
          <ContactInput field="firstName" label={tr('adm-cust-f-first')} required placeholder="Tereza" />
          <ContactInput field="lastName" label={tr('adm-cust-f-last')} required placeholder="Králová" />
        </div>
        <div class="mp-field-row">
          <ContactInput
            field="email"
            label={tr('adm-cust-f-email')}
            required
            kind="email"
            placeholder="tereza@ateliernova.cz"
          />
          <ContactInput field="phone" label={tr('adm-cust-f-phone')} kind="tel" placeholder="+420 601 234 567" />
          <Show when={b2b()}>
            <ContactInput
              field="roleTitle"
              label={tr('adm-cust-f-role')}
              placeholder={t.pick('e.g. Purchasing', 'Např. nákup')}
            />
          </Show>
        </div>
      </div>

      <div class="mp-cust-form-group">
        <span class="mp-cust-form-legend">{tr('adm-cust-billing')}</span>
        <div class="mp-field-row">
          <BillingInput field="street" label={tr('adm-cust-f-street')} required placeholder="Vinohradská 12" />
          <BillingInput field="city" label={tr('adm-cust-f-city')} required placeholder="Praha" />
        </div>
        <div class="mp-field-row">
          <BillingInput field="postalCode" label={tr('adm-cust-f-postal')} required placeholder="120 00" />
          <BillingInput field="countryCode" label={tr('adm-cust-f-country')} required placeholder="CZ" />
        </div>
      </div>

      <div style={stackSm}>
        <DraftInput field="customId" label={tr('adm-cust-f-id')} placeholder="cust-…" />
        <span style={{ ...smallText, 'font-family': 'monospace' }}>
          {t.pick(
            `Optional — leave empty to use ${previewId()}`,
            `Nepovinné — při prázdném poli se použije ${previewId()}`,
          )}
        </span>
      </div>
      <FormActions
        saveLabel={tr('adm-cust-create-submit')}
        cancelLabel={tr('adm-cat-cancel')}
        onSave={async () => {
          const id = await form.submit(t.isCs())
          if (id !== undefined) props.onCreated(id)
        }}
        onCancel={() => {
          form.reset()
          props.onCancel()
        }}
      />
    </div>
  )
}
