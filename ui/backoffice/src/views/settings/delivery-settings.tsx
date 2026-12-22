import type { StoreDeliverySettingsView } from '@mpb/backoffice-api'
import { type CourierServiceOption, DeliveryOptionId } from '@mpb/ordering-core'
import { type Currency, type Decimal, DecimalSchema, LocalizedString, Money, TaxRate } from '@mpb/shared'
import { Badge, ref, rowSm, run, sectionTitle, smallText, stackMd, stackSm, stackXs } from '@mpb/ui-kit'
import { formatMoney } from '@mpb/ui-shared'
import { For, type JSX, Show } from 'solid-js'
import type { BackofficeState } from '../../state/index.ts'
import { Field, plainOptions, Select } from '../manager-parts.tsx'
import { inlineCopy } from '../view-helpers.tsx'
import { RowTitle, SettingRow, TextField } from './settings-parts.tsx'

const courierCurrencies: readonly Currency[] = ['CZK', 'USD']

export const makePickupForm = () => ({ id: ref(''), nameEn: ref(''), nameCs: ref(''), address: ref('') })
export const makeCourierForm = () => ({
  id: ref(''),
  nameEn: ref(''),
  nameCs: ref(''),
  currency: ref<Currency>('CZK'),
  fee: ref('149'),
  freeOver: ref('2500'),
})
type PickupForm = ReturnType<typeof makePickupForm>
type CourierForm = ReturnType<typeof makeCourierForm>

const parseDecimal = (raw: string): Decimal | undefined => DecimalSchema.safeParse(raw.trim()).data
/** The Czech text falls back to the English one. */
const localized = (en: string, cs: string) => LocalizedString.make(en, cs || en)

/** Shop pickup locations and courier services offered at checkout. */
export function DeliverySettings(props: {
  state: BackofficeState
  settings: StoreDeliverySettingsView
  pickupForm: PickupForm
  courierForm: CourierForm
}): JSX.Element {
  return (
    <div style={stackMd}>
      <PickupLocations state={props.state} settings={props.settings} form={props.pickupForm} />
      <Couriers state={props.state} settings={props.settings} form={props.courierForm} />
    </div>
  )
}

function PickupLocations(props: {
  state: BackofficeState
  settings: StoreDeliverySettingsView
  form: PickupForm
}): JSX.Element {
  const { state, form } = props
  const { i18n } = state
  const tr = inlineCopy(i18n)
  const lang = i18n.language
  const submit = async () => {
    const [id, en, cs, address] = [form.id, form.nameEn, form.nameCs, form.address].map(f => f.peek().trim())
    if (!id || !en || !address) return state.errorBanner.set('Location ID, Name, and Address are required.')
    const saved = await state.upsertPickupLocation({
      id: DeliveryOptionId.unsafe(id),
      name: localized(en, cs ?? ''),
      address: localized(address, address),
      openingHours: localized('Mon–Fri 8:00–17:00', 'Po–Pá 8:00–17:00'),
      isActive: true,
    })
    if (saved) for (const field of Object.values(form)) field.set('')
  }
  return (
    <div class="mp-card">
      <h2 style={{ ...sectionTitle, margin: '0' }}>{tr('Shop Pickup Locations', 'Odběrná místa')}</h2>
      <Show when={state.canManage()}>
        <div style={stackSm}>
          <div class="mp-field-row">
            <TextField label="Location ID" placeholder="shop-ostrava" field={form.id} />
            <TextField label="Name (EN)" placeholder="Ostrava Pick-Up Point" field={form.nameEn} />
            <TextField label="Name (CS)" placeholder="Výdejna Ostrava" field={form.nameCs} />
            <TextField label="Address" placeholder="Nádražní 15, Ostrava" field={form.address} />
          </div>
          <div style={rowSm}>
            <button class="mp-btn mp-btn-primary mp-btn-sm" onClick={() => run(submit)}>
              {i18n.t('adm-set-pickup-add')}
            </button>
          </div>
        </div>
      </Show>
      <div style={stackSm}>
        <For each={props.settings.pickupLocations}>
          {location => (
            <SettingRow>
              <div style={stackXs}>
                <div style={rowSm}>
                  <RowTitle>{LocalizedString.text(location.name, lang())}</RowTitle>
                  <Badge>{location.id}</Badge>
                </div>
                <span style={smallText}>{LocalizedString.text(location.address, lang())}</span>
              </div>
              <DeleteButton state={state} onClick={() => state.deletePickupLocation(location.id)} />
            </SettingRow>
          )}
        </For>
      </div>
    </div>
  )
}

function Couriers(props: {
  state: BackofficeState
  settings: StoreDeliverySettingsView
  form: CourierForm
}): JSX.Element {
  const { state, form } = props
  const { i18n } = state
  const tr = inlineCopy(i18n)
  const lang = i18n.language
  const options = () =>
    (Object.entries(props.settings.couriersByCurrency) as [Currency, CourierServiceOption[]][])
      .sort(([a], [b]) => (a < b ? -1 : 1))
      .flatMap(([currency, couriers]) => couriers.map(courier => ({ currency, courier })))
  const submit = async () => {
    const [id, en, cs] = [form.id, form.nameEn, form.nameCs].map(f => f.peek().trim())
    if (!id || !en) return state.errorBanner.set('Courier ID and Name are required.')
    const freeOver = parseDecimal(form.freeOver.peek())
    const saved = await state.upsertCourierOption({
      id: DeliveryOptionId.unsafe(id),
      name: localized(en, cs ?? ''),
      estimatedDelivery: localized('1–2 business days', '1–2 pracovní dny'),
      feeNet: Money.unsafe(parseDecimal(form.fee.peek()) ?? 149),
      currency: form.currency.peek(),
      taxRate: TaxRate.czStandard,
      freeShippingThresholdNet: freeOver?.gt(0) ? Money.unsafe(freeOver) : undefined,
      isActive: true,
    })
    if (saved) for (const field of [form.id, form.nameEn, form.nameCs]) field.set('')
  }
  return (
    <div class="mp-card">
      <h2 style={{ ...sectionTitle, margin: '0' }}>{tr('Courier Services', 'Kurýrní dopravci')}</h2>
      <Show when={state.canManage()}>
        <div style={stackSm}>
          <div class="mp-field-row">
            <TextField label="Courier ID" placeholder="courier-ppl-czk" field={form.id} />
            <TextField label="Name (EN)" placeholder="PPL Parcel CZ" field={form.nameEn} />
            <TextField label="Name (CS)" placeholder="PPL Balík ČR" field={form.nameCs} />
            <Field label="Currency">
              <Select value={form.currency()} options={plainOptions(courierCurrencies)} onChange={form.currency.set} />
            </Field>
            <TextField label="Fee Net" placeholder="149" field={form.fee} />
            <TextField label="Free Over Net" placeholder="2500" field={form.freeOver} />
          </div>
          <div style={rowSm}>
            <button class="mp-btn mp-btn-primary mp-btn-sm" onClick={() => run(submit)}>
              {i18n.t('adm-set-courier-add')}
            </button>
          </div>
        </div>
      </Show>
      <div style={stackSm}>
        <For each={options()}>
          {({ currency, courier }) => (
            <SettingRow>
              <div style={stackXs}>
                <div style={{ ...rowSm, 'flex-wrap': 'wrap' }}>
                  <RowTitle>{LocalizedString.text(courier.name, lang())}</RowTitle>
                  <Badge tone="Brand">{currency}</Badge>
                  <Badge>{formatMoney(courier.feeNet, currency, lang())}</Badge>
                  <Show when={courier.freeShippingThresholdNet}>
                    {threshold => (
                      <Badge tone="Emerald">{`Free > ${formatMoney(threshold(), currency, lang())}`}</Badge>
                    )}
                  </Show>
                </div>
                <span style={smallText}>
                  {`${courier.id} · ${LocalizedString.text(courier.estimatedDelivery, lang())}`}
                </span>
              </div>
              <DeleteButton state={state} onClick={() => state.deleteCourierOption(currency, courier.id)} />
            </SettingRow>
          )}
        </For>
      </div>
    </div>
  )
}

function DeleteButton(props: { state: BackofficeState; onClick: () => Promise<unknown> }): JSX.Element {
  return (
    <Show when={props.state.canManage()}>
      <button class="mp-btn mp-btn-danger mp-btn-sm" onClick={() => run(props.onClick)}>
        {props.state.i18n.t('adm-cat-delete')}
      </button>
    </Show>
  )
}
