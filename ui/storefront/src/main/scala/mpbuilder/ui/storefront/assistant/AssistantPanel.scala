package mpbuilder.ui.storefront.assistant

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.catalog.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Icons
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.dsl.{combineLatest, mapDistinct}
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.storefront.{AppRoute, StorefrontState}

/** The assistant chat: a floating launcher bubble that opens a chat window above it (a full-screen sheet on phones) on
  * the catalog, product and builder pages. The window is not modal: the page behind it stays usable. When the assistant
  * requires sign-in, guests get a sign-in prompt instead of the chat. A proposal card's "Apply to configurator" fills the builder; adding to the basket stays the
  * configurator's own button.
  */
object AssistantPanel:

  /** The pages that offer the assistant. */
  def showsOn(route: AppRoute): Boolean = route match
    case AppRoute.Catalog | AppRoute.ProductDetail(_) | AppRoute.Builder(_, _) => true
    case _                                                                     => false

  def render(state: StorefrontState, chat: AssistantController): Node =
    div(
      display.contents,
      child <-- state.route.map(showsOn).combineLatest(chat.open.signal).distinct.map { case (shown, open) =>
        if !shown then emptyNode
        else div(display.contents, if open then window(state, chat) else emptyNode, launcher(state, chat, open))
      },
      chat.confirm.render(using state.i18n)
    )

  /** The bubble: labelled while the chat is closed, a round close button while it is open. */
  private def launcher(state: StorefrontState, chat: AssistantController, open: Boolean): Node =
    if open then
      button(
        cls                   := "mp-assistant-launcher mp-assistant-launcher-open",
        attr("aria-expanded") := "true",
        aria.label <-- state.i18n.t("assistant-close"),
        onClick.run(chat.close),
        Icons(Icon.ChevronDown, 22)
      )
    else
      button(
        cls                   := "mp-assistant-launcher",
        attr("aria-haspopup") := "dialog",
        attr("aria-expanded") := "false",
        onClick.run(chat.toggle),
        Icons(Icon.Sparkles, 20),
        span(cls := "mp-assistant-launcher-label", child.text <-- state.i18n.t("assistant-launcher"))
      )

  private def window(state: StorefrontState, chat: AssistantController): Node =
    div(
      cls  := "mp-assistant-window",
      role := "dialog",
      aria.label <-- state.i18n.t("assistant-title"),
      div(
        cls := "mp-assistant-header",
        div(
          rowSm,
          minWidth := "0",
          span(cls := "mp-assistant-avatar", Icons(Icon.Sparkles, 18)),
          div(
            stackXs,
            minWidth := "0",
            h2(cls   := "mp-assistant-title", child.text <-- state.i18n.t("assistant-title")),
            span(cls := "mp-assistant-badge", child.text <-- state.i18n.t("assistant-badge"))
          )
        ),
        button(
          cls := "mp-icon-btn mp-icon-btn-sm mp-assistant-close",
          aria.label <-- state.i18n.t("assistant-close"),
          onClick.run(chat.close),
          Icons(Icon.Close, 17)
        )
      ),
      div(cls := "mp-assistant-disclosure", child.text <-- state.i18n.t("assistant-disclosure")),
      if !chat.requiresSignIn then conversation(state, chat)
      else
        child <-- state.session.map(_.isSignedIn).distinct.map { signedIn =>
          if signedIn then conversation(state, chat) else signInGate(state)
        }
    )

  private def signInGate(state: StorefrontState): Node =
    div(
      cls := "mp-assistant-gate",
      span(cls  := "mp-assistant-gate-icon", Icons(Icon.Lock, 22)),
      h3(margin := "0", fontSize := "17px", color := ink, child.text <-- state.i18n.t("assistant-gate-title")),
      p(mutedText, margin := "0", child.text <-- state.i18n.t("assistant-gate-text")),
      button(
        cls := "mp-btn mp-btn-primary mp-assistant-sign-in",
        onClick.run(state.authModalOpen.set(true)),
        Icons(Icon.LogIn, 16),
        span(child.text <-- state.i18n.t("assistant-gate-sign-in"))
      )
    )

  private def conversation(state: StorefrontState, chat: AssistantController): Node =
    div(
      display.contents,
      // `column-reverse` keeps the newest message in view as the thread grows.
      div(
        cls := "mp-assistant-body",
        child <-- chat.transcript.signal.combineLatest(chat.status.signal).combineLatest(state.i18n.language).map {
          case ((messages, status), lang) => thread(state, chat, messages, status, lang)
        }
      ),
      div(
        cls := "mp-assistant-footer",
        form(
          cls := "mp-assistant-compose",
          onSubmit.preventDefault.run(chat.input.get.flatMap(chat.send)),
          input(
            cls := "mp-input mp-assistant-input",
            placeholder <-- state.i18n.t("assistant-input-placeholder"),
            aria.label <-- state.i18n.t("assistant-input-placeholder"),
            value <-- chat.input.signal,
            onInput.mapToValue --> chat.input.writer,
            onMountCallback(ctx => ctx.thisNode.ref.focus())
          ),
          button(
            cls := "mp-btn mp-btn-primary mp-assistant-send",
            typ := "submit",
            aria.label <-- state.i18n.t("assistant-input-placeholder"),
            disabled <-- chat.status.signal.map(_ == AssistantStatus.Thinking),
            Icons(Icon.ArrowRight, 18)
          )
        )
      )
    )

  private def thread(
      state: StorefrontState,
      chat: AssistantController,
      messages: List[AssistantMessage],
      status: AssistantStatus,
      lang: Language
  ): Node =
    val welcome = AssistantMessage(
      AssistantRole.Assistant,
      AssistantText.Localized("assistant-welcome"),
      List("assistant-example-shiny", "assistant-example-flyers", "assistant-example-eco").map(k =>
        QuickReply(AssistantText.Localized(k))
      )
    )
    val shown  = welcome :: messages
    val lastAt = shown.lastIndexWhere(_.role == AssistantRole.Assistant)
    div(
      cls := "mp-assistant-thread",
      shown.zipWithIndex.map { (m, i) =>
        // Only the latest assistant message offers its quick replies, and not while the next reply is on its way.
        val chips = if i == lastAt && i == shown.size - 1 && status == AssistantStatus.Idle then m.quickReplies else Nil
        message(state, chat, m, chips, lang)
      },
      status match
        case AssistantStatus.Thinking =>
          div(
            cls        := "mp-assistant-msg mp-assistant-msg-bot mp-assistant-typing",
            aria.label := "…",
            span(),
            span(),
            span()
          )
        case AssistantStatus.Failed =>
          div(
            cls := "mp-assistant-failed",
            span(child.text <-- state.i18n.t("assistant-failed")),
            button(
              cls := "mp-btn mp-btn-secondary mp-btn-sm",
              onClick.run(chat.retry),
              child.text <-- state.i18n.t("assistant-retry")
            )
          )
        case AssistantStatus.Idle => emptyNode
    )

  private def message(
      state: StorefrontState,
      chat: AssistantController,
      m: AssistantMessage,
      chips: List[QuickReply],
      lang: Language
  ): Node =
    m.role match
      case AssistantRole.Shopper =>
        div(cls := "mp-assistant-msg mp-assistant-msg-shopper", textOf(state.i18n, m.text, lang))
      case AssistantRole.Assistant =>
        div(
          display.contents,
          div(
            cls := "mp-assistant-msg mp-assistant-msg-bot",
            span(textOf(state.i18n, m.text, lang)),
            m.proposal.fold(emptyNode)(proposalCard(state, _, lang))
          ),
          if chips.isEmpty then emptyNode
          else
            div(
              cls := "mp-assistant-chips",
              chips.map { chip =>
                button(
                  cls := "mp-assistant-chip",
                  onClick.run(textNow(state.i18n, chip.label, lang).flatMap(chat.send)),
                  textOf(state.i18n, chip.label, lang)
                )
              }
            )
        )

  /** The proposal as the engine configured and priced it. */
  private def proposalCard(state: StorefrontState, proposal: AssistantProposal, lang: Language): Node =
    val product = proposal.quote.configuration.product
    val q       = proposal.quote.pricing.effectiveQuote
    val qty     = product.specs.quantity.value
    val size    = product.specs.dimensions match
      case ProductDimensions.Circular(d) => s"⌀ ${d.value.bigDecimal.stripTrailingZeros.toPlainString} mm"
      case other                         => formatDimension(other.finishedBoundingBox)
    val lines = product.components.toList.flatMap { c =>
      val print    = c.print.map(ps => s"${ps.printingMethod.name(lang)} · ${ps.ink.notation}")
      val finishes = c.finishes.map { f =>
        f.params match
          case Some(FinishParams.FoilStamping(color)) => s"${f.finish.name(lang)}: ${foilColorLabel(color, lang)}"
          case _                                      => f.finish.name(lang)
      }
      List(c.material.name(lang)) ++ print.toList ++ finishes
    }
    div(
      cls := "mp-assistant-proposal",
      div(
        cls := "mp-assistant-proposal-head",
        span(fontWeight := "800", color := ink, product.categoryName(lang)),
        span(
          smallText,
          child.text <-- state.i18n.t("assistant-card-size-quantity", Map("size" -> size, "count" -> qty.toString))
        )
      ),
      ul(cls := "mp-assistant-proposal-specs", lines.map(l => li(l))),
      div(
        cls := "mp-assistant-proposal-price",
        div(
          stackXs,
          span(cls := "mp-assistant-proposal-total", formatMoney(q.grossTotal, q.currency, lang)),
          span(
            smallText,
            child.text <-- state.i18n
              .t("assistant-card-excl-vat", Map("amount" -> formatMoney(q.netTotal, q.currency, lang)))
          )
        ),
        span(cls := "mp-assistant-proposal-speed", speedLabel(proposal.speed, lang))
      ),
      span(smallText, child.text <-- state.i18n.t("assistant-card-source")),
      button(
        cls := "mp-btn mp-btn-primary mp-assistant-apply",
        onClick.run(state.applyAssistantProposal(proposal)),
        Icons(Icon.Wand, 16),
        span(child.text <-- state.i18n.t("assistant-card-apply"))
      )
    )

  private def args(text: AssistantText.Localized, lang: Language): Map[String, Any] =
    text.args.map((k, v) => k -> v(lang))

  /** `text` in the UI's language, as a node (reacting to the bundle). */
  private def textOf(i18n: AppI18n[Language], text: AssistantText, lang: Language): Node =
    text match
      case l: AssistantText.Localized => span(child.text <-- i18n.t(l.key, args(l, lang)))
      case AssistantText.Catalog(n)   => span(n(lang))
      case AssistantText.Literal(t)   => span(t)

  /** `text` in the UI's language, now (what a quick reply sends). */
  private[assistant] def textNow(i18n: AppI18n[Language], text: AssistantText, lang: Language): UIO[String] =
    text match
      case l: AssistantText.Localized => i18n.now(l.key, args(l, lang))
      case AssistantText.Catalog(n)   => ZIO.succeed(n(lang))
      case AssistantText.Literal(t)   => ZIO.succeed(t)
end AssistantPanel
