import { ShopperSession } from '@mpb/storefront-api'
import {
  Avatar,
  CountPill,
  Icon,
  IconButton,
  type IconName,
  LanguageSwitch,
  Palette,
  rowMd,
  run,
  stackXs,
  ThemeSegmented,
  ThemeToggle,
} from '@mpb/ui-kit'
import { Languages, TierBadge } from '@mpb/ui-shared'
import { type JSX, Show } from 'solid-js'
import type { StorefrontState } from './storefront-state.ts'

type HeaderProps = {
  state: StorefrontState
  adminHref: string | undefined
  designStudioHref: string | undefined
}

export function LogoMark(props: { size?: number }): JSX.Element {
  const size = () => props.size ?? 34
  return (
    <div class="mp-logo-mark" style={{ width: `${size()}px`, height: `${size()}px` }}>
      <Icon name="Printer" size={Math.trunc(size() * 0.55)} strokeWidth={2} />
    </div>
  )
}

/** The sticky header. It holds the mobile menu too, so the menu opens under the header at the current scroll position. */
export function StorefrontHeader(props: HeaderProps): JSX.Element {
  const { state } = props
  const t = (key: string) => state.i18n.t(key)
  const isCs = () => state.i18n.language() === 'Cs'
  const page = () => state.route()._tag
  const cartLabel = () => `${isCs() ? 'Košík' : 'Cart'} (${state.cartItemCount()})`
  const navButton = (icon: IconName, label: string, active: () => boolean, action: () => unknown) => (
    <button
      class={active() ? 'mp-btn mp-btn-nav-active mp-btn-sm' : 'mp-btn mp-btn-ghost mp-btn-sm'}
      aria-current={active() ? 'page' : 'false'}
      onClick={() => run(action)}
    >
      <Icon name={icon} size={16} />
      <span class="mp-nav-label">{t(label)}</span>
    </button>
  )
  const navLink = (icon: IconName, label: string, href: () => string | undefined) => (
    <Show when={href()}>
      {url => (
        <a class="mp-btn mp-btn-ghost mp-btn-sm" href={url()}>
          <Icon name={icon} size={16} />
          <span class="mp-nav-label">{t(label)}</span>
        </a>
      )}
    </Show>
  )
  return (
    <header class="mp-header">
      <div class="mp-header-inner">
        <button
          class="mp-btn mp-btn-ghost mp-hover-clear"
          style={{ padding: '4px 8px 4px 4px', gap: '10px' }}
          aria-label="PrintCraft Studio"
          onClick={() => run(state.openCatalog)}
        >
          <LogoMark />
          <span style={{ 'font-size': '17px', 'font-weight': '800', 'letter-spacing': '-0.3px', color: Palette.ink }}>
            {t('brand-name')}
          </span>
        </button>
        <div
          style={{
            'flex-direction': 'row',
            'align-items': 'center',
            gap: '10px',
            'flex-wrap': 'nowrap',
            'min-width': '0',
          }}
        >
          <nav class="mp-desktop-nav" aria-label={isCs() ? 'Hlavní navigace' : 'Main navigation'}>
            {navButton(
              'Grid',
              'nav-catalog',
              () => page() === 'Catalog' || page() === 'ProductDetail',
              state.openCatalog,
            )}
            {navButton(
              'Wand',
              'nav-builder',
              () => page() === 'Builder',
              () => state.openBuilder(),
            )}
            {navLink('Pencil', 'nav-design-studio', () => props.designStudioHref)}
            <Show when={state.authSession()}>
              {navButton('User', 'nav-account', () => page() === 'Account', state.openAccount)}
            </Show>
            {navLink('Shield', 'nav-admin', () => props.adminHref)}
          </nav>
          <div class="mp-desktop-nav" style={{ gap: '8px' }}>
            <LanguageSwitch
              i18n={state.i18n}
              options={Languages.switchOptions}
              onSelect={language => state.setLanguage(language)}
            />
          </div>
          <ThemeToggle theme={state.theme} i18n={state.i18n} />
          <div class="mp-desktop-nav">
            <Show
              when={state.authSession()}
              fallback={
                <button class="mp-btn mp-btn-secondary mp-btn-sm" onClick={() => state.authModalOpen.set(true)}>
                  <Icon name="LogIn" size={15} />
                  <span class="mp-nav-label">{t('nav-sign-in')}</span>
                </button>
              }
            >
              {session => (
                <button
                  class="mp-btn mp-btn-secondary mp-btn-sm"
                  style={{ padding: '3px 10px 3px 3px', gap: '8px', 'border-radius': '999px' }}
                  onClick={() => run(state.openAccount)}
                >
                  <Avatar name={ShopperSession.displayName(session())} size="sm" />
                  <span class="mp-nav-label" style={{ 'font-size': '13px', 'font-weight': '700', color: Palette.ink }}>
                    {ShopperSession.displayName(session())}
                  </span>
                  <Show when={state.currentCustomer()}>{customer => <TierBadge tier={customer().tier} compact />}</Show>
                </button>
              )}
            </Show>
          </div>
          <button
            class="mp-btn mp-btn-primary mp-btn-sm"
            style={{ padding: '7px 12px' }}
            aria-label={cartLabel()}
            onClick={() => state.cartDrawerOpen.set(true)}
          >
            <Icon name="Cart" size={16} />
            <span class="mp-hide-sm">{t('nav-cart')}</span>
            <CountPill count={state.cartItemCount()} />
          </button>
          <div class="mp-mobile-only">
            <IconButton
              icon={state.mobileMenuOpen() ? 'Close' : 'Menu'}
              ariaLabel="Menu"
              onClick={() => state.mobileMenuOpen.update(open => !open)}
              outlined
            />
          </div>
        </div>
      </div>
      <Show when={state.mobileMenuOpen()}>
        <MobileMenu {...props} />
      </Show>
    </header>
  )
}

const menuItem: JSX.CSSProperties = {
  'justify-content': 'flex-start',
  width: '100%',
  padding: '11px 12px',
  'font-size': '15px',
}

function MobileMenu(props: HeaderProps): JSX.Element {
  const { state } = props
  const t = (key: string) => state.i18n.t(key)
  const leaveFor = (action: () => unknown) => () => {
    state.mobileMenuOpen.set(false)
    run(action)
  }
  const item = (icon: IconName, label: string, action: () => unknown) => (
    <button class="mp-btn mp-btn-ghost" style={menuItem} onClick={leaveFor(action)}>
      <Icon name={icon} size={18} />
      <span>{t(label)}</span>
    </button>
  )
  const link = (icon: IconName, label: string, href: () => string | undefined) => (
    <Show when={href()}>
      {url => (
        <a class="mp-btn mp-btn-ghost" style={menuItem} href={url()}>
          <Icon name={icon} size={18} />
          <span>{t(label)}</span>
        </a>
      )}
    </Show>
  )
  return (
    <div class="mp-mobile-menu" style={{ animation: 'mp-drop-in 160ms ease-out both' }}>
      <Show
        when={state.authSession()}
        fallback={
          <button
            class="mp-btn mp-btn-primary"
            style={{ width: '100%' }}
            onClick={leaveFor(() => state.authModalOpen.set(true))}
          >
            <Icon name="LogIn" size={16} />
            <span>{t('nav-sign-in')}</span>
          </button>
        }
      >
        {session => (
          <div style={{ ...rowMd, padding: '4px 4px 10px 4px', 'border-bottom': `1px solid ${Palette.edge}` }}>
            <Avatar name={ShopperSession.displayName(session())} size="lg" />
            <div style={stackXs}>
              <span style={{ 'font-weight': '700', 'font-size': '15px' }}>{ShopperSession.displayName(session())}</span>
              <Show when={state.currentCustomer()}>{customer => <TierBadge tier={customer().tier} compact />}</Show>
            </div>
          </div>
        )}
      </Show>
      <nav style={{ 'flex-direction': 'column', gap: '2px' }}>
        {item('Grid', 'nav-catalog', state.openCatalog)}
        {item('Wand', 'nav-builder', () => state.openBuilder())}
        {link('Pencil', 'nav-design-studio', () => props.designStudioHref)}
        <Show when={state.authSession()}>{item('User', 'nav-account', state.openAccount)}</Show>
        {link('Shield', 'nav-admin', () => props.adminHref)}
      </nav>
      <div
        style={{
          'flex-direction': 'row',
          gap: '8px',
          'align-items': 'center',
          padding: '10px 0 0 0',
          'border-top': `1px solid ${Palette.edge}`,
        }}
      >
        <LanguageSwitch
          i18n={state.i18n}
          options={Languages.switchOptions}
          onSelect={language => state.setLanguage(language)}
        />
      </div>
      <ThemeSegmented theme={state.theme} i18n={state.i18n} />
    </div>
  )
}
