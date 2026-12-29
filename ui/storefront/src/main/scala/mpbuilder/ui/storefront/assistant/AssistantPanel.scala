package mpbuilder.ui.storefront.assistant

import com.raquo.laminar.api.L.{Span as _, *, given}
import org.scalajs.dom
import zio.*
import mpbuilder.catalog.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{Button, FormLayout, IconButton, Icons, TextField}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.storefront.{AppRoute, StorefrontState}

/** The assistant chat: a floating launcher bubble that opens a chat window above it (a full-screen sheet on phones) on
  * the catalog, product and builder pages. The window is not modal: the page behind it stays usable. When the assistant
  * requires sign-in, guests get a sign-in prompt instead of the chat. A proposal card's "Apply to configurator" fills the builder; adding to the basket stays the
  * configurator's own button.
  */
object AssistantPanel:

  private val LauncherId = "assistant-launcher"
  private val InputId    = "assistant-input"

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
      button(
        cls                  := "mp-assistant-launcher mp-assistant-launcher-open",
        ariaAttr("expanded") := "true",
        aria.label <-- state.i18n.t("assistant-close"),
        onClick.run(chat.close),
        Icons(Icon.ChevronDown, 22)
      )
    else
      button(
        idAttr               := LauncherId,
        cls                  := "mp-assistant-launcher",
        ariaAttr("haspopup") := "dialog",
        ariaAttr("expanded") := "false",
        onClick.run(chat.toggle),
        Icons(Icon.Sparkles, 20),
        span(cls := "mp-assistant-launcher-label", state.i18n.t("assistant-launcher"))
      )

  private def window(state: StorefrontState, chat: AssistantController): UI =
    div(
      cls  := "mp-assistant-window",
      role := "dialog",
      aria.label <-- state.i18n.t("assistant-title"),
      closeOnEscape(chat),
      div(
        cls := "mp-assistant-header",
        div(
          cls      := "mp-row-sm",
          minWidth := "0px",
          span(cls := "mp-assistant-avatar", Icons(Icon.Sparkles, 18)),
          div(
            cls      := "mp-stack-xs",
            minWidth := "0px",
            h2(cls   := "mp-assistant-title", state.i18n.t("assistant-title")),
            span(cls := "mp-assistant-badge", state.i18n.t("assistant-badge"))
          )
        ),
        div(
          cls        := "mp-row-sm",
          flexShrink := 0,
          IconButton(Icon.Trash, state.i18n.t("assistant-clear"))(
            _.small,
            _.tooltip,
            _.disabled <-- chat.transcript.mapDistinct(_.isEmpty),
            onClick.run(chat.clear *> KitDom.focus(InputId))
          ),
          IconButton(Icon.Close, state.i18n.t("assistant-close"))(_.small, onClick.run(chat.close))
        )
      ),
      div(cls := "mp-assistant-disclosure", state.i18n.t("assistant-disclosure")),
      if !chat.requiresSignIn then conversation(state, chat)
      else
        state.session.map(_.isSignedIn).render { signedIn =>
          if signedIn then conversation(state, chat) else signInGate(state)
        }
    )

  /** Escape closes the chat from anywhere on the page, which stays usable beside it. It listens on the browser window,
    * after everything on the page: a dialog, menu or field that uses the key itself comes first.
    */
  private def closeOnEscape(chat: AssistantController): UI = inContext[HtmlElement] { panel =>
    windowEvents(_.onKeyDown)
      .filter(e => e.key == "Escape" && !e.defaultPrevented && !isComposing(e)) --> { _ =>
      // The launcher takes the focus only from the chat, and once it is back on the page.
      val hadFocus = panel.ref.contains(dom.document.activeElement)
      UiRuntime.run(chat.close *> ZIO.when(hadFocus)(ZIO.yieldNow *> KitDom.focus(LauncherId)))
    }
  }

  private def signInGate(state: StorefrontState): UI =
    div(
      cls := "mp-assistant-gate",
      span(cls  := "mp-assistant-gate-icon", Icons(Icon.Lock, 22)),
      h3(margin := "0px", fontSize    := "17px", color := ink, state.i18n.t("assistant-gate-title")),
      p(cls     := "mp-muted", margin := "0px", state.i18n.t("assistant-gate-text")),
      Button(state.i18n.t("assistant-gate-sign-in"))(
        _.primary,
        _.icon := Icon.LogIn,
        onClick.run(state.authModalOpen.set(true))
      )
    )

  private def conversation(state: StorefrontState, chat: AssistantController): UI =
    UI.fragment(
      // `column-reverse` keeps the newest message in view as the thread grows.
      div(
        cls := "mp-assistant-body",
        chat.transcript.combineLatest(chat.status).combineLatest(state.i18n.language).render {
          case ((messages, status), lang) => thread(state, chat, messages, status, lang)
        }
      ),
      div(
        cls := "mp-assistant-footer",
        FormLayout.form(chat.input.get.flatMap(chat.send))(
          div(
            cls := "mp-assistant-compose",
            TextField(FieldPort.over(InputId, chat.input), state.i18n.t("assistant-input-placeholder"))(
              _.hideLabel,
              _.compact,
              _.placeholder <-- state.i18n.t("assistant-input-placeholder"),
              autoComplete := "off",
              onMountFocus
            )(using state.i18n),
            IconButton(Icon.ArrowRight, state.i18n.t("assistant-send"))(
              _.primary,
              _.submit,
              _.disabled <-- chat.status.map(_ == AssistantStatus.Thinking)
            )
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
    div(
      cls := "mp-assistant-thread",
      UI.fragment(shown.zipWithIndex.map { (m, i) =>
        // Only the latest assistant message offers its quick replies, and not while the next reply is on its way.
        val chips = if i == lastAt && i == shown.size - 1 && status == AssistantStatus.Idle then m.quickReplies else Nil
        message(state, chat, m, chips, lang)
      }*),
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
            span(state.i18n.t("assistant-failed")),
            Button(state.i18n.t("assistant-retry"))(_.small, onClick.run(chat.retry))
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
        div(cls := "mp-assistant-msg mp-assistant-msg-shopper", textOf(state.i18n, m.text, lang))
      case AssistantRole.Assistant =>
        UI.fragment(
          div(
            cls := "mp-assistant-msg mp-assistant-msg-bot",
            span(textOf(state.i18n, m.text, lang)),
            m.proposal.fold(UI.empty)(proposalCard(state, _, lang))
          ),
          if chips.isEmpty then UI.empty
          else
            div(
              cls := "mp-assistant-chips",
              UI.fragment(chips.map { chip =>
                button(
                  cls := "mp-assistant-chip",
                  onClick.run(textNow(state.i18n, chip.label, lang).flatMap(chat.send)),
                  textOf(state.i18n, chip.label, lang)
                )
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
    div(
      cls := "mp-assistant-proposal",
      div(
        cls := "mp-assistant-proposal-head",
        span(fontWeight := "800", color := ink, product.categoryName(lang)),
        span(
          cls := "mp-small",
          state.i18n.t("assistant-card-size-quantity", Map("size" -> size, "count" -> qty.toString))
        )
      ),
      ul(cls := "mp-assistant-proposal-specs", UI.fragment(lines.map(l => li(l))*)),
      div(
        cls := "mp-assistant-proposal-price",
        div(
          cls := "mp-stack-xs",
          span(cls := "mp-assistant-proposal-total", formatMoney(q.grossTotal, q.currency, lang)),
          span(
            cls := "mp-small",
            state.i18n.t("assistant-card-excl-vat", Map("amount" -> formatMoney(q.netTotal, q.currency, lang)))
          )
        ),
        span(cls := "mp-assistant-proposal-speed", speedLabel(proposal.speed, lang))
      ),
      span(cls := "mp-small", state.i18n.t("assistant-card-source")),
      Button(state.i18n.t("assistant-card-apply"))(
        _.primary,
        _.fullWidth,
        _.icon := Icon.Wand,
        onClick.run(state.applyAssistantProposal(proposal))
      )
    )

  private def args(text: AssistantText.Localized, lang: Language): Map[String, Any] =
    text.args.map((k, v) => k -> v(lang))

  /** `text` in the UI's language, as a node (reacting to the bundle). */
  private def textOf(i18n: AppI18n[Language], text: AssistantText, lang: Language): UI =
    text match
      case l: AssistantText.Localized => span(i18n.t(l.key, args(l, lang)))
      case AssistantText.Catalog(n)   => span(n(lang))
      case AssistantText.Literal(t)   => span(t)

  /** `text` in the UI's language, now (what a quick reply sends). */
  private[assistant] def textNow(i18n: AppI18n[Language], text: AssistantText, lang: Language): UIO[String] =
    text match
      case l: AssistantText.Localized => i18n.now(l.key, args(l, lang))
      case AssistantText.Catalog(n)   => ZIO.succeed(n(lang))
      case AssistantText.Literal(t)   => ZIO.succeed(t)
end AssistantPanel
