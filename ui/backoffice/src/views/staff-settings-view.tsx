import { mutedText, ref, stackMd, TabBar, type TabItem } from '@mpb/ui-kit'
import { type JSX, Match, Switch } from 'solid-js'
import type { BackofficeState } from '../state/index.ts'
import { PageTitle } from './manager-parts.tsx'
import { BankSettings, makeBankForm } from './settings/bank-settings.tsx'
import { DeliverySettings, makeCourierForm, makePickupForm } from './settings/delivery-settings.tsx'
import { makeStaffForm, StaffDirectory } from './settings/staff-directory.tsx'
import { inlineCopy } from './view-helpers.tsx'

type Tab = 'Staff' | 'Delivery' | 'Bank'

/** Staff directory (changes: Admin) and the store's delivery and bank transfer QR settings (Manager | Admin). */
export function StaffSettingsView(props: { state: BackofficeState }): JSX.Element {
  const { state } = props
  const { i18n, staffMembers, deliverySettings } = state
  const tr = inlineCopy(i18n)
  const tab = ref<Tab>('Staff')
  // The drafts outlive their tab.
  const staffForm = makeStaffForm()
  const pickupForm = makePickupForm()
  const courierForm = makeCourierForm()
  const bankForm = makeBankForm()

  const tabs = (): TabItem<Tab>[] => {
    const settings = deliverySettings()
    return [
      { value: 'Staff', label: tr('Staff Directory', 'Zaměstnanci'), count: staffMembers().length },
      {
        value: 'Delivery',
        label: tr('Pickup & Couriers', 'Odběr a dopravci'),
        count: settings?.pickupLocations.length,
      },
      {
        value: 'Bank',
        label: tr('Bank QR Accounts', 'Bankovní QR účty'),
        count: settings && Object.keys(settings.bankAccounts).length,
      },
    ]
  }
  const loading = (text: string) => (
    <div class="mp-card">
      <span style={mutedText}>{text}</span>
    </div>
  )

  return (
    <div style={{ ...stackMd, width: '100%' }}>
      <PageTitle title={i18n.t('adm-set-title')} subtitle={i18n.t('adm-set-subtitle')} />
      <TabBar items={tabs()} active={tab()} onSelect={tab.set} />
      <Switch>
        <Match when={tab() === 'Staff'}>
          <StaffDirectory state={state} form={staffForm} />
        </Match>
        <Match when={tab() === 'Delivery' && deliverySettings()}>
          {settings => (
            <DeliverySettings state={state} settings={settings()} pickupForm={pickupForm} courierForm={courierForm} />
          )}
        </Match>
        <Match when={tab() === 'Bank' && deliverySettings()}>
          {settings => <BankSettings state={state} settings={settings()} form={bankForm} />}
        </Match>
        <Match when={tab() === 'Delivery'}>{loading('Loading settings...')}</Match>
        <Match when={tab() === 'Bank'}>{loading('Loading bank accounts...')}</Match>
      </Switch>
    </div>
  )
}
