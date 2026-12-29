package mpbuilder.ui.storefront.assistant

import com.raquo.laminar.api.L.Signal
import zio.*
import mpbuilder.shared.{Currency, Language}
import mpbuilder.storefront.ShopperSession
import mpbuilder.ui.configurator.ConfiguratorController
import mpbuilder.ui.kit.components.ConfirmDialog
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.task.Loaders
import mpbuilder.ui.storefront.AppRoute

enum AssistantStatus derives CanEqual:
  case Idle, Thinking, Failed

/** State of the storefront assistant chat. The conversation lives only here, in memory: it is lost on reload and
  * cleared on sign-out.
  *
  * Event handlers ([[send]], [[retry]], [[clear]]) only set state: the reply to an [[outgoing]] message is loaded in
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
    val open: VarRef[Boolean],
    val transcript: VarRef[List[AssistantMessage]],
    val status: VarRef[AssistantStatus],
    /** The message being typed. */
    val input: VarRef[String],
    /** The last message sent, with its context; its reply loads in the background. */
    private val outgoing: VarRef[Option[AssistantController.Outgoing]],
    /** "Replace your configuration?" before a proposal overwrites an edited draft. */
    val confirm: ConfirmDialog.Handle
):
  import AssistantController.*

  def toggle: UIO[Unit] = open.update(!_)

  def close: UIO[Unit] = open.set(false)

  /** Sends `text` as the shopper's next message. Ignored while a reply is on its way, for blank text, and for guests
    * when the assistant [[requiresSignIn]] (the panel shows them a sign-in prompt instead).
    */
  def send(text: String): UIO[Unit] =
    val trimmed = text.trim.take(MaxMessageLength)
    for
      busy     <- status.get.map(_ == AssistantStatus.Thinking)
      signedIn <- session.current.map(_.isSignedIn)
      _        <- (
        for
          history <- transcript.get
          req     <- request(history, trimmed)
          _       <- transcript.set(history :+ AssistantMessage.shopper(trimmed))
          _       <- input.set("")
          _       <- dispatch(req)
        yield ()
      ).unless(busy || (requiresSignIn && !signedIn) || trimmed.isEmpty)
    yield ()

  /** Sends the message whose reply failed again. */
  def retry: UIO[Unit] =
    status.get.flatMap {
      case AssistantStatus.Failed => outgoing.get.flatMap(ZIO.foreachDiscard(_)(out => dispatch(out.request)))
      case _                      => ZIO.unit
    }

  /** Forgets the conversation ("Clear chat", sign-out), interrupting a reply still on its way. */
  def clear: UIO[Unit] =
    for
      _ <- outgoing.set(None)
      _ <- transcript.set(Nil)
      _ <- status.set(AssistantStatus.Idle)
      _ <- input.set("")
      _ <- confirm.close
    yield ()

  private def dispatch(req: AssistantRequest): UIO[Unit] =
    for
      seq <- outgoing.get.map(_.fold(1L)(_.seq + 1))
      _   <- status.set(AssistantStatus.Thinking)
      _   <- outgoing.set(Some(Outgoing(seq, req)))
    yield ()

  /** The message with its context: the shopper's session, currency and language, and on the builder page the
    * configuration on screen (so "make it 500" edits it).
    */
  private def request(history: List[AssistantMessage], text: String): UIO[AssistantRequest] =
    for
      sess  <- session.current
      cur   <- currency.current
      lang  <- i18n.currentLanguage
      r     <- route.current
      draft <- r match
        case AppRoute.Builder(_, _) =>
          configurator.draft.get.flatMap(d =>
            configurator.buildConfigureCmd(d).map(cmd => Some(AssistantDraft(cmd, d.speed)))
          )
        case _ => ZIO.none
    yield AssistantRequest(sess.token, history, text, draft, cur, lang)

  private def respond(out: Outgoing): UIO[Unit] =
    port.send(out.request).exit.flatMap {
      case Exit.Success(reply) =>
        transcript.update(_ :+ reply.message) *> status.set(AssistantStatus.Idle)
      case Exit.Failure(cause) if cause.isInterruptedOnly => ZIO.unit
      case Exit.Failure(cause)                            =>
        ZIO.logWarningCause("Assistant reply failed", cause) *> status.set(AssistantStatus.Failed)
    }

  private def startLoaders(loaders: Loaders): URIO[Scope, Unit] =
    loaders.latest(outgoing.signal) {
      case Some(out) => respond(out)
      case None      => ZIO.unit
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
  ): URIO[Scope, AssistantController] =
    for
      openRef     <- VarRef.make(false)
      transcript  <- VarRef.make(List.empty[AssistantMessage])
      statusRef   <- VarRef.make[AssistantStatus](AssistantStatus.Idle)
      inputRef    <- VarRef.make("")
      outgoingRef <- VarRef.make(Option.empty[Outgoing])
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
