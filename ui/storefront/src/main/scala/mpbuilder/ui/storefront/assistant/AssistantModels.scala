package mpbuilder.ui.storefront.assistant

import cats.effect.IO
import mpbuilder.catalog.ConfigureProductCmd
import mpbuilder.identity.SessionToken
import mpbuilder.shared.{Currency, Language, LocalizedString, ManufacturingSpeed}
import mpbuilder.storefront.ProductBuilderQuoteResult

/** Text in the assistant chat, rendered in the UI's current language. A scripted reply is a Fluent key of the
  * storefront bundle (EN/CS complete) whose arguments are catalog names or numbers; a catalog entry's name is shown as
  * the catalog spells it; what the shopper typed, and from Phase 2 what the model wrote, is literal.
  */
enum AssistantText derives CanEqual:
  case Localized(key: String, args: Map[String, LocalizedString] = Map.empty)
  case Catalog(name: LocalizedString)
  case Literal(text: String)

enum AssistantRole derives CanEqual:
  case Shopper, Assistant

/** A quick-reply chip. Clicking it sends its label, as the shopper would have typed it. */
final case class QuickReply(label: AssistantText) derives CanEqual

/** A configuration the assistant validated and priced through the storefront facade. `quote` is the engine's result,
  * never a number the assistant made up; the card renders from it.
  */
final case class AssistantProposal(
    cmd: ConfigureProductCmd,
    speed: ManufacturingSpeed,
    quote: ProductBuilderQuoteResult
)

/** One chat message. Only the UI holds the conversation (in memory); the port is stateless. */
final case class AssistantMessage(
    role: AssistantRole,
    text: AssistantText,
    quickReplies: List[QuickReply] = Nil,
    proposal: Option[AssistantProposal] = None
)

object AssistantMessage:
  def shopper(text: String): AssistantMessage = AssistantMessage(AssistantRole.Shopper, AssistantText.Literal(text))

/** The configurator's current configuration, sent with every message on the builder page so the assistant can edit it
  * ("make it 500").
  */
final case class AssistantDraft(cmd: ConfigureProductCmd, speed: ManufacturingSpeed)

/** One shopper message and its context.
  *
  * @param transcript
  *   the conversation before `text`
  * @param session
  *   the shopper's session: proposals are validated and priced in it (B2B agreements apply)
  */
final case class AssistantRequest(
    session: SessionToken,
    transcript: List[AssistantMessage],
    text: String,
    currentDraft: Option[AssistantDraft],
    currency: Currency,
    lang: Language
)

/** The assistant's answer to one shopper message. */
final case class AssistantReply(message: AssistantMessage)

/** What the storefront chat talks to. Stateless: the UI holds the transcript. Phase 1 has only the in-browser
  * [[ScriptedAssistant]]; Phase 2 replaces this port with `StorefrontFacade.sendAssistantMessage` (see
  * `docs/features/storefront-ai-assistant.md` §11.2).
  */
trait AssistantPort:
  def send(request: AssistantRequest): IO[AssistantReply]

/** An assistant for the storefront page: who answers, and whether only signed-in customers may chat.
  *
  * @param requiresSignIn
  *   `true` shows guests a sign-in prompt instead of the chat (to limit model spend once a real model answers); the
  *   static demo leaves it `false`, so anyone can try the scripted assistant.
  */
final case class AssistantSetup(port: AssistantPort, requiresSignIn: Boolean = false)
