import type { OrderAccessKey, OrderView } from '@mpb/ordering-core'
import { OrderAccess } from '@mpb/storefront-api'
import { AlertBanner, mutedText, Palette, rowBetween, run, sectionTitle, smallText, stackXs } from '@mpb/ui-kit'
import { type JSX, Match, Show, Switch } from 'solid-js'
import { caseOf } from './case-of.ts'
import { formatAddress } from './fields.tsx'
import { OrderCard, PaymentModal } from './order-card.tsx'
import type { StorefrontState } from './storefront-state.ts'

/** A guest order's own page, opened by the private link from its e-mails (`#/order/<key>`): the order's progress,
 * payment, contact & delivery details, and its artwork (uploading or replacing files while that is allowed). Works
 * without signing in; the link is the credential, so it covers exactly this one order.
 */
export function OrderLinkView(props: { state: StorefrontState }): JSX.Element {
  const { state } = props
  const t = (key: string, args?: Record<string, string>) => state.i18n.t(key, args)
  const lang = state.i18n.language
  return (
    <Switch>
      <Match when={state.linkedOrder()._tag === 'Loading'}>
        <div class="mp-card" style={{ 'align-items': 'center', padding: '48px 24px' }}>
          <p style={{ ...mutedText, margin: '0' }}>{t('order-link-loading')}</p>
        </div>
      </Match>
      <Match when={state.linkedOrder()._tag === 'NotFound'}>
        <div
          class="mp-card mp-order-link-invalid"
          style={{ 'align-items': 'center', 'text-align': 'center', gap: '12px', padding: '48px 24px' }}
        >
          <h1 style={{ ...sectionTitle, margin: '0' }}>{t('order-link-invalid-title')}</h1>
          <p style={{ ...mutedText, margin: '0' }}>{t('order-link-invalid-text')}</p>
          <button class="mp-btn mp-btn-primary" onClick={() => run(state.openCatalog)}>
            {t('order-link-back')}
          </button>
        </div>
      </Match>
      <Match when={caseOf(state.linkedOrder(), 'Failed')}>
        {failed => <AlertBanner tone="Rose" title={<span>{t('order-link-failed')}</span>} lines={[failed().message]} />}
      </Match>
      <Match when={caseOf(state.linkedOrder(), 'Loaded')}>
        {loaded => (
          <div class="mp-order-link" style={{ 'flex-direction': 'column', gap: '22px', width: '100%' }}>
            <h1 style={{ margin: '0', 'font-size': '26px', 'font-weight': '800', color: Palette.ink }}>
              {t('order-link-title', { number: loaded().order.orderNumber })}
            </h1>
            <AlertBanner
              tone="Brand"
              title={
                <div style={stackXs}>
                  <span style={{ 'font-weight': '700' }}>{t('order-link-private-title')}</span>
                  <span>{t('order-link-private-text')}</span>
                </div>
              }
              lines={[]}
            />
            <OrderDetails state={state} order={loaded().order} />
            <LinkToAccountCard state={state} accessKey={loaded().key} />
            <OrderCard
              state={state}
              order={loaded().order}
              access={OrderAccess.Link(loaded().key)}
              artworks={loaded().artworks}
              lang={lang()}
            />
            <PaymentModal state={state} lang={lang()} />
          </div>
        )}
      </Match>
    </Switch>
  )
}

/** Lets a customer attach a guest order to their existing account: prompts to sign in when browsing as a guest, or
 * offers a one-click link once signed in. Reused on the guest checkout confirmation screen.
 */
export function LinkToAccountCard(props: { state: StorefrontState; accessKey: OrderAccessKey }): JSX.Element {
  const { state } = props
  const t = (key: string, args?: Record<string, string>) => state.i18n.t(key, args)
  const card = (title: () => string, text: () => string, button: () => JSX.Element) => (
    <div class="mp-card mp-order-link-claim" style={{ ...rowBetween, 'flex-wrap': 'wrap', gap: '12px' }}>
      <div style={{ ...stackXs, 'flex-grow': '1', 'min-width': '220px' }}>
        <h2 style={{ ...sectionTitle, margin: '0' }}>{title()}</h2>
        <p style={{ ...mutedText, margin: '0' }}>{text()}</p>
      </div>
      {button()}
    </div>
  )
  return (
    <Show
      when={state.currentCustomer()}
      fallback={card(
        () => t('order-link-claim-guest-title'),
        () => t('order-link-claim-guest-text'),
        () => (
          <button class="mp-btn mp-btn-secondary mp-order-link-claim-btn" onClick={() => state.authModalOpen.set(true)}>
            {t('order-link-claim-sign-in')}
          </button>
        ),
      )}
    >
      {customer =>
        card(
          () => t('order-link-claim-title'),
          () => {
            const { firstName, lastName, email } = customer().contact
            return t('order-link-claim-text', { name: `${firstName} ${lastName}`, email })
          },
          () => (
            <button
              class="mp-btn mp-btn-primary mp-order-link-claim-btn"
              onClick={() => run(() => state.linkGuestOrderToAccount(props.accessKey))}
            >
              {t('order-link-claim-btn')}
            </button>
          ),
        )
      }
    </Show>
  )
}

/** Who ordered and where it goes (frozen at checkout). */
function OrderDetails(props: { state: StorefrontState; order: OrderView }): JSX.Element {
  const t = (key: string) => props.state.i18n.t(key)
  const field = (heading: string, content: () => string) => (
    <div class="mp-field">
      <span style={{ ...smallText, 'font-weight': '700' }}>{t(heading)}</span>
      <div style={{ 'font-size': '14px', 'font-weight': '600', color: Palette.ink }}>
        <span>{content()}</span>
      </div>
    </div>
  )
  return (
    <div class="mp-card">
      <h2 style={{ ...sectionTitle, margin: '0' }}>{t('order-link-details')}</h2>
      <div class="mp-field-row">
        {field('order-link-contact', () => `${props.order.customer.fullName} · ${props.order.customer.email}`)}
        {field('order-link-billing', () => formatAddress(props.order.billingAddress))}
        {field('order-link-delivery', () => {
          const { delivery } = props.order
          return delivery._tag === 'Courier' ? formatAddress(delivery.shippingAddress) : t('order-link-pickup')
        })}
      </div>
    </div>
  )
}
