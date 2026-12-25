import { LoginIdentifier, type OtpChallengeView, OtpCode } from '@mpb/identity-core'
import { EmailAddress, NonEmptyString, Result } from '@mpb/shared'
import { type SignedIn, StorefrontError } from '@mpb/storefront-api'
import {
  AlertBanner,
  Badge,
  Icon,
  labelStyle,
  Palette,
  ref,
  rowBetween,
  run,
  sectionTitle,
  smallText,
} from '@mpb/ui-kit'
import { batch, For, type JSX, Match, Show, Switch } from 'solid-js'
import { TextField } from './fields.tsx'
import type { StorefrontState } from './storefront-state.ts'

type AuthTab = 'Otp' | 'Password'
type IdKind = 'Email' | 'Ico' | 'Dic'

const DEMO_ACCOUNTS = [
  { label: 'Print Shop Pro', tier: 'Gold · Net-14', email: 'jan@printshoppro.cz' },
  { label: 'MegaCorp', tier: 'Platinum · Custom', email: 'petr@megacorp.cz' },
  { label: 'Graphic Design Co.', tier: 'Silver', email: 'marie@graphicdesign.cz' },
  { label: 'Local Print', tier: 'Standard', email: 'eva@localprint.cz' },
]
const DEMO_EMAIL = DEMO_ACCOUNTS[0]!.email
const DEMO_PASSWORD = 'demo1234'

const ID_KINDS: { kind: IdKind; label: string; sample: string }[] = [
  { kind: 'Email', label: 'auth-id-email', sample: DEMO_EMAIL },
  { kind: 'Ico', label: 'auth-id-ico', sample: '12345601' },
  { kind: 'Dic', label: 'auth-id-dic', sample: 'CZ12345601' },
]

const identifierOf = (kind: IdKind, raw: string): Result<LoginIdentifier, string> => {
  switch (kind) {
    case 'Email':
      return Result.map(EmailAddress.of(raw), LoginIdentifier.Email)
    case 'Ico':
      return Result.map(NonEmptyString.of(raw), LoginIdentifier.CompanyRegNo)
    case 'Dic':
      return Result.map(NonEmptyString.of(raw), LoginIdentifier.VatId)
  }
}

/** The sign-in form's state; outlives the dialog, so closing it keeps what was typed. */
class AuthForm {
  readonly tab = ref<AuthTab>('Otp')
  readonly idKind = ref<IdKind>('Email')
  readonly identifier = ref(DEMO_EMAIL)
  readonly otpCode = ref('')
  readonly challenge = ref<OtpChallengeView | undefined>(undefined)
  readonly demoOtp = ref<OtpCode | undefined>(undefined)
  readonly email = ref(DEMO_EMAIL)
  readonly password = ref(DEMO_PASSWORD)
  readonly error = ref<string | undefined>(undefined)
  readonly busy = ref(false)
  readonly #state: StorefrontState

  constructor(state: StorefrontState) {
    this.#state = state
  }

  close = (): void =>
    batch(() => {
      this.error.set(undefined)
      this.forgetChallenge()
      this.otpCode.set('')
      this.#state.authModalOpen.set(false)
    })

  forgetChallenge = (): void =>
    batch(() => {
      this.challenge.set(undefined)
      this.demoOtp.set(undefined)
      this.error.set(undefined)
    })

  openTab(tab: AuthTab): void {
    batch(() => {
      this.tab.set(tab)
      this.error.set(undefined)
    })
  }

  useDemoAccount(email: string): void {
    batch(() => {
      this.email.set(email)
      this.password.set(DEMO_PASSWORD)
      this.idKind.set('Email')
      this.identifier.set(email)
      this.challenge.set(undefined)
      this.error.set(undefined)
    })
  }

  requestOtp = (): Promise<void> =>
    this.#attempt(async () => {
      const { client, i18n, demoOtpCode } = this.#state
      const identifier = identifierOf(this.idKind.peek(), this.identifier.peek().trim())
      if (!identifier.ok) return identifier.error
      const challenge = await client.requestCustomerOtp(identifier.value, i18n.language.peek())
      if (!challenge.ok) return StorefrontError.message(challenge.error)
      this.challenge.set(challenge.value)
      this.demoOtp.set(await demoOtpCode(challenge.value.challengeId))
      return undefined
    })

  verifyOtp = (): Promise<void> =>
    this.#attempt(async () => {
      const challenge = this.challenge.peek()
      if (!challenge) return 'No active OTP challenge'
      const code = OtpCode.of(this.otpCode.peek().trim())
      if (!code.ok) return code.error
      const { client } = this.#state
      const signedIn = await client.verifyOtp(this.#state.sessionToken(), challenge.challengeId, code.value)
      if (signedIn.ok) {
        batch(() => {
          this.forgetChallenge()
          this.otpCode.set('')
        })
      }
      return this.#complete(signedIn)
    })

  loginPassword = (): Promise<void> =>
    this.#attempt(async () => {
      const email = EmailAddress.of(this.email.peek().trim())
      if (!email.ok) return email.error
      const password = NonEmptyString.of(this.password.peek())
      if (!password.ok) return password.error
      return this.#complete(
        await this.#state.client.loginWithPassword(this.#state.sessionToken(), email.value, password.value),
      )
    })

  async #complete(signedIn: Result<SignedIn, StorefrontError>): Promise<string | undefined> {
    if (!signedIn.ok) return StorefrontError.message(signedIn.error)
    await this.#state.completeAuth(signedIn.value)
    return undefined
  }

  /** Runs one request with the buttons disabled; `step` returns what went wrong, if anything. */
  async #attempt(step: () => Promise<string | undefined>): Promise<void> {
    batch(() => {
      this.error.set(undefined)
      this.busy.set(true)
    })
    try {
      this.error.set(await step())
    } finally {
      this.busy.set(false)
    }
  }
}

/** Authentication dialog: passwordless one-time code (e-mail / IČO / DIČ + demo inbox) and password login. */
export function AuthModal(props: { state: StorefrontState }): JSX.Element {
  const form = new AuthForm(props.state)
  return (
    <Show when={props.state.authModalOpen()}>
      <AuthDialog state={props.state} form={form} />
    </Show>
  )
}

type FormProps = { state: StorefrontState; form: AuthForm }

const column = (gap: string): JSX.CSSProperties => ({ 'flex-direction': 'column', gap })

function AuthDialog(props: FormProps): JSX.Element {
  const { form } = props
  const t = (key: string) => props.state.i18n.t(key)
  const tab = (id: AuthTab, label: string) => (
    <button
      class={form.tab() === id ? 'mp-pill-active' : 'mp-pill'}
      style={{ 'flex-grow': '1', 'justify-content': 'center' }}
      onClick={() => form.openTab(id)}
    >
      {t(label)}
    </button>
  )
  return (
    <div class="mp-modal-backdrop">
      <div class="mp-modal">
        <div style={rowBetween}>
          <div style={column('2px')}>
            <h2 style={{ ...sectionTitle, margin: '0' }}>{t('auth-title')}</h2>
            <p style={{ ...smallText, margin: '0' }}>{t('auth-subtitle')}</p>
          </div>
          <button class="mp-icon-btn mp-icon-btn-sm" aria-label="Close" onClick={form.close}>
            <Icon name="Close" size={16} />
          </button>
        </div>
        <div style={column('16px')}>
          <div style={{ 'flex-direction': 'row', gap: '8px' }}>
            {tab('Otp', 'auth-tab-otp')}
            {tab('Password', 'auth-tab-password')}
          </div>
          <Show when={form.error()}>
            {message => <AlertBanner tone="Rose" title={<span>Error</span>} lines={[message()]} />}
          </Show>
          <Switch>
            <Match when={form.tab() === 'Password'}>
              <PasswordForm {...props} />
            </Match>
            <Match when={form.challenge()}>
              {challenge => <OtpCodeForm {...props} destination={challenge().maskedDestination} />}
            </Match>
            <Match when={true}>
              <OtpRequestForm {...props} />
            </Match>
          </Switch>
          <DemoAccounts {...props} />
        </div>
      </div>
    </div>
  )
}

function OtpRequestForm(props: FormProps): JSX.Element {
  const { form } = props
  const t = (key: string) => props.state.i18n.t(key)
  return (
    <div style={column('12px')}>
      <div style={column('6px')}>
        <label style={labelStyle}>{t('auth-id-type')}</label>
        <div style={{ 'flex-direction': 'row', 'flex-wrap': 'wrap', gap: '6px' }}>
          <For each={ID_KINDS}>
            {({ kind, label, sample }) => (
              <button
                class={form.idKind() === kind ? 'mp-pill-active' : 'mp-pill'}
                onClick={() => {
                  form.idKind.set(kind)
                  form.identifier.set(sample)
                }}
              >
                {t(label)}
              </button>
            )}
          </For>
        </div>
      </div>
      <div class="mp-field">
        <input
          class="mp-input"
          value={form.identifier()}
          onInput={ev => form.identifier.set(ev.currentTarget.value)}
          placeholder={ID_KINDS.map(k => k.sample).join(' / ')}
        />
      </div>
      <button class="mp-btn mp-btn-primary mp-btn-lg" disabled={form.busy()} onClick={() => run(form.requestOtp)}>
        {t('auth-send-otp')}
      </button>
    </div>
  )
}

function OtpCodeForm(props: FormProps & { destination: string }): JSX.Element {
  const { form } = props
  const t = (key: string, args?: Record<string, string>) => props.state.i18n.t(key, args)
  return (
    <div style={column('12px')}>
      <div
        style={{
          padding: '12px',
          'border-radius': '10px',
          'background-color': Palette.brandSoft,
          color: Palette.brandDark,
          'font-size': '13px',
        }}
      >
        {t('auth-otp-sent', { dest: props.destination })}
      </div>
      <Show when={form.demoOtp()}>
        {code => (
          <div
            style={{
              'flex-direction': 'row',
              'justify-content': 'space-between',
              'align-items': 'center',
              gap: '10px',
              padding: '10px 12px',
              'border-radius': '10px',
              'background-color': Palette.emeraldSoft,
              border: `1px solid ${Palette.emeraldBorder}`,
            }}
          >
            <div style={column('2px')}>
              <span style={{ 'font-size': '11px', 'font-weight': '700', color: Palette.emeraldInk }}>
                {t('auth-otp-demo-title')}
              </span>
              <span style={{ 'font-size': '14px', 'font-weight': '800', color: Palette.ink }}>
                {t('auth-otp-demo-hint', { code: code() })}
              </span>
            </div>
            <button class="mp-btn mp-btn-secondary mp-btn-sm" onClick={() => form.otpCode.set(code())}>
              {t('auth-otp-demo-fill')}
            </button>
          </div>
        )}
      </Show>
      <TextField label={t('auth-otp-code')} value={form.otpCode} placeholder="123456" />
      <div style={{ 'flex-direction': 'row', gap: '8px' }}>
        <button class="mp-btn mp-btn-secondary" onClick={form.forgetChallenge}>
          {t('auth-otp-back')}
        </button>
        <button
          class="mp-btn mp-btn-primary"
          style={{ 'flex-grow': '1' }}
          disabled={form.busy()}
          onClick={() => run(form.verifyOtp)}
        >
          {t('auth-otp-verify')}
        </button>
      </div>
    </div>
  )
}

function PasswordForm(props: FormProps): JSX.Element {
  const { form } = props
  const t = (key: string) => props.state.i18n.t(key)
  return (
    <div style={column('12px')}>
      <TextField type="email" label={t('auth-email-label')} value={form.email} placeholder={DEMO_EMAIL} />
      <TextField type="password" label={t('auth-password-label')} value={form.password} placeholder="••••••••" />
      <button class="mp-btn mp-btn-primary mp-btn-lg" disabled={form.busy()} onClick={() => run(form.loginPassword)}>
        {t('auth-submit-password')}
      </button>
    </div>
  )
}

function DemoAccounts(props: FormProps): JSX.Element {
  return (
    <div style={{ ...column('8px'), padding: '12px 0 0 0', 'border-top': `1px solid ${Palette.edge}` }}>
      <span style={{ ...smallText, 'font-weight': '700' }}>{props.state.i18n.t('auth-demo-accounts')}</span>
      <div class="mp-option-grid">
        <For each={DEMO_ACCOUNTS}>
          {account => (
            <button
              class="mp-option-card"
              style={{ padding: '8px 10px', 'flex-basis': '200px' }}
              onClick={() => props.form.useDemoAccount(account.email)}
            >
              <div style={rowBetween}>
                <span style={{ 'font-weight': '700', 'font-size': '12px', color: Palette.ink }}>{account.label}</span>
                <Badge tone="Brand">{account.tier}</Badge>
              </div>
              <span style={smallText}>{account.email}</span>
            </button>
          )}
        </For>
      </div>
    </div>
  )
}
