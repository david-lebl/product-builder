import type { DiscountCodeId } from '@mpb/shared'
import {
  ActionMenuHandle,
  AlertBanner,
  ConfirmDialog,
  ConfirmDialogHandle,
  makeTableState,
  ref,
  stackMd,
  TabBar,
  type TabItem,
} from '@mpb/ui-kit'
import { type JSX, Match, Show, Switch } from 'solid-js'
import type { BackofficeState } from '../state/index.ts'
import { PageTitle, textsOf } from './manager-parts.tsx'
import { Agreements, makeAgreementEditors } from './pricing/agreements.tsx'
import { CostSheets, type OverheadDrafts } from './pricing/cost-sheets.tsx'
import { MarginSimulator, makeSimulatorForm } from './pricing/margin-simulator.tsx'
import { Pricelists } from './pricing/pricelists.tsx'
import { PromoCodes } from './pricing/promo-codes.tsx'
import { makePromoForm } from './pricing/promo-create-form.tsx'

/** Pricing manager: live margin simulator (default tab), promo codes, B2B price agreements, pricelists and production
 * cost sheets.
 */
export function PricingManagerView(props: { state: BackofficeState }): JSX.Element {
  const { state } = props
  const t = textsOf(state.i18n)
  const dialog = new ConfirmDialogHandle()
  const menu = new ActionMenuHandle()
  const simulator = makeSimulatorForm()
  const promoTable = makeTableState<DiscountCodeId>()
  const promoForm = makePromoForm()
  const agreementTable = makeTableState<string>()
  const editors = makeAgreementEditors(state)
  const pricelistTable = makeTableState<string>({ defaultSort: { columnId: 'id', ascending: true }, pageSize: 25 })
  const overhead = ref<OverheadDrafts>({})

  const tab = () => state.pricingFocusTab()
  const rateCount = () => state.pricelists().reduce((count, pl) => count + pl.entries.length, 0)
  const tabs = (): TabItem<string>[] => [
    { value: 'simulator', label: t.pick('Margin Simulator', 'Simulátor marže') },
    { value: 'promos', label: t.pick('Promo Codes', 'Slevové kódy'), count: state.promoCodes().length },
    { value: 'agreements', label: t.pick('B2B Agreements', 'B2B smlouvy'), count: state.agreements().length },
    { value: 'pricelists', label: t.pick('Pricelists', 'Ceníky'), count: rateCount() },
    { value: 'costs', label: t.pick('Cost Sheets', 'Nákladové listy'), count: state.costSheets().length },
  ]

  return (
    <>
      <div style={{ ...stackMd, width: '100%' }}>
        <PageTitle title={state.i18n.t('adm-pri-title')} subtitle={state.i18n.t('adm-pri-subtitle')} />
        <Show when={!state.canManage() && tab() !== 'simulator'}>
          <AlertBanner
            tone="Amber"
            title={<span>{t.pick('Read-Only', 'Pouze čtení')}</span>}
            lines={[
              t.pick(
                'Pricing & promo mutations require Manager or Admin role.',
                'Úpravy cen a slev vyžadují roli Manager nebo Admin.',
              ),
            ]}
          />
        </Show>
        <TabBar items={tabs()} active={tab()} onSelect={state.pricingFocusTab.set} />
        <Switch fallback={<MarginSimulator state={state} form={simulator} />}>
          <Match when={tab() === 'promos'}>
            <PromoCodes state={state} table={promoTable} form={promoForm} dialog={dialog} menu={menu} />
          </Match>
          <Match when={tab() === 'agreements'}>
            <Agreements state={state} table={agreementTable} editors={editors} dialog={dialog} menu={menu} />
          </Match>
          <Match when={tab() === 'pricelists'}>
            <Pricelists state={state} table={pricelistTable} />
          </Match>
          <Match when={tab() === 'costs'}>
            <CostSheets state={state} overhead={overhead} />
          </Match>
        </Switch>
      </div>
      <ConfirmDialog handle={dialog} />
    </>
  )
}
