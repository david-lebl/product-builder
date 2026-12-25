import type { PaymentMethod } from '@mpb/ordering-core'
import { LocalizedString, Money } from '@mpb/shared'
import { ShopperSession } from '@mpb/storefront-api'
import {
  Badge,
  Icon,
  labelStyle,
  mutedText,
  Palette,
  rowBetween,
  run,
  Segmented,
  sectionTitle,
  smallText,
} from '@mpb/ui-kit'
import { CompanyLookupField, formatMoney } from '@mpb/ui-shared'
import { For, type JSX, Show } from 'solid-js'
import { TextField } from '../fields.tsx'
import type { CheckoutProps } from './checkout-view.tsx'
import { ShippingChoice } from './shipping-choice.ts'

const column = (gap: string): JSX.CSSProperties => ({ 'flex-direction': 'column', gap })
const cardTitle: JSX.CSSProperties = { 'font-weight': '700', 'font-size': '14px', color: Palette.ink }
const optionClass = (selected: boolean): string => (selected ? 'mp-option-card-active' : 'mp-option-card')

function Step(props: { title: string; children: JSX.Element }): JSX.Element {
  return (
    <div class="mp-card">
      <h2 style={{ ...sectionTitle, margin: '0' }}>{props.title}</h2>
      {props.children}
    </div>
  )
}

function UnavailableReason(props: { reason: string | undefined }): JSX.Element {
  return (
    <Show when={props.reason}>
      {reason => <div style={{ 'font-size': '12px', color: Palette.roseInk }}>{reason()}</div>}
    </Show>
  )
}

// ── Contact & billing ────────────────────────────────────────────────────────

export function ContactStep(props: CheckoutProps): JSX.Element {
  const { session } = props
  const t = (key: string) => props.state.i18n.t(key)
  return (
    <Step title={t('checkout-step-contact')}>
      <AccountPrompt {...props} />
      <BuyerBlock {...props} />
      <div class="mp-field-row">
        <TextField label={t('checkout-full-name')} value={session.fullNameRef} placeholder="Jan Novák" />
        <TextField type="email" label={t('checkout-email')} value={session.emailRef} placeholder="jan@example.com" />
        <TextField type="tel" label={t('checkout-phone')} value={session.phoneRef} placeholder="+420 601 234 567" />
      </div>
      <div class="mp-field-row">
        <TextField label={t('checkout-street')} value={session.billStreetRef} placeholder="Vodičkova 12" />
        <TextField label={t('checkout-city')} value={session.billCityRef} placeholder="Praha" />
        <TextField label={t('checkout-postal')} value={session.billPostalRef} placeholder="11000" />
        <TextField label={t('checkout-country')} value={session.billCountryRef} placeholder="CZ" />
      </div>
    </Step>
  )
}

/** Sign-in call-to-action for guests; a "signed in as" note once the customer is logged in. */
function AccountPrompt(props: CheckoutProps): JSX.Element {
  const { state } = props
  const note: JSX.CSSProperties = { padding: '12px 14px', 'border-radius': '12px' }
  return (
    <Show
      when={state.authSession()}
      fallback={
        <div
          class="mp-checkout-login"
          style={{
            ...rowBetween,
            ...note,
            'flex-wrap': 'wrap',
            gap: '10px',
            'background-color': Palette.brandSoft,
            border: `1px solid ${Palette.brandBorder}`,
          }}
        >
          <div style={{ ...column('2px'), 'flex-grow': '1', 'min-width': '200px' }}>
            <span style={{ 'font-weight': '700', 'font-size': '14px', color: Palette.brandDark }}>
              {state.i18n.t('checkout-login-title')}
            </span>
            <span style={{ 'font-size': '13px', color: Palette.brandDark }}>{state.i18n.t('checkout-login-hint')}</span>
          </div>
          <button class="mp-btn mp-btn-primary mp-btn-sm" onClick={() => state.authModalOpen.set(true)}>
            <Icon name="LogIn" size={15} />
            <span>{state.i18n.t('checkout-login-cta')}</span>
          </button>
        </div>
      }
    >
      {signedIn => (
        <div
          style={{
            ...note,
            'flex-direction': 'row',
            'align-items': 'center',
            gap: '8px',
            padding: '10px 14px',
            'background-color': Palette.emeraldSoft,
            border: `1px solid ${Palette.emeraldBorder}`,
          }}
        >
          <span style={{ 'font-size': '13px', 'font-weight': '600', color: Palette.emeraldInk }}>
            {state.i18n.t('checkout-logged-in-as', { name: ShopperSession.displayName(signedIn()) })}
          </span>
        </div>
      )}
    </Show>
  )
}

/** "Buying as" switch; in company mode the IČO comes first and fills the rest from ARES. */
function BuyerBlock(props: CheckoutProps): JSX.Element {
  const { session } = props
  const { i18n } = props.state
  const t = (key: string) => i18n.t(key)
  return (
    <div style={column('12px')}>
      <div style={column('6px')}>
        <label style={labelStyle}>{t('checkout-buyer-type')}</label>
        <Segmented
          options={[
            { value: false, label: <span>{t('checkout-buyer-person')}</span> },
            { value: true, label: <span>{t('checkout-buyer-company')}</span> },
          ]}
          current={session.companyModeRef()}
          onSelect={company => session.companyModeRef.set(company)}
          ariaLabel="Buyer type"
        />
      </div>
      <Show when={session.companyModeRef()}>
        <div class="mp-checkout-company" style={column('10px')}>
          <span style={smallText}>{t('checkout-buyer-company-hint')}</span>
          <CompanyLookupField
            i18n={i18n}
            controller={session.companyLookup}
            label={<span>{t('checkout-ico')}</span>}
            placeholder="27074358"
            required
          />
          <div class="mp-field-row">
            <TextField label={t('checkout-company')} value={session.companyRef} placeholder="Print Shop Pro s.r.o." />
            <TextField label={t('checkout-dic')} value={session.dicRef} placeholder="CZ27074358" />
          </div>
        </div>
      </Show>
    </div>
  )
}

// ── Delivery ─────────────────────────────────────────────────────────────────

export function DeliveryStep(props: CheckoutProps): JSX.Element {
  const { state, session } = props
  const t = (key: string) => state.i18n.t(key)
  const lang = state.i18n.language
  return (
    <Step title={t('checkout-step-delivery')}>
      <Show when={session.optionsRef()} fallback={<span style={mutedText}>Loading delivery options...</span>}>
        {options => (
          <div class="mp-option-grid">
            <For each={options().deliveryOptions}>
              {option => (
                <button
                  class={optionClass(session.selectedDeliv()?.id === option.id)}
                  disabled={!option.available}
                  onClick={() => {
                    session.selectedDeliv.set(option)
                    run(() => session.refreshPreview())
                  }}
                >
                  <div style={rowBetween}>
                    <span style={cardTitle}>{LocalizedString.text(option.name, lang())}</span>
                    <Show
                      when={option.freeShippingApplied || Money.isZero(option.feeGross)}
                      fallback={<Badge tone="Neutral">{formatMoney(option.feeGross, option.currency, lang())}</Badge>}
                    >
                      <Badge tone="Emerald">{t('checkout-free-badge')}</Badge>
                    </Show>
                  </div>
                  <div style={smallText}>{LocalizedString.text(option.description, lang())}</div>
                  <UnavailableReason reason={option.unavailableReason} />
                </button>
              )}
            </For>
          </div>
        )}
      </Show>
      <Show when={session.selectedDeliv()?.isPickup === false}>
        <ShippingAddress {...props} />
      </Show>
    </Step>
  )
}

function ShippingAddress(props: CheckoutProps): JSX.Element {
  const { session } = props
  const t = (key: string) => props.state.i18n.t(key)
  return (
    <div style={{ ...column('10px'), padding: '10px 0 0 0', 'border-top': `1px solid ${Palette.edge}` }}>
      <Show
        when={session.savedShipRef().length > 0}
        fallback={
          <div style={{ 'flex-direction': 'row', 'align-items': 'center', gap: '8px' }}>
            <input
              type="checkbox"
              checked={session.sameShipRef()}
              onChange={ev => session.sameShipRef.set(ev.currentTarget.checked)}
            />
            <span style={{ 'font-size': '13px', color: Palette.inkSecondary }}>{t('checkout-same-shipping')}</span>
          </div>
        }
      >
        <SavedShippingPicker {...props} />
      </Show>
      <Show when={!session.sameShipRef()}>
        <div style={column('8px')}>
          <span style={labelStyle}>{t('checkout-shipping-title')}</span>
          <div class="mp-field-row">
            <TextField label={t('checkout-street')} value={session.shipStreetRef} placeholder="Doručovací 5" />
            <TextField label={t('checkout-city')} value={session.shipCityRef} placeholder="Brno" />
            <TextField label={t('checkout-postal')} value={session.shipPostalRef} placeholder="60200" />
            <TextField label={t('checkout-country')} value={session.shipCountryRef} placeholder="CZ" />
          </div>
        </div>
      </Show>
    </div>
  )
}

/** One-click picker over the account's saved delivery addresses, plus "same as billing" and "different address". */
function SavedShippingPicker(props: CheckoutProps): JSX.Element {
  const { session } = props
  const t = (key: string) => props.state.i18n.t(key)
  const choice = () =>
    ShippingChoice.of(
      session.sameShipRef(),
      session.savedShipRef(),
      session.shipStreetRef(),
      session.shipCityRef(),
      session.shipPostalRef(),
      session.shipCountryRef(),
    )
  const card = (active: () => boolean, onPick: () => void, title: () => JSX.Element, description: () => string) => (
    <button
      class={`${optionClass(active())} mp-ship-choice`}
      onClick={() => {
        onPick()
        run(() => session.refreshPreview())
      }}
    >
      {title()}
      <div style={smallText}>{description()}</div>
    </button>
  )
  return (
    <div style={column('8px')}>
      <span style={labelStyle}>{t('checkout-ship-to')}</span>
      <div class="mp-option-grid">
        {card(
          () => choice()._tag === 'SameAsBilling',
          () => session.sameShipRef.set(true),
          () => (
            <span style={cardTitle}>{t('checkout-ship-same-billing')}</span>
          ),
          () => t('checkout-ship-same-billing-desc'),
        )}
        <For each={session.savedShipRef()}>
          {({ address, isDefault }, index) =>
            card(
              () => {
                const active = choice()
                return active._tag === 'Saved' && active.index === index()
              },
              () => session.selectSavedShipping(address),
              () => (
                <div style={rowBetween}>
                  <span style={cardTitle}>{address.street}</span>
                  <Show when={isDefault}>
                    <Badge tone="Emerald">{t('account-default-badge')}</Badge>
                  </Show>
                </div>
              ),
              () => `${address.postalCode} ${address.city}, ${address.countryCode}`,
            )
          }
        </For>
        {card(
          () => choice()._tag === 'Other',
          () => session.selectNewShipping(),
          () => (
            <span style={cardTitle}>{t('checkout-ship-new')}</span>
          ),
          () => t('checkout-ship-new-desc'),
        )}
      </div>
    </div>
  )
}

// ── Payment ──────────────────────────────────────────────────────────────────

const paymentCopy: Record<PaymentMethod, string> = {
  BankTransferQR: 'checkout-pay-qr',
  Card: 'checkout-pay-card',
  InvoiceOnAccount: 'checkout-pay-invoice',
}

export function PaymentStep(props: CheckoutProps): JSX.Element {
  const { session } = props
  const t = (key: string) => props.state.i18n.t(key)
  return (
    <Step title={t('checkout-step-payment')}>
      <Show when={session.optionsRef()} fallback={<span style={mutedText}>Loading payment options...</span>}>
        {options => (
          <div class="mp-option-grid">
            <For each={options().paymentOptions}>
              {option => (
                <button
                  class={optionClass(session.selectedPay() === option.method)}
                  disabled={!option.available}
                  onClick={() => session.selectedPay.set(option.method)}
                >
                  <div style={rowBetween}>
                    <span style={cardTitle}>{t(paymentCopy[option.method])}</span>
                    <Show
                      when={
                        option.method === 'InvoiceOnAccount' && option.available && options().prefill.invoiceDueDays
                      }
                    >
                      {days => <Badge tone="Emerald">{`Net ${days()}`}</Badge>}
                    </Show>
                  </div>
                  <div style={smallText}>{t(`${paymentCopy[option.method]}-desc`)}</div>
                  <UnavailableReason reason={option.unavailableReason} />
                </button>
              )}
            </For>
          </div>
        )}
      </Show>
    </Step>
  )
}

// ── Promo code & note ────────────────────────────────────────────────────────

export function NoteStep(props: CheckoutProps): JSX.Element {
  const { session } = props
  const t = (key: string) => props.state.i18n.t(key)
  return (
    <Step title={t('checkout-step-note')}>
      <div style={{ 'flex-direction': 'row', gap: '8px', 'align-items': 'flex-end' }}>
        <TextField label={t('cart-promo-label')} value={session.promoOverride} placeholder="SAVE10, FREESHIP..." />
        <button class="mp-btn mp-btn-secondary" onClick={() => run(() => session.applyPromo())}>
          {t('cart-promo-apply')}
        </button>
      </div>
      <div class="mp-field">
        <textarea
          class="mp-input"
          style={{ 'min-height': '76px' }}
          value={session.noteRef()}
          onInput={ev => session.noteRef.set(ev.currentTarget.value)}
          placeholder="Delivery instructions or PO reference..."
        />
      </div>
    </Step>
  )
}
