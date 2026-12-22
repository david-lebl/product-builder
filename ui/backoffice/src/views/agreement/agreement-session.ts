import { AgreementTarget, type CustomerPriceAgreement } from '@mpb/pricing-core'
import { err, isNonEmpty, type NonEmpty, ok, Result } from '@mpb/shared'
import { ref } from '@mpb/ui-kit'
import { batch } from 'solid-js'
import { AgreementDraft, type Issue } from '../../pricing/agreement-draft.ts'
import { AgreementJson } from '../../pricing/agreement-json.ts'

export type EditorMode = 'Form' | 'Json'

/** State of one agreement editor (the create pane and the detail pane have their own). */
export class AgreementSession {
  readonly draft
  readonly mode = ref<EditorMode>('Form')
  readonly json = ref('')
  readonly issues = ref<readonly Issue[]>([])

  constructor(initial: AgreementDraft = AgreementDraft.make()) {
    this.draft = ref(initial)
  }

  load(draft: AgreementDraft): void {
    batch(() => {
      this.draft.set(draft)
      this.mode.set('Form')
      this.json.set('')
      this.issues.set([])
    })
  }

  /** Starts editing `agreement` as JSON. */
  loadJson(agreement: CustomerPriceAgreement): void {
    batch(() => {
      this.load(AgreementDraft.from(agreement))
      this.json.set(AgreementJson.encode(agreement))
      this.mode.set('Json')
    })
  }

  edit(f: (draft: AgreementDraft) => AgreementDraft): void {
    this.draft.update(f)
  }

  /** The agreement as edited in the current mode, or the issues preventing it. `defaultCustomerId` stands in for a
   * customer not picked yet (the one the form shows).
   */
  resolve(defaultCustomerId?: string): Result<CustomerPriceAgreement, NonEmpty<Issue>> {
    if (this.mode.peek() === 'Json')
      return Result.mapError(AgreementJson.decode(this.json.peek()), e => [
        { en: `Invalid JSON: ${e}`, cs: `Neplatný JSON: ${e}` },
      ])
    const draft = this.draft.peek()
    return AgreementDraft.toAgreement(
      draft.customerId.trim() ? draft : { ...draft, customerId: defaultCustomerId ?? '' },
    )
  }

  /** Switches between form and JSON, carrying the edits over; stays (showing why) when they are not valid. */
  switchMode(target: EditorMode, defaultCustomerId?: string): void {
    if (this.mode.peek() === target) return
    const resolved = this.resolve(defaultCustomerId)
    if (!resolved.ok) {
      this.issues.set(resolved.error)
      return
    }
    batch(() => {
      if (target === 'Json') this.json.set(AgreementJson.encode(resolved.value))
      else this.draft.set(AgreementDraft.from(resolved.value))
      this.issues.set([])
      this.mode.set(target)
    })
  }

  /** `resolve`, plus the checks against the other agreements and the known customers. */
  validate(context: {
    existing: readonly CustomerPriceAgreement[]
    original?: CustomerPriceAgreement | undefined
    isKnownCustomer: (id: string) => boolean
    defaultCustomerId?: string | undefined
  }): Result<CustomerPriceAgreement, NonEmpty<Issue>> {
    const resolved = this.resolve(context.defaultCustomerId)
    if (!resolved.ok) return resolved
    const { target } = resolved.value
    const key = AgreementDraft.keyOf(resolved.value)
    const issues: Issue[] = []
    const isOriginal = context.original !== undefined && AgreementDraft.keyOf(context.original) === key
    if (!isOriginal && context.existing.some(a => AgreementDraft.keyOf(a) === key))
      issues.push({
        en: 'An agreement for this target and currency already exists — edit that one instead.',
        cs: 'Smlouva pro tento cíl a měnu už existuje — upravte raději ji.',
      })
    else if (target._tag === 'SpecificCustomer' && !context.isKnownCustomer(AgreementTarget.ref(target)))
      issues.push({
        en: 'The agreement targets an unknown customer.',
        cs: 'Smlouva odkazuje na neznámého zákazníka.',
      })
    return isNonEmpty(issues) ? err(issues) : ok(resolved.value)
  }
}
