import type { Currency, Language } from '@mpb/shared'
import { ShopperSession } from '@mpb/storefront-api'
import type { ConfiguratorController } from '@mpb/ui-configurator'
import { type AppI18n, ConfirmDialogHandle, type LoadContext, type Loaders, type Ref, ref } from '@mpb/ui-kit'
import type { AppRoute } from '../app-route.ts'
import {
  type AssistantDraft,
  AssistantMessage,
  type AssistantPort,
  type AssistantReply,
  type AssistantRequest,
  type AssistantSetup,
} from './models.ts'

export type AssistantStatus = 'Idle' | 'Thinking' | 'Failed'

/** A sent message with its context; `seq` makes a retry of the same request a new load. */
type Outgoing = { seq: number; request: AssistantRequest }

/** What the assistant reads of the storefront. */
export type AssistantContext = {
  session: Ref<ShopperSession>
  currency: Ref<Currency>
  i18n: AppI18n<Language>
  route: Ref<AppRoute>
  configurator: ConfiguratorController
}

/** State of the storefront assistant chat. The conversation lives only here, in memory: it is lost on reload and
 * cleared on sign-out.
 *
 * Event handlers (`send`, `retry`, `clear`) only set state: the reply to the outgoing message is loaded in the
 * background, which a newer message or `clear` interrupts.
 */
export class AssistantController {
  /** Longest message the chat sends (Phase 2 enforces a limit on the server too). */
  static readonly MaxMessageLength = 1000

  /** Whether guests get a sign-in prompt instead of the chat. */
  readonly requiresSignIn: boolean
  /** Whether the chat window is open. */
  readonly open = ref(false)
  readonly transcript = ref<readonly AssistantMessage[]>([])
  readonly status = ref<AssistantStatus>('Idle')
  /** The message being typed. */
  readonly input = ref('')
  /** "Replace your configuration?" before a proposal overwrites an edited draft. */
  readonly confirm = new ConfirmDialogHandle()

  readonly #port: AssistantPort
  readonly #context: AssistantContext
  readonly #outgoing = ref<Outgoing | undefined>(undefined)

  constructor(setup: AssistantSetup, loaders: Loaders, context: AssistantContext) {
    this.requiresSignIn = setup.requiresSignIn ?? false
    this.#port = setup.port
    this.#context = context
    loaders.latest(this.#outgoing, (out, ctx) => out && this.#respond(out.request, ctx))
  }

  toggle(): void {
    this.open.update(open => !open)
  }

  close(): void {
    this.open.set(false)
  }

  /** Sends `text` as the shopper's next message. Ignored while a reply is on its way, for blank text, and for guests
   * when the assistant requires sign-in (the panel shows them a sign-in prompt instead).
   */
  send(text: string): void {
    const trimmed = text.trim().slice(0, AssistantController.MaxMessageLength)
    const gated = this.requiresSignIn && !ShopperSession.isSignedIn(this.#context.session.peek())
    if (!trimmed || gated || this.status.peek() === 'Thinking') return
    const history = this.transcript.peek()
    const request = this.#request(history, trimmed)
    this.transcript.set([...history, AssistantMessage.shopper(trimmed)])
    this.input.set('')
    this.#dispatch(request)
  }

  /** Sends the message whose reply failed again. */
  retry(): void {
    const out = this.#outgoing.peek()
    if (this.status.peek() === 'Failed' && out) this.#dispatch(out.request)
  }

  /** Forgets the conversation (sign-out), interrupting a reply still on its way. */
  clear(): void {
    this.#outgoing.set(undefined)
    this.transcript.set([])
    this.status.set('Idle')
    this.input.set('')
    this.confirm.close()
  }

  #dispatch(request: AssistantRequest): void {
    this.status.set('Thinking')
    this.#outgoing.update(last => ({ seq: (last?.seq ?? 0) + 1, request }))
  }

  /** The message with its context; on the builder page also the configuration on screen (so "make it 500" edits it). */
  #request(transcript: readonly AssistantMessage[], text: string): AssistantRequest {
    const { session, currency, i18n, route } = this.#context
    return {
      session: ShopperSession.token(session.peek()),
      transcript,
      text,
      currentDraft: route.peek()._tag === 'Builder' ? this.#draftOnScreen() : undefined,
      currency: currency.peek(),
      lang: i18n.language.peek(),
    }
  }

  #draftOnScreen(): AssistantDraft {
    const { configurator } = this.#context
    const draft = configurator.draft.peek()
    return { cmd: configurator.buildConfigureCmd(draft), speed: draft.speed }
  }

  async #respond(request: AssistantRequest, ctx: LoadContext): Promise<void> {
    let reply: AssistantReply
    try {
      reply = await ctx.wait(this.#port.send(request))
    } catch (e) {
      if (!ctx.signal.aborted) console.warn('Assistant reply failed:', e)
      ctx.publish(() => this.status.set('Failed'))
      return
    }
    ctx.publish(() => {
      this.transcript.update(messages => [...messages, reply.message])
      this.status.set('Idle')
    })
  }
}
