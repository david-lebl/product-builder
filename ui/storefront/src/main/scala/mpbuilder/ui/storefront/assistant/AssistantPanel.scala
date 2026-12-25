package mpbuilder.ui.storefront.assistant

import kyo.*
import kyo.UI.*
import kyo.Style.*
import mpbuilder.catalog.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Icons
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.AppI18n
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

  def render(state: StorefrontState, chat: AssistantController): UI =
    UI.fragment(
      state.route.map(showsOn).combineLatest(chat.open).render { case (shown, open) =>
        if !shown then UI.empty
        else UI.fragment(if open then window(state, chat) else UI.empty, launcher(state, chat, open))
      },
      chat.confirm.render(using state.i18n)
    )

  /** The bubble: labelled while the chat is closed, a round close button while it is open. */
  private def launcher(state: StorefrontState, chat: AssistantController, open: Boolean): UI =
    if open then
      state.i18n.t("assistant-close").render { label =>
        button
          .cssClass("mp-assistant-launcher mp-assistant-launcher-open")
          .aria("expanded", "true")
          .aria("label", label)
          .onClick(chat.close)(Icons(Icon.ChevronDown, 22))
      }
    else
      button
        .cssClass("mp-assistant-launcher")
        .aria("haspopup", "dialog")
        .aria("expanded", "false")
        .onClick(chat.toggle)(
          Icons(Icon.Sparkles, 20),
          span(state.i18n.t("assistant-launcher")).cssClass("mp-assistant-launcher-label")
        )

  private def window(state: StorefrontState, chat: AssistantController): UI =
    div
      .cssClass("mp-assistant-window")
      .role("dialog")(
        div.cssClass("mp-assistant-header")(
          div.style(rowSm.minWidth(0.px))(
            span.cssClass("mp-assistant-avatar")(Icons(Icon.Sparkles, 18)),
            div.style(stackXs.minWidth(0.px))(
              h2(state.i18n.t("assistant-title")).cssClass("mp-assistant-title"),
              span(state.i18n.t("assistant-badge")).cssClass("mp-assistant-badge")
            )
          ),
          state.i18n.t("assistant-close").render { label =>
            button
              .cssClass("mp-icon-btn mp-icon-btn-sm mp-assistant-close")
              .aria("label", label)
              .onClick(chat.close)(Icons(Icon.Close, 17))
          }
        ),
        div.cssClass("mp-assistant-disclosure")(state.i18n.t("assistant-disclosure")),
        if !chat.requiresSignIn then conversation(state, chat)
        else
          state.authSession.map(_.isDefined).render { signedIn =>
            if signedIn then conversation(state, chat) else signInGate(state)
          }
      )

  private def signInGate(state: StorefrontState): UI =
    div.cssClass("mp-assistant-gate")(
      span.cssClass("mp-assistant-gate-icon")(Icons(Icon.Lock, 22)),
      h3(state.i18n.t("assistant-gate-title")).style(Style.margin(0.px).fontSize(17.px).color(ink)),
      p(state.i18n.t("assistant-gate-text")).style(mutedText.margin(0.px)),
      button
        .cssClass("mp-btn mp-btn-primary mp-assistant-sign-in")
        .onClick(state.authModalOpen.set(true))(Icons(Icon.LogIn, 16), span(state.i18n.t("assistant-gate-sign-in")))
    )

  private def conversation(state: StorefrontState, chat: AssistantController): UI =
    UI.fragment(
      // `column-reverse` keeps the newest message in view as the thread grows.
      div.cssClass("mp-assistant-body")(
        chat.transcript.combineLatest(chat.status).combineLatest(state.i18n.language).render {
          case ((messages, status), lang) => thread(state, chat, messages, status, lang)
        }
      ),
      div.cssClass("mp-assistant-footer")(
        // Enter submits the form natively: no per-keystroke handler competing with the input's two-way binding, and
        // the input is not re-rendered while a reply is on its way (only the send button follows the status).
        state.i18n.t("assistant-input-placeholder").render { placeholder =>
          form
            .cssClass("mp-assistant-compose")
            .onSubmit(chat.input.get.map(chat.send))(
              input
                .cssClass("mp-input mp-assistant-input")
                .value(chat.input)
                .placeholder(placeholder)
                .aria("label", placeholder)
                .focusAuto(true),
              button
                .cssClass("mp-btn mp-btn-primary mp-assistant-send")
                .aria("label", placeholder)(Icons(Icon.ArrowRight, 18))
                .disabled(chat.status.map(_ == AssistantStatus.Thinking))
            )
        }
      )
    )

  private def thread(
      state: StorefrontState,
      chat: AssistantController,
      messages: List[AssistantMessage],
      status: AssistantStatus,
      lang: Language
  ): UI =
    val welcome = AssistantMessage(
      AssistantRole.Assistant,
      AssistantText.Localized("assistant-welcome"),
      List("assistant-example-shiny", "assistant-example-flyers", "assistant-example-eco").map(k =>
        QuickReply(AssistantText.Localized(k))
      )
    )
    val shown  = welcome :: messages
    val lastAt = shown.lastIndexWhere(_.role == AssistantRole.Assistant)
    div.cssClass("mp-assistant-thread")(
      UI.fragment(shown.zipWithIndex.map { (m, i) =>
        // Only the latest assistant message offers its quick replies, and not while the next reply is on its way.
        val chips = if i == lastAt && i == shown.size - 1 && status == AssistantStatus.Idle then m.quickReplies else Nil
        message(state, chat, m, chips, lang)
      }*),
      status match
        case AssistantStatus.Thinking =>
          div
            .cssClass("mp-assistant-msg mp-assistant-msg-bot mp-assistant-typing")
            .aria("label", "…")(span(), span(), span())
        case AssistantStatus.Failed =>
          div.cssClass("mp-assistant-failed")(
            span(state.i18n.t("assistant-failed")),
            button.cssClass("mp-btn mp-btn-secondary mp-btn-sm").onClick(chat.retry)(state.i18n.t("assistant-retry"))
          )
        case AssistantStatus.Idle => UI.empty
    )

  private def message(
      state: StorefrontState,
      chat: AssistantController,
      m: AssistantMessage,
      chips: List[QuickReply],
      lang: Language
  ): UI =
    m.role match
      case AssistantRole.Shopper =>
        div.cssClass("mp-assistant-msg mp-assistant-msg-shopper")(textOf(state.i18n, m.text, lang))
      case AssistantRole.Assistant =>
        UI.fragment(
          div.cssClass("mp-assistant-msg mp-assistant-msg-bot")(
            span(textOf(state.i18n, m.text, lang)),
            m.proposal.fold(UI.empty: UI)(proposalCard(state, _, lang))
          ),
          if chips.isEmpty then UI.empty
          else
            div.cssClass("mp-assistant-chips")(
              UI.fragment(chips.map { chip =>
                button
                  .cssClass("mp-assistant-chip")
                  .onClick(textNow(state.i18n, chip.label, lang).map(chat.send))(textOf(state.i18n, chip.label, lang))
              }*)
            )
        )

  /** The proposal as the engine configured and priced it. */
  private def proposalCard(state: StorefrontState, proposal: AssistantProposal, lang: Language): UI =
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
    div.cssClass("mp-assistant-proposal")(
      div.cssClass("mp-assistant-proposal-head")(
        span(product.categoryName(lang)).style(Style.fontWeight(FontWeight.w800).color(ink)),
        span(state.i18n.t("assistant-card-size-quantity", Dict("size" -> size, "count" -> qty.toString)))
          .style(smallText)
      ),
      ul.cssClass("mp-assistant-proposal-specs")(UI.fragment(lines.map(l => li(l))*)),
      div.cssClass("mp-assistant-proposal-price")(
        div.style(stackXs)(
          span(formatMoney(q.grossTotal, q.currency, lang)).cssClass("mp-assistant-proposal-total"),
          span(state.i18n.t("assistant-card-excl-vat", Dict("amount" -> formatMoney(q.netTotal, q.currency, lang))))
            .style(smallText)
        ),
        span(speedLabel(proposal.speed, lang)).cssClass("mp-assistant-proposal-speed")
      ),
      span(state.i18n.t("assistant-card-source")).style(smallText),
      button
        .cssClass("mp-btn mp-btn-primary mp-assistant-apply")
        .onClick(state.applyAssistantProposal(proposal))(
          Icons(Icon.Wand, 16),
          span(state.i18n.t("assistant-card-apply"))
        )
    )

  private def args(text: AssistantText.Localized, lang: Language): I18n.Args =
    Dict.from(text.args.map((k, v) => k -> (v(lang): I18n.Arg)))

  /** `text` in the UI's language, as a node (reacting to the bundle). */
  private def textOf(i18n: AppI18n[Language], text: AssistantText, lang: Language): UI =
    text match
      case l: AssistantText.Localized => span(i18n.t(l.key, args(l, lang)))
      case AssistantText.Catalog(n)   => span(n(lang))
      case AssistantText.Literal(t)   => span(t)

  /** `text` in the UI's language, now (what a quick reply sends). */
  private[assistant] def textNow(i18n: AppI18n[Language], text: AssistantText, lang: Language): String < Sync =
    text match
      case l: AssistantText.Localized => i18n.now(l.key, args(l, lang))
      case AssistantText.Catalog(n)   => n(lang)
      case AssistantText.Literal(t)   => t
end AssistantPanel
