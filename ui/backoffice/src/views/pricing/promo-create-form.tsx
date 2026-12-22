import { type PromoBenefit, PromoCode, PromoConstraints } from '@mpb/pricing-core'
import { Decimals, DiscountCodeId, dec, Instant, LocalDate, Money, NonEmptyString, Percentage } from '@mpb/shared'
import { ref, rowSm, run, stackMd } from '@mpb/ui-kit'
import type { JSX } from 'solid-js'
import { AgreementDraft } from '../../pricing/agreement-draft.ts'
import type { BackofficeState } from '../../state/index.ts'
import { Field, Select, textsOf } from '../manager-parts.tsx'

type BenefitKind = 'percent' | 'fixed' | 'freeDelivery'

/** Inputs of a new promo code; owned by the manager, so a half-filled form survives closing the pane. */
export const makePromoForm = () => ({
  code: ref(''),
  kind: ref<BenefitKind>('percent'),
  value: ref('15'),
  maxUses: ref(''),
  /** `YYYY-MM-DD`, or empty for no expiry. */
  expires: ref(''),
})
export type PromoForm = ReturnType<typeof makePromoForm>

const benefitOf = (kind: BenefitKind, value: string): PromoBenefit => {
  const amount = AgreementDraft.parseDecimal(value) ?? dec(10)
  switch (kind) {
    case 'percent':
      return {
        _tag: 'PercentageOff',
        percent: Percentage.unsafe(Decimals.max(dec(1), Decimals.min(dec(90), amount))),
      }
    case 'fixed':
      return { _tag: 'FixedAmountOff', amount: { amount: Money.unsafe(amount), currency: 'CZK' } }
    case 'freeDelivery':
      return { _tag: 'FreeDelivery' }
  }
}

export function PromoCreateForm(props: { state: BackofficeState; form: PromoForm; onClose: () => void }): JSX.Element {
  const { form, state } = props
  const t = textsOf(state.i18n)

  const save = async () => {
    const code = PromoCode.normalize(form.code())
    if (!code) return state.errorBanner.set('Promo code must not be empty.')
    const day = form.expires().trim()
    if (day && !LocalDate.safeParse(day).success)
      return state.errorBanner.set('Expiration date must use YYYY-MM-DD format (e.g. 2026-12-31).')
    const maxUses = Number(form.maxUses().trim())
    const saved = await state.savePromoCode({
      id: DiscountCodeId.unsafe(`promo-${code.toLowerCase()}`),
      code: NonEmptyString.unsafe(code),
      benefit: benefitOf(form.kind(), form.value()),
      constraints: PromoConstraints.make({
        validUntil: day ? Instant.unsafe(`${day}T23:59:59.000Z`) : undefined,
        maxUses: Number.isInteger(maxUses) && maxUses > 0 ? maxUses : undefined,
      }),
      isActive: true,
      createdAt: PromoCode.NotCreatedYet,
    })
    if (!saved) return
    form.code.set('')
    form.expires.set('')
    props.onClose()
  }

  return (
    <div style={stackMd}>
      <div class="mp-field-row">
        <Field label={t.pick('Code', 'Kód')}>
          <input
            class="mp-input"
            placeholder="SPRING20"
            value={form.code()}
            onInput={ev => form.code.set(ev.currentTarget.value)}
          />
        </Field>
        <Field label={t.pick('Benefit', 'Typ slevy')}>
          <Select
            value={form.kind()}
            options={[
              { value: 'percent', label: t.pick('Percentage Off (%)', 'Procentuální sleva (%)') },
              { value: 'fixed', label: t.pick('Fixed Amount (CZK)', 'Pevná částka (CZK)') },
              { value: 'freeDelivery', label: t.pick('Free Delivery', 'Doprava zdarma') },
            ]}
            onChange={form.kind.set}
          />
        </Field>
      </div>
      <div class="mp-field-row">
        <Field label={t.pick('Value', 'Hodnota')}>
          <input
            type="number"
            class="mp-input"
            value={form.value()}
            onInput={ev => form.value.set(ev.currentTarget.value)}
          />
        </Field>
        <Field label={t.pick('Max Uses', 'Max. použití')}>
          <input
            type="number"
            class="mp-input"
            placeholder={t.pick('Unlimited', 'Neomezeno')}
            value={form.maxUses()}
            onInput={ev => form.maxUses.set(ev.currentTarget.value)}
          />
        </Field>
        <Field label={t.pick('Expires (YYYY-MM-DD)', 'Platnost do (YYYY-MM-DD)')}>
          <input
            class="mp-input"
            placeholder="2026-12-31"
            value={form.expires()}
            onInput={ev => form.expires.set(ev.currentTarget.value)}
          />
        </Field>
      </div>
      <div style={rowSm}>
        <button class="mp-btn mp-btn-primary mp-btn-sm" onClick={() => run(save)}>
          {state.i18n.t('adm-pri-promo-create')}
        </button>
        <button class="mp-btn mp-btn-ghost mp-btn-sm" onClick={() => props.onClose()}>
          {state.i18n.t('adm-cat-cancel')}
        </button>
      </div>
    </div>
  )
}
