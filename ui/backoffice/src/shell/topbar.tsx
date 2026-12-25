import type { StaffAuthResult } from '@mpb/backoffice-api'
import { Avatar, Icon, IconButton, LanguageSwitch, Palette, rowSm, run, ThemeToggle } from '@mpb/ui-kit'
import { Languages } from '@mpb/ui-shared'
import { For, type JSX, Show } from 'solid-js'
import { inlineCopy } from '../views/view-helpers.tsx'
import { isActive, navItems, type ShellProps } from './navigation.ts'

const glyph = (color: string): JSX.CSSProperties => ({ color, 'flex-direction': 'row' })

/** Sticky bar over the workspace: where the user is, language, theme, refresh and sign-out. */
export function Topbar(props: ShellProps & { staff: StaffAuthResult['employee'] }): JSX.Element {
  const { state } = props
  const { i18n } = state
  const tr = inlineCopy(i18n)
  const section = () => navItems.find(item => isActive(item, state.route()))!
  return (
    <header class="mp-admin-topbar">
      <div style={{ ...rowSm, 'min-width': '0' }}>
        <div class="mp-mobile-only">
          <IconButton
            icon={state.mobileNavOpen() ? 'Close' : 'Menu'}
            ariaLabel="Menu"
            onClick={() => state.mobileNavOpen.update(open => !open)}
            outlined
          />
        </div>
        <div style={{ ...rowSm, 'min-width': '0' }} aria-label="Breadcrumb">
          <span class="mp-hide-sm" style={{ 'font-size': '14px', 'font-weight': '600', color: Palette.inkMuted }}>
            {i18n.t('adm-brand-subtitle')}
          </span>
          <span class="mp-hide-sm" style={glyph(Palette.edgeStrong)}>
            <Icon name="ChevronRight" size={15} />
          </span>
          <span style={glyph(Palette.brand)}>
            <Icon name={section().icon} size={17} />
          </span>
          <span style={{ 'font-size': '15px', 'font-weight': '700', color: Palette.ink, 'white-space': 'nowrap' }}>
            {i18n.t(section().labelKey)}
          </span>
        </div>
      </div>
      <div style={rowSm}>
        <Show when={props.onBackToStorefront}>
          {goBack => (
            <button class="mp-btn mp-btn-ghost mp-btn-sm mp-hide-sm" onClick={() => run(goBack())}>
              <Icon name="Store" size={15} />
              <span>{i18n.t('adm-back-to-storefront')}</span>
            </button>
          )}
        </Show>
        <div class="mp-hide-sm">
          <LanguageSwitch i18n={i18n} options={Languages.switchOptions} onSelect={l => state.setLanguage(l)} />
        </div>
        <ThemeToggle theme={state.theme} i18n={i18n} />
        <IconButton icon="Refresh" ariaLabel={tr('Refresh', 'Obnovit')} onClick={() => state.refreshCurrentRoute()} />
        <div
          class="mp-hide-sm"
          style={{ width: '1px', height: '24px', 'background-color': Palette.edge, margin: '0 4px' }}
        />
        <button
          class="mp-btn mp-btn-ghost mp-btn-sm"
          style={{ padding: '3px 10px 3px 3px', 'border-radius': '999px' }}
          onClick={() => run(() => state.logout())}
        >
          <Avatar name={props.staff.displayName} size="sm" />
          <span class="mp-hide-sm">{i18n.t('adm-sign-out')}</span>
          <Icon name="LogOut" size={15} />
        </button>
      </div>
    </header>
  )
}

/** The sections and settings of small screens, opened by the topbar's menu button. */
export function MobileNav(props: ShellProps): JSX.Element {
  const { state } = props
  const { i18n } = state
  return (
    <Show when={state.mobileNavOpen()}>
      <div class="mp-admin-mobile-nav">
        <For each={navItems}>
          {item => (
            <button
              class={isActive(item, state.route()) ? 'mp-btn mp-btn-nav-active' : 'mp-btn mp-btn-ghost'}
              style={{ 'justify-content': 'flex-start', width: '100%', padding: '10px 12px' }}
              onClick={() => run(() => state.navigate(item.route))}
            >
              <Icon name={item.icon} size={18} />
              <span>{i18n.t(item.labelKey)}</span>
            </button>
          )}
        </For>
        <div
          style={{
            'flex-direction': 'row',
            gap: '8px',
            'align-items': 'center',
            padding: '10px 0 2px 0',
            'border-top': `1px solid ${Palette.edge}`,
          }}
        >
          <LanguageSwitch i18n={i18n} options={Languages.switchOptions} onSelect={l => state.setLanguage(l)} />
          <Show when={props.onBackToStorefront}>
            {goBack => (
              <button
                class="mp-btn mp-btn-secondary mp-btn-sm"
                style={{ 'flex-grow': '1' }}
                onClick={() => {
                  state.mobileNavOpen.set(false)
                  run(goBack())
                }}
              >
                <Icon name="Store" size={15} />
                <span>{i18n.t('adm-back-to-storefront')}</span>
              </button>
            )}
          </Show>
        </div>
      </div>
    </Show>
  )
}
