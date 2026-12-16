package mpbuilder.ui.storefront.assistant

import kyo.*
import mpbuilder.shared.{Currency, Language}
import mpbuilder.storefront.ShopperSession
import mpbuilder.ui.configurator.ConfiguratorController
import mpbuilder.ui.kit.components.ConfirmDialog
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.task.Loaders
import mpbuilder.ui.storefront.AppRoute

enum AssistantStatus derives CanEqual:
  case Idle, Thinking, Failed

/** State of the storefront assistant chat. The conversation lives only here, in memory: it is lost on reload and
  * cleared on sign-out.
  *
  * Event handlers ([[send]], [[retry]], [[clear]]) only set signals: the reply to an [[outgoing]] message is loaded in
  * the background by a `Loaders.latest` load, which a newer message or [[clear]] interrupts.
  */
final class AssistantController private (
    port: AssistantPort,
    session: Signal[ShopperSession],
    currency: Signal[Currency],
    i18n: AppI18n[Language],
    route: Signal[AppRoute],
    configurator: ConfiguratorController,
    /** Whether guests get a sign-in prompt instead of the chat. */
    val requiresSignIn: Boolean,
    /** Whether the chat window is open. */
    val open: SignalRef[Boolean],
    val transcript: SignalRef[List[AssistantMessage]],
    val status: SignalRef[AssistantStatus],
    /** The message being typed. */
    val input: SignalRef[String],
    /** The last message sent, with its context; its reply loads in the background. */
    private val outgoing: SignalRef[Option[AssistantController.Outgoing]],
    /** "Replace your configuration?" before a proposal overwrites an edited draft. */
    val confirm: ConfirmDialog.Handle
):
  import AssistantController.*

  def toggle: Unit < Sync = open.updateAndGet(!_).unit

  def close: Unit < Sync = open.set(false)

  /** Sends `text` as the shopper's next message. Ignored while a reply is on its way, for blank text, and for guests
    * when the assistant [[requiresSignIn]] (the panel shows them a sign-in prompt instead).
    */
  def send(text: String): Unit < Sync =
    val trimmed = text.trim.take(MaxMessageLength)
    for
      busy     <- status.get.map(_ == AssistantStatus.Thinking)
      signedIn <- session.current.map(_.isSignedIn)
      _        <-
        if busy || (requiresSignIn && !signedIn) || trimmed.isEmpty then Kyo.unit
        else
          for
            history <- transcript.get
            req     <- request(history, trimmed)
            _       <- transcript.set(history :+ AssistantMessage.shopper(trimmed))
            _       <- input.set("")
            _       <- dispatch(req)
          yield ()
    yield ()

  /** Sends the message whose reply failed again. */
  def retry: Unit < Sync =
    status.get.map {
      case AssistantStatus.Failed => outgoing.get.map(_.fold(Kyo.unit)(out => dispatch(out.request)))
      case _                      => Kyo.unit
    }

  /** Forgets the conversation (sign-out), interrupting a reply still on its way. */
  def clear: Unit < Async =
    for
      _ <- outgoing.set(None)
      _ <- transcript.set(Nil)
      _ <- status.set(AssistantStatus.Idle)
      _ <- input.set("")
      _ <- confirm.close
    yield ()

  private def dispatch(req: AssistantRequest): Unit < Sync =
    for
      seq <- outgoing.get.map(_.fold(1L)(_.seq + 1))
      _   <- status.set(AssistantStatus.Thinking)
      _   <- outgoing.set(Some(Outgoing(seq, req)))
    yield ()

  /** The message with its context: the shopper's session, currency and language, and on the builder page the
    * configuration on screen (so "make it 500" edits it).
    */
  private def request(history: List[AssistantMessage], text: String): AssistantRequest < Sync =
    for
      sess  <- session.current
      cur   <- currency.current
      lang  <- i18n.currentLanguage
      r     <- route.current
      draft <- r match
        case AppRoute.Builder(_, _) =>
          configurator.draft.get.map(d =>
            configurator.buildConfigureCmd(d).map(cmd => Some(AssistantDraft(cmd, d.speed)))
          )
        case _ => Kyo.lift(Option.empty[AssistantDraft])
    yield AssistantRequest(sess.token, history, text, draft, cur, lang)

  private def respond(out: Outgoing): Unit < Async =
    Abort.run[Throwable](port.send(out.request)).map {
      case Result.Success(reply) =>
        transcript.updateAndGet(_ :+ reply.message).unit.andThen(status.set(AssistantStatus.Idle))
      case other =>
        Log.warn(s"Assistant reply failed: $other").andThen(status.set(AssistantStatus.Failed))
    }

  private def startLoaders(loaders: Loaders)(using Frame): Unit < (Sync & Scope) =
    loaders.latest(outgoing) {
      case Some(out) => respond(out)
      case None      => Kyo.unit
    }
end AssistantController

object AssistantController:

  /** Longest message the chat sends (Phase 2 enforces a limit on the server too). */
  val MaxMessageLength: Int = 1000

  private final case class Outgoing(seq: Long, request: AssistantRequest)

  /** The chat over `config`'s port; its reply loads live as long as the enclosing `Scope` (the page). */
  def init(
      config: AssistantSetup,
      loaders: Loaders,
      session: Signal[ShopperSession],
      currency: Signal[Currency],
      i18n: AppI18n[Language],
      route: Signal[AppRoute],
      configurator: ConfiguratorController
  )(using Frame): AssistantController < (Sync & Scope) =
    for
      openRef     <- Signal.initRef(false)
      transcript  <- Signal.initRef(List.empty[AssistantMessage])
      statusRef   <- Signal.initRef[AssistantStatus](AssistantStatus.Idle)
      inputRef    <- Signal.initRef("")
      outgoingRef <- Signal.initRef(Option.empty[Outgoing])
      confirmH    <- ConfirmDialog.Handle.make
      ctrl = new AssistantController(
        config.port,
        session,
        currency,
        i18n,
        route,
        configurator,
        config.requiresSignIn,
        openRef,
        transcript,
        statusRef,
        inputRef,
        outgoingRef,
        confirmH
      )
      _ <- ctrl.startLoaders(loaders)
    yield ctrl
end AssistantController
