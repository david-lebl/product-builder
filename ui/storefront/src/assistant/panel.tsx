import { type ConfiguredComponent, InkConfiguration, ProductDimensions } from '@mpb/catalog-core'
import { type Language, LocalizedString } from '@mpb/shared'
import { ShopperSession } from '@mpb/storefront-api'
import { type AppI18n, ConfirmDialog, Icon, mutedText, Palette, rowSm, run, smallText, stackXs } from '@mpb/ui-kit'
import { foilColorLabel, formatDimension, formatMoney, speedLabel } from '@mpb/ui-shared'
import { For, type JSX, onMount, Show } from 'solid-js'
import type { AppRoute } from '../app-route.ts'
import type { StorefrontState } from '../storefront-state.ts'
import type { AssistantController } from './controller.ts'
import { AssistantMessage, type AssistantProposal, AssistantText } from './models.ts'

/** The pages that offer the assistant. */
const showsOn = (route: AppRoute): boolean => ['Catalog', 'ProductDetail', 'Builder'].includes(route._tag)

const argsIn = (args: Readonly<Record<string, LocalizedString>>, lang: Language): Record<string, string> =>
  Object.fromEntries(Object.entries(args).map(([k, v]) => [k, LocalizedString.text(v, lang)]))

/** `text` in `lang`, now (what a quick reply sends). */
export function textNow(i18n: AppI18n<Language>, text: AssistantText, lang: Language): string {
  switch (text._tag) {
    case 'Localized':
      return i18n.now(text.key, argsIn(text.args, lang))
    case 'Catalog':
      return LocalizedString.text(text.name, lang)
    case 'Literal':
      return text.text
  }
}

/** `text` in the UI's current language (tracked). */
function textOf(i18n: AppI18n<Language>, text: AssistantText): string {
  const lang = i18n.language()
  return text._tag === 'Localized' ? i18n.t(text.key, argsIn(text.args, lang)) : textNow(i18n, text, lang)
}

const welcome = AssistantMessage.assistant(
  AssistantText.Localized('assistant-welcome'),
  ['assistant-example-shiny', 'assistant-example-flyers', 'assistant-example-eco'].map(k => AssistantText.Localized(k)),
)

type PanelProps = { state: StorefrontState; chat: AssistantController }

/** The assistant chat: a floating launcher bubble that opens a chat window above it (a full-screen sheet on phones) on
 * the catalog, product and builder pages. The window is not modal: the page behind it stays usable. When the assistant
 * requires sign-in, guests get a sign-in prompt instead of the chat. A proposal card's "Apply to configurator" fills
 * the builder; adding to the basket stays the configurator's own button.
 */
export function AssistantPanel(props: PanelProps): JSX.Element {
  return (
    <>
      <Show when={showsOn(props.state.route())}>
        <Show when={props.chat.open()}>
          <ChatWindow {...props} />
        </Show>
        <Launcher {...props} />
      </Show>
      <ConfirmDialog handle={props.chat.confirm} />
    </>
  )
}

/** The bubble: labelled while the chat is closed, a round close button while it is open. */
function Launcher(props: PanelProps): JSX.Element {
  const t = (key: string) => props.state.i18n.t(key)
  return (
    <Show
      when={props.chat.open()}
      fallback={
        <button
          class="mp-assistant-launcher"
          aria-haspopup="dialog"
          aria-expanded="false"
          onClick={() => props.chat.toggle()}
        >
          <Icon name="Sparkles" size={20} />
          <span class="mp-assistant-launcher-label">{t('assistant-launcher')}</span>
        </button>
      }
    >
      <button
        class="mp-assistant-launcher mp-assistant-launcher-open"
        aria-expanded="true"
        aria-label={t('assistant-close')}
        onClick={() => props.chat.close()}
      >
        <Icon name="ChevronDown" size={22} />
      </button>
    </Show>
  )
}

function ChatWindow(props: PanelProps): JSX.Element {
  const t = (key: string) => props.state.i18n.t(key)
  const gated = () => props.chat.requiresSignIn && !ShopperSession.isSignedIn(props.state.session())
  return (
    <div class="mp-assistant-window" role="dialog" aria-label={t('assistant-title')}>
      <div class="mp-assistant-header">
        <div style={{ ...rowSm, 'min-width': '0' }}>
          <span class="mp-assistant-avatar">
            <Icon name="Sparkles" size={18} />
          </span>
          <div style={{ ...stackXs, 'min-width': '0' }}>
            <h2 class="mp-assistant-title">{t('assistant-title')}</h2>
            <span class="mp-assistant-badge">{t('assistant-badge')}</span>
          </div>
        </div>
        <button
          class="mp-icon-btn mp-icon-btn-sm mp-assistant-close"
          aria-label={t('assistant-close')}
          onClick={() => props.chat.close()}
        >
          <Icon name="Close" size={17} />
        </button>
      </div>
      <div class="mp-assistant-disclosure">{t('assistant-disclosure')}</div>
      <Show when={!gated()} fallback={<SignInGate state={props.state} />}>
        <Conversation {...props} />
      </Show>
    </div>
  )
}

function SignInGate(props: { state: StorefrontState }): JSX.Element {
  const t = (key: string) => props.state.i18n.t(key)
  return (
    <div class="mp-assistant-gate">
      <span class="mp-assistant-gate-icon">
        <Icon name="Lock" size={22} />
      </span>
      <h3 style={{ margin: '0', 'font-size': '17px', color: Palette.ink }}>{t('assistant-gate-title')}</h3>
      <p style={{ ...mutedText, margin: '0' }}>{t('assistant-gate-text')}</p>
      <button
        class="mp-btn mp-btn-primary mp-assistant-sign-in"
        onClick={() => props.state.authModalOpen.set(true)}
      >
        <Icon name="LogIn" size={16} />
        <span>{t('assistant-gate-sign-in')}</span>
      </button>
    </div>
  )
}

function Conversation(props: PanelProps): JSX.Element {
  const t = (key: string) => props.state.i18n.t(key)
  let input!: HTMLInputElement
  onMount(() => input.focus())
  return (
    <>
      {/* `column-reverse` keeps the newest message in view as the thread grows. */}
      <div class="mp-assistant-body">
        <Thread {...props} />
      </div>
      <div class="mp-assistant-footer">
        <form
          class="mp-assistant-compose"
          onSubmit={ev => {
            ev.preventDefault()
            props.chat.send(props.chat.input.peek())
          }}
        >
          <input
            ref={input}
            class="mp-input mp-assistant-input"
            placeholder={t('assistant-input-placeholder')}
            aria-label={t('assistant-input-placeholder')}
            value={props.chat.input()}
            onInput={ev => props.chat.input.set(ev.currentTarget.value)}
          />
          <button
            class="mp-btn mp-btn-primary mp-assistant-send"
            type="submit"
            aria-label={t('assistant-input-placeholder')}
            disabled={props.chat.status() === 'Thinking'}
          >
            <Icon name="ArrowRight" size={18} />
          </button>
        </form>
      </div>
    </>
  )
}

function Thread(props: PanelProps): JSX.Element {
  const t = (key: string) => props.state.i18n.t(key)
  const messages = () => [welcome, ...props.chat.transcript()]
  return (
    <div class="mp-assistant-thread">
      <For each={messages()}>
        {(m, i) => (
          <Message
            {...props}
            message={m}
            // Only the latest message offers its quick replies, and not while the next reply is on its way.
            chips={i() === messages().length - 1 && props.chat.status() === 'Idle' ? m.quickReplies : []}
          />
        )}
      </For>
      <Show when={props.chat.status() === 'Thinking'}>
        <div class="mp-assistant-msg mp-assistant-msg-bot mp-assistant-typing" aria-label="…">
          <span />
          <span />
          <span />
        </div>
      </Show>
      <Show when={props.chat.status() === 'Failed'}>
        <div class="mp-assistant-failed">
          <span>{t('assistant-failed')}</span>
          <button class="mp-btn mp-btn-secondary mp-btn-sm" onClick={() => props.chat.retry()}>
            {t('assistant-retry')}
          </button>
        </div>
      </Show>
    </div>
  )
}

function Message(
  props: PanelProps & { message: AssistantMessage; chips: AssistantMessage['quickReplies'] },
): JSX.Element {
  const i18n = () => props.state.i18n
  return (
    <Show
      when={props.message.role === 'Assistant'}
      fallback={
        <div class="mp-assistant-msg mp-assistant-msg-shopper">
          <span>{textOf(i18n(), props.message.text)}</span>
        </div>
      }
    >
      <div class="mp-assistant-msg mp-assistant-msg-bot">
        <span>
          <span>{textOf(i18n(), props.message.text)}</span>
        </span>
        <Show when={props.message.proposal}>
          {proposal => <ProposalCard state={props.state} proposal={proposal()} />}
        </Show>
      </div>
      <Show when={props.chips.length > 0}>
        <div class="mp-assistant-chips">
          <For each={props.chips}>
            {chip => (
              <button
                class="mp-assistant-chip"
                onClick={() => props.chat.send(textNow(i18n(), chip.label, i18n().language.peek()))}
              >
                <span>{textOf(i18n(), chip.label)}</span>
              </button>
            )}
          </For>
        </div>
      </Show>
    </Show>
  )
}

function specLines(c: ConfiguredComponent, lang: Language): string[] {
  const name = (s: LocalizedString) => LocalizedString.text(s, lang)
  return [
    name(c.material.name),
    ...(c.print ? [`${name(c.print.printingMethod.name)} · ${InkConfiguration.notation(c.print.ink)}`] : []),
    ...c.finishes.map(f =>
      f.params?._tag === 'FoilStamping'
        ? `${name(f.finish.name)}: ${foilColorLabel(f.params.color, lang)}`
        : name(f.finish.name),
    ),
  ]
}

/** The proposal as the engine configured and priced it. */
function ProposalCard(props: { state: StorefrontState; proposal: AssistantProposal }): JSX.Element {
  const i18n = props.state.i18n
  const lang = i18n.language
  const product = () => props.proposal.quote.configuration.product
  const quote = () => props.proposal.quote.pricing.effectiveQuote
  const size = () => {
    const d = product().specs.dimensions
    return d._tag === 'Circular' ? `⌀ ${d.diameter} mm` : formatDimension(ProductDimensions.finishedBoundingBox(d))
  }
  return (
    <div class="mp-assistant-proposal">
      <div class="mp-assistant-proposal-head">
        <span style={{ 'font-weight': '800', color: Palette.ink }}>
          {LocalizedString.text(product().categoryName, lang())}
        </span>
        <span style={smallText}>
          {i18n.t('assistant-card-size-quantity', { size: size(), count: String(product().specs.quantity) })}
        </span>
      </div>
      <ul class="mp-assistant-proposal-specs">
        <For each={product().components.flatMap(c => specLines(c, lang()))}>{line => <li>{line}</li>}</For>
      </ul>
      <div class="mp-assistant-proposal-price">
        <div style={stackXs}>
          <span class="mp-assistant-proposal-total">{formatMoney(quote().grossTotal, quote().currency, lang())}</span>
          <span style={smallText}>
            {i18n.t('assistant-card-excl-vat', { amount: formatMoney(quote().netTotal, quote().currency, lang()) })}
          </span>
        </div>
        <span class="mp-assistant-proposal-speed">{speedLabel(props.proposal.speed, lang())}</span>
      </div>
      <span style={smallText}>{i18n.t('assistant-card-source')}</span>
      <button
        class="mp-btn mp-btn-primary mp-assistant-apply"
        onClick={() => run(() => props.state.applyAssistantProposal(props.proposal))}
      >
        <Icon name="Wand" size={16} />
        <span>{i18n.t('assistant-card-apply')}</span>
      </button>
    </div>
  )
}
