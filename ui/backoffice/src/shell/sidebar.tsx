import type { StaffAuthResult } from '@mpb/backoffice-api'
import { EmployeeRole } from '@mpb/identity-core'
import { Avatar, Icon, rowWrap, run } from '@mpb/ui-kit'
import { For, type JSX, Show } from 'solid-js'
import { AdminPalette } from '../theme.ts'
import { isActive, navCount, navItems, type ShellProps } from './navigation.ts'

const { sidebarAccent, sidebarHover, sidebarMuted, sidebarText } = AdminPalette

/** Desktop navigation: brand, sections with their open-work counts, and the signed-in staff member. */
export function Sidebar(props: ShellProps & { staff: StaffAuthResult['employee'] }): JSX.Element {
  const { state } = props
  const { i18n } = state
  const roles = () => EmployeeRole.options.filter(r => props.staff.roles.includes(r))
  return (
    <div class="mp-admin-sidebar">
      <div style={{ 'flex-direction': 'row', 'align-items': 'center', gap: '11px', padding: '4px 6px 8px 6px' }}>
        <div class="mp-logo-mark">
          <Icon name="Printer" size={19} />
        </div>
        <div style={{ 'flex-direction': 'column', gap: '1px', 'min-width': '0' }}>
          <span style={{ 'font-size': '15px', 'font-weight': '800', 'letter-spacing': '-0.2px', color: 'white' }}>
            {i18n.t('brand-name')}
          </span>
          <span style={{ 'font-size': '11px', color: sidebarMuted, 'font-weight': '600' }}>
            {i18n.t('adm-brand-subtitle')}
          </span>
        </div>
      </div>

      <nav style={{ 'flex-direction': 'column', gap: '3px', 'flex-grow': '1' }} aria-label="Backoffice">
        <For each={navItems}>
          {item => {
            const active = () => isActive(item, state.route())
            return (
              <button
                class={active() ? 'mp-admin-nav-btn-active' : 'mp-admin-nav-btn'}
                aria-current={active() ? 'page' : 'false'}
                onClick={() => run(() => state.navigate(item.route))}
              >
                <span style={{ color: active() ? sidebarAccent : sidebarMuted, 'flex-direction': 'row' }}>
                  <Icon name={item.icon} size={18} />
                </span>
                <span style={{ 'flex-grow': '1', 'min-width': '0' }}>{i18n.t(item.labelKey)}</span>
                <Show when={navCount(item, state) > 0}>
                  <span class="mp-admin-nav-count">{navCount(item, state)}</span>
                </Show>
              </button>
            )
          }}
        </For>
      </nav>

      <div class="mp-admin-profile">
        <div style={{ 'flex-direction': 'row', 'align-items': 'center', gap: '10px' }}>
          <Avatar name={props.staff.displayName} />
          <div style={{ 'flex-direction': 'column', gap: '1px', 'min-width': '0', 'flex-grow': '1' }}>
            <span style={{ 'font-size': '13px', 'font-weight': '700', color: 'white' }}>{props.staff.displayName}</span>
            <span
              style={{
                'font-size': '11px',
                color: sidebarMuted,
                overflow: 'hidden',
                'text-overflow': 'ellipsis',
                'white-space': 'nowrap',
              }}
            >
              {props.staff.email}
            </span>
          </div>
        </div>
        <div style={{ ...rowWrap, gap: '4px' }}>
          <For each={roles()}>
            {role => (
              <span
                style={{
                  padding: '2px 7px',
                  'border-radius': '6px',
                  'background-color': sidebarHover,
                  color: sidebarText,
                  'font-size': '10px',
                  'font-weight': '700',
                  'letter-spacing': '0.3px',
                }}
              >
                {role}
              </span>
            )}
          </For>
        </div>
        <div style={{ 'flex-direction': 'row', gap: '6px' }}>
          <Show when={props.onBackToStorefront}>
            {goBack => (
              <button class="mp-admin-side-btn" onClick={() => run(goBack())}>
                <Icon name="Store" size={15} />
                <span>{i18n.t('adm-back-to-storefront')}</span>
              </button>
            )}
          </Show>
          <button
            class="mp-admin-side-btn"
            style={{ 'flex-grow': '0' }}
            aria-label="Sign out"
            onClick={() => run(() => state.logout())}
          >
            <Icon name="LogOut" size={15} />
          </button>
        </div>
      </div>
    </div>
  )
}
