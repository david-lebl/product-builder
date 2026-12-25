import {
  AlertBanner,
  Avatar,
  Badge,
  type BadgeTone,
  dividerStyle,
  Icon,
  LanguageSwitch,
  labelStyle,
  mutedText,
  Palette,
  ref,
  rowBetween,
  rowSm,
  run,
  smallText,
  stackSm,
  ThemeToggle,
} from '@mpb/ui-kit'
import { Languages } from '@mpb/ui-shared'
import { For, type JSX, Show } from 'solid-js'
import type { BackofficeState } from '../state/index.ts'
import { inlineCopy } from './view-helpers.tsx'

const demoPassword = 'staff1234'
const demoStaff: readonly { label: string; email: string; roles: string[]; roleKey: string; tone: BadgeTone }[] = [
  {
    label: 'Admin Operator',
    email: 'admin@printshop.cz',
    roles: ['Admin', 'Manager', 'Operator'],
    roleKey: 'adm-login-role-admin',
    tone: 'Brand',
  },
  {
    label: 'Operations Manager',
    email: 'manager@printshop.cz',
    roles: ['Manager', 'Operator'],
    roleKey: 'adm-login-role-manager',
    tone: 'Emerald',
  },
  {
    label: 'Prepress Specialist',
    email: 'prepress@printshop.cz',
    roles: ['Prepress'],
    roleKey: 'adm-login-role-prepress',
    tone: 'Amber',
  },
]

/** Staff login screen with quick-fill cards of the demo staff (Admin, Manager and Prepress roles). */
export function AdminLoginView(props: {
  state: BackofficeState
  onBackToStorefront?: (() => unknown) | undefined
}): JSX.Element {
  const { i18n } = props.state
  const tr = inlineCopy(i18n)
  const email = ref('admin@printshop.cz')
  const password = ref(demoPassword)
  const error = ref<string | undefined>(undefined)

  const submit = async () => {
    error.set(undefined)
    const res = await props.state.login(email.peek(), password.peek())
    if (!res.ok) error.set(res.error)
  }
  const submitOnEnter = (ev: KeyboardEvent) => {
    if (ev.key === 'Enter' && !props.state.busy.peek()) run(submit)
  }

  return (
    <div class="mp-admin-login-shell">
      <div
        style={{
          'flex-direction': 'row',
          width: '500px',
          'max-width': '100%',
          'justify-content': 'space-between',
          'align-items': 'center',
          margin: '0 0 14px 0',
        }}
      >
        <Show when={props.onBackToStorefront} fallback={<div />}>
          <button class="mp-btn mp-btn-secondary mp-btn-sm" onClick={() => run(() => props.onBackToStorefront?.())}>
            <Icon name="ArrowLeft" size={15} />
            <span>{i18n.t('adm-back-to-storefront')}</span>
          </button>
        </Show>
        <div style={rowSm}>
          <LanguageSwitch
            i18n={i18n}
            options={Languages.switchOptions}
            onSelect={language => props.state.setLanguage(language)}
          />
          <ThemeToggle theme={props.state.theme} i18n={i18n} outlined />
        </div>
      </div>

      <div class="mp-admin-login-card">
        <div style={{ 'flex-direction': 'row', 'align-items': 'center', gap: '14px' }}>
          <div class="mp-logo-mark" style={{ width: '46px', height: '46px', 'border-radius': '14px' }}>
            <Icon name="Printer" size={24} />
          </div>
          <div style={{ 'flex-direction': 'column', gap: '2px' }}>
            <h1
              style={{
                margin: '0',
                'font-size': '21px',
                'font-weight': '800',
                'letter-spacing': '-0.3px',
                color: Palette.ink,
              }}
            >
              {i18n.t('adm-login-title')}
            </h1>
            <span style={smallText}>{i18n.t('brand-name')}</span>
          </div>
        </div>

        <p style={{ ...mutedText, margin: '0' }}>{i18n.t('adm-login-subtitle')}</p>

        <Show when={error()}>
          {message => (
            <AlertBanner
              tone="Rose"
              title={<span>{tr('Sign-in failed', 'Přihlášení se nezdařilo')}</span>}
              lines={[message()]}
            />
          )}
        </Show>

        <div style={stackSm}>
          <div class="mp-field">
            <label style={labelStyle}>{i18n.t('adm-login-email')}</label>
            <input
              type="email"
              class="mp-input"
              value={email()}
              onInput={ev => email.set(ev.currentTarget.value)}
              onKeyDown={submitOnEnter}
            />
          </div>
          <div class="mp-field">
            <label style={labelStyle}>{i18n.t('adm-login-password')}</label>
            <input
              type="password"
              class="mp-input"
              value={password()}
              onInput={ev => password.set(ev.currentTarget.value)}
              onKeyDown={submitOnEnter}
            />
          </div>
        </div>

        <button class="mp-btn mp-btn-primary mp-btn-lg" disabled={props.state.busy()} onClick={() => run(submit)}>
          <Show when={!props.state.busy()} fallback={<span>{i18n.t('adm-login-signing-in')}</span>}>
            <Icon name="Lock" size={16} />
            <span>{i18n.t('adm-login-submit')}</span>
          </Show>
        </button>

        <hr style={dividerStyle} />

        <div style={stackSm}>
          <div style={{ 'font-size': '13px', 'font-weight': '700', color: Palette.ink }}>
            {i18n.t('adm-login-demo-title')}
          </div>
          <div style={smallText}>{i18n.t('adm-login-demo-hint')}</div>
          <div style={stackSm}>
            <For each={demoStaff}>
              {staff => (
                <button
                  class="mp-option-card"
                  style={{ 'flex-basis': 'auto', width: '100%', padding: '10px 12px' }}
                  onClick={() => {
                    email.set(staff.email)
                    password.set(demoPassword)
                    error.set(undefined)
                  }}
                >
                  <div style={{ 'flex-direction': 'row', 'align-items': 'flex-start', gap: '12px', width: '100%' }}>
                    <Avatar name={staff.label} />
                    <div style={{ 'flex-direction': 'column', gap: '3px', 'flex-grow': '1', 'min-width': '0' }}>
                      <div style={{ ...rowBetween, width: '100%', 'flex-wrap': 'wrap', gap: '6px' }}>
                        <span style={{ 'font-weight': '700', 'font-size': '13px', color: Palette.ink }}>
                          {staff.label}
                        </span>
                        <div style={{ 'flex-direction': 'row', gap: '4px', 'flex-wrap': 'wrap' }}>
                          <For each={staff.roles}>{role => <Badge tone={staff.tone}>{role}</Badge>}</For>
                        </div>
                      </div>
                      <span style={smallText}>{staff.email}</span>
                      <span style={{ 'font-size': '12px', color: Palette.inkSecondary }}>{i18n.t(staff.roleKey)}</span>
                    </div>
                  </div>
                </button>
              )}
            </For>
          </div>
        </div>
      </div>
    </div>
  )
}
