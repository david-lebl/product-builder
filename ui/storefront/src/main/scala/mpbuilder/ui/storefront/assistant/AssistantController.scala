package mpbuilder.ui.storefront.assistant

import cats.effect.{IO, Resource}
import cats.syntax.all.*
import com.raquo.laminar.api.L.Signal
import mpbuilder.shared.{Currency, Language}
import mpbuilder.storefront.ShopperSession
import mpbuilder.ui.configurator.ConfiguratorController
import mpbuilder.ui.kit.components.ConfirmDialog
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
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
    val open: Ref[Boolean],
    val transcript: Ref[List[AssistantMessage]],
    val status: Ref[AssistantStatus],
    /** The message being typed. */
    val input: Ref[String],
    /** The last message sent, with its context; its reply loads in the background. */
    private val outgoing: Ref[Option[AssistantController.Outgoing]],
    /** "Replace your configuration?" before a proposal overwrites an edited draft. */
    val confirm: ConfirmDialog.Handle
):
  import AssistantController.*

  def toggle: IO[Unit] = open.update(!_)

  def close: IO[Unit] = open.set(false)

  /** Sends `text` as the shopper's next message. Ignored while a reply is on its way, for blank text, and for guests
    * when the assistant [[requiresSignIn]] (the panel shows them a sign-in prompt instead).
    */
  def send(text: String): IO[Unit] =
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
      ).unlessA(busy || (requiresSignIn && !signedIn) || trimmed.isEmpty)
    yield ()

  /** Sends the message whose reply failed again. */
  def retry: IO[Unit] =
    status.get.flatMap {
      case AssistantStatus.Failed => outgoing.get.flatMap(_.traverse_(out => dispatch(out.request)))
      case _                      => IO.unit
    }

  /** Forgets the conversation (sign-out), interrupting a reply still on its way. */
  def clear: IO[Unit] =
    for
      _ <- outgoing.set(None)
      _ <- transcript.set(Nil)
      _ <- status.set(AssistantStatus.Idle)
      _ <- input.set("")
      _ <- confirm.close
    yield ()

  private def dispatch(req: AssistantRequest): IO[Unit] =
    for
      seq <- outgoing.get.map(_.fold(1L)(_.seq + 1))
      _   <- status.set(AssistantStatus.Thinking)
      _   <- outgoing.set(Some(Outgoing(seq, req)))
    yield ()

  /** The message with its context: the shopper's session, currency and language, and on the builder page the
    * configuration on screen (so "make it 500" edits it).
    */
  private def request(history: List[AssistantMessage], text: String): IO[AssistantRequest] =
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
        case _ => IO.none
    yield AssistantRequest(sess.token, history, text, draft, cur, lang)

  private def respond(out: Outgoing): IO[Unit] =
    port.send(out.request).attempt.flatMap {
      case Right(reply) =>
        transcript.update(_ :+ reply.message) *> status.set(AssistantStatus.Idle)
      case Left(err) =>
        IO(System.err.println(s"Assistant reply failed: $err")) *> status.set(AssistantStatus.Failed)
    }

  private def startLoaders(loaders: Loaders): Resource[IO, Unit] =
    loaders.latest(outgoing) {
      case Some(out) => respond(out)
      case None      => IO.unit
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
  ): Resource[IO, AssistantController] =
    for
      confirmH <- Resource.eval(ConfirmDialog.Handle.make)
      ctrl = new AssistantController(
        config.port,
        session,
        currency,
        i18n,
        route,
        configurator,
        config.requiresSignIn,
        Ref.make(false),
        Ref.make(List.empty[AssistantMessage]),
        Ref.make[AssistantStatus](AssistantStatus.Idle),
        Ref.make(""),
        Ref.make(Option.empty[Outgoing]),
        confirmH
      )
      _ <- ctrl.startLoaders(loaders)
    yield ctrl
end AssistantController
