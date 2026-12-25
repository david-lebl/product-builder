import type { CustomerView } from '@mpb/customers-core'
import { OrderAccess } from '@mpb/storefront-api'
import { Badge, mutedText, Palette, rowBetween, run, sectionTitle, smallText } from '@mpb/ui-kit'
import { formatMoney, TierBadge } from '@mpb/ui-shared'
import { For, type JSX, Show } from 'solid-js'
import { AddressesCard } from './account-addresses.tsx'
import { caseOf } from './case-of.ts'
import { ProfileField } from './fields.tsx'
import { OrderCard, PaymentModal } from './order-card.tsx'
import type { StorefrontState } from './storefront-state.ts'

/** Customer account page: organization & billing profile, editable addresses, and the order history (progress, payment
 * options, artwork status + re-upload).
 */
export function AccountView(props: { state: StorefrontState }): JSX.Element {
  const { state } = props
  const t = (key: string) => state.i18n.t(key)
  return (
    <Show
      when={state.currentCustomer()}
      fallback={
        <div class="mp-card" style={{ 'align-items': 'center', 'text-align': 'center', padding: '48px 24px' }}>
          <h1 style={{ ...sectionTitle, margin: '0' }}>{t('account-title')}</h1>
          <p style={{ ...mutedText, margin: '0' }}>{t('account-not-signed-in')}</p>
          <button class="mp-btn mp-btn-primary" onClick={() => state.authModalOpen.set(true)}>
            {t('nav-sign-in')}
          </button>
        </div>
      }
    >
      {customer => (
        <div style={{ 'flex-direction': 'column', gap: '22px', width: '100%' }}>
          <div style={rowBetween}>
            <h1 style={{ margin: '0', 'font-size': '26px', 'font-weight': '800', color: Palette.ink }}>
              {t('account-title')}
            </h1>
            <button class="mp-btn mp-btn-secondary mp-btn-sm" onClick={() => run(() => state.signOut())}>
              {t('nav-sign-out')}
            </button>
          </div>
          <ProfileCard state={state} customer={customer()} />
          <AddressesCard state={state} customer={customer()} />
          <OrderHistory state={state} />
          <PaymentModal state={state} lang={state.i18n.language()} />
        </div>
      )}
    </Show>
  )
}

function ProfileCard(props: { state: StorefrontState; customer: CustomerView }): JSX.Element {
  const { i18n } = props.state
  const isCs = () => i18n.language() === 'Cs'
  const terms: JSX.CSSProperties = { 'font-size': '14px' }
  return (
    <div class="mp-card">
      <div style={rowBetween}>
        <h2 style={{ ...sectionTitle, margin: '0' }}>{i18n.t('account-profile-title')}</h2>
        <div style={{ 'flex-direction': 'row', gap: '6px' }}>
          <Badge tone="Neutral">{props.customer.segment}</Badge>
          <TierBadge tier={props.customer.tier} />
        </div>
      </div>
      <div class="mp-field-row">
        <ProfileField title={isCs() ? 'Kontakt' : 'Contact'}>
          {`${props.customer.contact.firstName} ${props.customer.contact.lastName} · ${props.customer.contact.email}`}
        </ProfileField>
        <Show when={props.customer.company}>
          {company => (
            <ProfileField title={isCs() ? 'Společnost' : 'Company'}>
              {`${company().legalName} (IČO ${company().registrationNumber}${company().vatId ? `, DIČ ${company().vatId}` : ''})`}
            </ProfileField>
          )}
        </Show>
        <div class="mp-field">
          <span style={{ ...smallText, 'font-weight': '700' }}>{i18n.t('account-payment-terms')}</span>
          <Show
            when={caseOf(props.customer.paymentTerms, 'NetInvoice')}
            fallback={
              <span style={{ ...terms, 'font-weight': '600', color: Palette.ink }}>{i18n.t('account-prepaid')}</span>
            }
          >
            {net => (
              <span style={{ ...terms, 'font-weight': '700', color: Palette.emeraldInk }}>
                {i18n.t('account-net-invoice', {
                  days: String(net().dueDays),
                  limit: formatMoney(net().creditLimit.amount, net().creditLimit.currency, i18n.language()),
                })}
              </span>
            )}
          </Show>
        </div>
      </div>
    </div>
  )
}

function OrderHistory(props: { state: StorefrontState }): JSX.Element {
  const { state } = props
  const t = (key: string) => state.i18n.t(key)
  return (
    <div class="mp-card">
      <div style={rowBetween}>
        <h2 style={{ ...sectionTitle, margin: '0' }}>{t('account-orders-title')}</h2>
        <Badge tone="Neutral">{state.orders().length}</Badge>
      </div>
      <Show
        when={state.orders().length > 0}
        fallback={
          <div style={{ 'flex-direction': 'column', 'align-items': 'center', gap: '10px', padding: '24px 0' }}>
            <p style={{ ...mutedText, margin: '0' }}>{t('account-orders-empty')}</p>
            <button class="mp-btn mp-btn-primary mp-btn-sm" onClick={() => run(() => state.openBuilder())}>
              {t('account-orders-cta')}
            </button>
          </div>
        }
      >
        <div style={{ 'flex-direction': 'column', gap: '14px' }}>
          <For each={state.orders()}>
            {order => (
              <OrderCard
                state={state}
                order={order}
                access={OrderAccess.Mine(order.id)}
                artworks={state.orderArtworks()[order.id] ?? []}
                lang={state.i18n.language()}
              />
            )}
          </For>
        </div>
      </Show>
    </div>
  )
}
