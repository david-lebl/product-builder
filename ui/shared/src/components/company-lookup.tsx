import { type CompanyLookupError, CompanyRegistry, CzechBusinessIds, type RegisteredCompany } from '@mpb/customers-core'
import { type AsyncResult, absurd, type Language } from '@mpb/shared'
import { type AppI18n, Icon, type IconName, labelStyle, Palette, type Ref, ref, run } from '@mpb/ui-kit'
import { type JSX, Show } from 'solid-js'

export type CompanyLookupStatus =
  | { _tag: 'Idle' }
  | { _tag: 'Searching' }
  | { _tag: 'Found'; company: RegisteredCompany }
  | { _tag: 'Failed'; error: CompanyLookupError }

/** Looks a company up by the user's query (an IČO or a DIČ). */
export type CompanyLookup = (query: string) => AsyncResult<RegisteredCompany, CompanyLookupError>

const isComplete = (raw: string): boolean => /^(CZ)?[0-9]{8}$/.test(CzechBusinessIds.compact(raw))

/** State of an IČO / DIČ field with company registry (ARES) autofill, shared by the storefront checkout and the
 * backoffice customer forms.
 *
 * Once a typed IČO (or legal-entity DIČ) is complete and valid the lookup runs by itself (the button retries or forces
 * it). A hit calls `onFound`, which pre-fills the form; the filled fields stay editable, since the invoicing address or
 * name formatting may legitimately differ from the registry. The lookup is advisory: a miss or a registry outage only
 * shows a hint and the form can be completed by hand.
 */
export class CompanyLookupController {
  /** The IČO field's text. */
  readonly query: Ref<string>
  readonly status = ref<CompanyLookupStatus>({ _tag: 'Idle' })
  readonly #lookup: CompanyLookup
  readonly #onFound: (company: RegisteredCompany) => unknown

  /** `query`: the initial text, or an existing ref to work on. */
  constructor(
    lookup: CompanyLookup,
    onFound: (company: RegisteredCompany) => unknown,
    query: Ref<string> | string = '',
  ) {
    this.query = typeof query === 'string' ? ref(query) : query
    this.#lookup = lookup
    this.#onFound = onFound
  }

  /** Keeps what the user typed, clears a result that no longer matches, and looks the company up as soon as a complete
   * IČO / DIČ is typed (an invalid check digit is reported straight away).
   */
  async input(raw: string): Promise<void> {
    this.query.set(raw)
    const status = this.status.peek()
    if (status._tag === 'Searching') return
    const parsed = CompanyRegistry.parseQuery(raw)
    if (status._tag === 'Found' && parsed.ok && `${parsed.value}` === status.company.registrationNumber) return
    if (!isComplete(raw)) this.status.set({ _tag: 'Idle' })
    else await this.search()
  }

  /** Looks the current query up (the "Load from ARES" button). */
  async search(): Promise<void> {
    const parsed = CompanyRegistry.parseQuery(this.query.peek())
    if (!parsed.ok) return this.status.set({ _tag: 'Failed', error: parsed.error })
    this.status.set({ _tag: 'Searching' })
    const found = await this.#lookup(parsed.value)
    if (!found.ok) return this.status.set({ _tag: 'Failed', error: found.error })
    this.status.set({ _tag: 'Found', company: found.value })
    await this.#onFound(found.value)
  }

  /** Replaces the field's text without a lookup (prefill from an account, form reset). */
  reset(value = ''): void {
    this.query.set(value)
    this.status.set({ _tag: 'Idle' })
  }
}

type Line = readonly [icon: IconName, color: string, text: string]

function failureLine(e: CompanyLookupError, i18n: AppI18n<Language>): Line {
  switch (e._tag) {
    case 'NotFound':
      return ['AlertTriangle', Palette.amberInk, i18n.t('company-lookup-not-found', { ico: e.registrationNumber })]
    case 'InvalidIdentifier':
      return ['XCircle', Palette.roseInk, i18n.t('company-lookup-invalid')]
    case 'NotResolvable':
      return ['AlertTriangle', Palette.amberInk, i18n.t('company-lookup-person-dic')]
    case 'RegistryUnavailable':
      return ['AlertTriangle', Palette.amberInk, i18n.t('company-lookup-unavailable')]
    default:
      return absurd(e)
  }
}

function lineOf(status: CompanyLookupStatus, i18n: AppI18n<Language>): Line {
  switch (status._tag) {
    case 'Idle':
      return ['Info', Palette.inkMuted, i18n.t('company-lookup-hint')]
    case 'Searching':
      return ['Search', Palette.inkSecondary, i18n.t('company-lookup-searching')]
    case 'Found': {
      const args = { name: status.company.legalName }
      return status.company.active
        ? ['CheckCircle', Palette.emeraldInk, i18n.t('company-lookup-found', args)]
        : ['AlertTriangle', Palette.amberInk, i18n.t('company-lookup-found-inactive', args)]
    }
    case 'Failed':
      return failureLine(status.error, i18n)
    default:
      return absurd(status)
  }
}

/** The localized status line under the field. */
export function CompanyLookupStatusLine(props: { status: CompanyLookupStatus; i18n: AppI18n<Language> }): JSX.Element {
  const line = () => lineOf(props.status, props.i18n)
  return (
    <div
      class="mp-lookup-status"
      style={{
        'flex-direction': 'row',
        'align-items': 'center',
        gap: '6px',
        'font-size': '12.5px',
        color: line()[1],
      }}
    >
      <Icon name={line()[0]} size={14} />
      <span>{line()[2]}</span>
    </div>
  )
}

/** The IČO input with its "Load from ARES" button and status line (or `error`, a form validation message). */
export function CompanyLookupField(props: {
  controller: CompanyLookupController
  i18n: AppI18n<Language>
  label: JSX.Element
  placeholder?: string
  required?: boolean
  error?: string | undefined
}): JSX.Element {
  return (
    <div class="mp-field mp-lookup-field">
      <label style={labelStyle}>
        <span style={{ 'flex-direction': 'row', gap: '2px' }}>
          {props.label}
          <Show when={props.required}>
            <span class="mp-field-required"> *</span>
          </Show>
        </span>
      </label>
      <div class="mp-lookup-row">
        <input
          class="mp-input"
          value={props.controller.query()}
          placeholder={props.placeholder ?? '27074358'}
          onInput={ev => {
            const raw = ev.currentTarget.value
            run(() => props.controller.input(raw))
          }}
        />
        <button
          class="mp-btn mp-btn-ghost mp-btn-sm mp-lookup-btn"
          disabled={props.controller.status()._tag === 'Searching'}
          onClick={() => run(() => props.controller.search())}
        >
          <Icon name="Search" size={14} />
          <span>{props.i18n.t('company-lookup-button')}</span>
        </button>
      </div>
      <Show
        when={props.error}
        fallback={<CompanyLookupStatusLine status={props.controller.status()} i18n={props.i18n} />}
      >
        <span class="mp-field-error">{props.error}</span>
      </Show>
    </div>
  )
}
