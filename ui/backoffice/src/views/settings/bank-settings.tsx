import type { StoreDeliverySettingsView } from '@mpb/backoffice-api'
import type { BankAccountConfig } from '@mpb/ordering-core'
import { type Currency, NonEmptyString, Result } from '@mpb/shared'
import { Badge, ref, rowSm, run, sectionTitle, smallText, stackMd, stackSm, stackXs } from '@mpb/ui-kit'
import { For, type JSX, Show } from 'solid-js'
import type { BackofficeState } from '../../state/index.ts'
import { Field, plainOptions, Select } from '../manager-parts.tsx'
import { RowTitle, SettingRow, TextField } from './settings-parts.tsx'

const accountCurrencies: readonly Currency[] = ['CZK', 'USD', 'EUR']

export const makeBankForm = () => ({ currency: ref<Currency>('CZK'), iban: ref(''), bic: ref(''), holder: ref('') })
type BankForm = ReturnType<typeof makeBankForm>

/** The bank account per currency that payment QR codes are issued for. */
export function BankSettings(props: {
  state: BackofficeState
  settings: StoreDeliverySettingsView
  form: BankForm
}): JSX.Element {
  const { state, form } = props
  const { i18n } = state
  const accounts = () =>
    (Object.entries(props.settings.bankAccounts) as [Currency, BankAccountConfig][]).sort(([a], [b]) =>
      a < b ? -1 : 1,
    )
  const save = async () => {
    const iban = NonEmptyString.of(form.iban.peek().trim())
    const accountHolder = NonEmptyString.of(form.holder.peek().trim())
    if (!iban.ok || !accountHolder.ok) return state.errorBanner.set('IBAN and Account Holder are required.')
    await state.upsertBankAccount(form.currency.peek(), {
      iban: iban.value,
      bic: Result.toOption(NonEmptyString.of(form.bic.peek().trim())),
      accountHolder: accountHolder.value,
    })
  }
  const edit = (currency: Currency, account: BankAccountConfig) => {
    form.currency.set(currency)
    form.iban.set(account.iban)
    form.bic.set(account.bic ?? '')
    form.holder.set(account.accountHolder)
  }
  return (
    <div style={stackMd}>
      <Show when={state.canManage()}>
        <div class="mp-card">
          <h2 style={{ ...sectionTitle, margin: '0' }}>{i18n.t('adm-set-bank-save')}</h2>
          <div class="mp-field-row">
            <Field label="Currency">
              <Select value={form.currency()} options={plainOptions(accountCurrencies)} onChange={form.currency.set} />
            </Field>
            <TextField label="IBAN" placeholder="CZ6508000000192000145399" field={form.iban} />
            <TextField label="BIC / SWIFT" placeholder="GIBACZPX" field={form.bic} />
            <TextField label="Account Holder" placeholder="PrintCraft Studio s.r.o." field={form.holder} />
          </div>
          <div style={rowSm}>
            <button class="mp-btn mp-btn-primary mp-btn-sm" onClick={() => run(save)}>
              {i18n.t('adm-set-bank-save')}
            </button>
          </div>
        </div>
      </Show>
      <div class="mp-card">
        <div style={stackSm}>
          <For each={accounts()}>
            {([currency, account]) => (
              <SettingRow>
                <div style={stackXs}>
                  <div style={rowSm}>
                    <Badge tone="Brand">{currency}</Badge>
                    <RowTitle>{account.accountHolder}</RowTitle>
                  </div>
                  <span style={smallText}>
                    {`IBAN: ${account.iban}${account.bic === undefined ? '' : ` · BIC: ${account.bic}`}`}
                  </span>
                </div>
                <Show when={state.canManage()}>
                  <button class="mp-btn mp-btn-secondary mp-btn-sm" onClick={() => edit(currency, account)}>
                    {i18n.t('adm-cat-edit')}
                  </button>
                </Show>
              </SettingRow>
            )}
          </For>
        </div>
      </div>
    </div>
  )
}
