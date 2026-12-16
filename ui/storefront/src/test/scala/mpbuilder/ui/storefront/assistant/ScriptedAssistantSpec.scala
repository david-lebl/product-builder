package mpbuilder.ui.storefront.assistant

import kyo.*
import kyo.test.*
import mpbuilder.catalog.*
import mpbuilder.identity.SessionToken
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.storefront.i18n.StorefrontTranslations

class ScriptedAssistantSpec extends Test[Any]:

  /** A signed-in demo customer's session on a fresh in-memory showcase, the scripted assistant over its facade (no
    * typing delay) and the storefront translations in `lang`.
    */
  private def withChat[A](lang: Language)(
      f: (StorefrontFacade, ScriptedAssistant, SessionToken, AppI18n[Language]) => A < (Abort[Any] & Async & Scope)
  ): A < (Abort[Any] & Async & Scope) =
    for
      rt     <- SampleShowcaseRuntime.make()
      guest  <- rt.storefront.startSession
      signed <- rt.storefront.loginWithPassword(
        guest.token,
        EmailAddress.unsafe("jan@printshoppro.cz"),
        NonEmptyString.unsafe("demo1234")
      )
      i18n <- StorefrontTranslations.init(lang)
      res <- f(rt.storefront, ScriptedAssistant(rt.storefront, typingDelay = Duration.Zero), signed.session.token, i18n)
    yield res

  /** Sends `texts` one after another, as the chat would, and returns the whole transcript. */
  private def converse(
      chat: ScriptedAssistant,
      token: SessionToken,
      lang: Language,
      draft: Option[AssistantDraft] = None,
      start: List[AssistantMessage] = Nil
  )(texts: String*): List[AssistantMessage] < Async =
    texts.toList match
      case Nil          => Kyo.lift(start)
      case text :: rest =>
        chat
          .send(AssistantRequest(token, start, text, draft, Currency.CZK, lang))
          .map(r => converse(chat, token, lang, draft, start :+ AssistantMessage.shopper(text) :+ r.message)(rest*))

  /** What clicking `chip` sends (its label in the UI language). */
  private def chipText(i18n: AppI18n[Language], chip: QuickReply, lang: Language): String < Sync =
    I18n.let(i18n.handle)(AssistantPanel.textNow(i18n, chip.label, lang))

  /** The chip of the last reply whose Fluent key is `key`. */
  private def chip(transcript: List[AssistantMessage], key: String): QuickReply =
    transcript.last.quickReplies
      .find(_.label match
        case AssistantText.Localized(k, _) => k == key
        case _                             => false)
      .getOrElse(throw new AssertionError(s"no chip $key in ${transcript.last.quickReplies}"))

  private def keyOf(m: AssistantMessage): String = m.text match
    case AssistantText.Localized(k, _) => k
    case other                         => other.toString

  private def proposalOf(m: AssistantMessage): AssistantProposal =
    m.proposal.getOrElse(throw new AssertionError(s"expected a proposal, got ${keyOf(m)}"))

  private def finishTypes(p: AssistantProposal): List[FinishType] =
    p.quote.configuration.product.components.head.finishes.map(_.finish.finishType)

  private def mainMaterial(p: AssistantProposal): Material = p.quote.configuration.product.components.head.material

  /** The proposal's price is the engine's: pricing its configuration again gives the same total. */
  private def repriced(
      facade: StorefrontFacade,
      token: SessionToken,
      p: AssistantProposal
  ): Money < (Async & Abort[Any]) =
    facade.configureAndQuote(p.cmd, Currency.CZK, p.speed, Some(token)).map(_.pricing.effectiveQuote.grossTotal)

  "ScriptedAssistant" - {
    "EN: shiny business cards ask quantity & sides, then a shiny finish, then propose a priced gold-foil card" in {
      withChat(Language.En) { (facade, chat, token, i18n) =>
        for
          t1   <- converse(chat, token, Language.En)("I want nice shiny business cards")
          t2   <- converse(chat, token, Language.En, start = t1)("250, both sides")
          foil <- chipText(i18n, chip(t2, "assistant-chip-gold-foil"), Language.En)
          t3   <- converse(chat, token, Language.En, start = t2)(foil)
          p = proposalOf(t3.last)
          gross <- repriced(facade, token, p)
        yield
          assert(keyOf(t1.last) == "assistant-ask-quantity-sides")
          assert(t1.last.quickReplies.size == 6, "four quantities and two side choices")
          assert(keyOf(t2.last) == "assistant-ask-finish-shiny")
          assert(
            t2.last.quickReplies.map(_.label).collect { case AssistantText.Localized(k, _) => k } == List(
              "assistant-chip-gloss-lamination",
              "assistant-chip-spot-uv",
              "assistant-chip-gold-foil",
              "assistant-chip-no-finish"
            )
          )
          assert(foil == "Gold foil")
          assert(keyOf(t3.last) == "assistant-proposal")
          assert(p.quote.configuration.product.categoryName(Language.En) == "Business Cards")
          assert(p.cmd.specs.quantity.value == 250)
          assert(mainMaterial(p).surfaceCoating == SurfaceCoating.CoatedGloss)
          assert(p.cmd.components.head.inkConfiguration.exists(_.isDoubleSided))
          assert(
            p.cmd.components.head.finishes.exists(_.params.contains(FinishParams.FoilStamping(FoilColor.Gold)))
          )
          assert(p.quote.pricing.effectiveQuote.grossTotal.value > BigDecimal(0))
          assert(gross == p.quote.pricing.effectiveQuote.grossTotal)
        end for
      }
    }

    "CS: \"chci lesklé vizitky\" fills the slots from Czech answers and chips into a gloss-laminated card" in {
      withChat(Language.Cs) { (_, chat, token, i18n) =>
        for
          t1    <- converse(chat, token, Language.Cs)("chci lesklé vizitky")
          qty   <- chipText(i18n, chip(t1, "assistant-chip-quantity"), Language.Cs)
          t2    <- converse(chat, token, Language.Cs, start = t1)(qty)
          sides <- chipText(i18n, chip(t2, "assistant-chip-both-sides"), Language.Cs)
          t3    <- converse(chat, token, Language.Cs, start = t2)(sides)
          gloss <- chipText(i18n, chip(t3, "assistant-chip-gloss-lamination"), Language.Cs)
          t4    <- converse(chat, token, Language.Cs, start = t3)(gloss)
          p = proposalOf(t4.last)
          reply <- I18n.let(i18n.handle)(AssistantPanel.textNow(i18n, t4.last.text, Language.Cs))
        yield
          assert(qty == "100 ks")
          assert(keyOf(t2.last) == "assistant-ask-sides")
          assert(sides == "Oboustranně")
          assert(keyOf(t3.last) == "assistant-ask-finish-shiny")
          assert(gloss.startsWith("Lesklá laminace"))
          assert(p.cmd.specs.quantity.value == 100)
          val lamination =
            p.quote.configuration.product.components.head.finishes.find(_.finish.finishType == FinishType.Lamination)
          assert(lamination.exists(_.finish.name(Language.En).contains("Gloss")))
          assert(lamination.exists(_.appliedSide.contains(FinishSide.Both)))
          assert(reply.contains("Vizitky") && !reply.contains("‹"))
        end for
      }
    }

    "matte maps to matte stock and a matte finish; eco to natural recyclable stock and no lamination" in {
      withChat(Language.En) { (_, chat, token, _) =>
        for
          matte <- converse(chat, token, Language.En)(
            "matte business cards",
            "100",
            "one side",
            "Soft-touch lamination"
          )
          eco <- converse(chat, token, Language.En)("eco flyers, 500 pieces, both sides")
        yield
          val m = proposalOf(matte.last)
          assert(keyOf(matte(matte.size - 5)) == "assistant-ask-sides")
          assert(keyOf(matte(matte.size - 3)) == "assistant-ask-finish-matte")
          assert(Set(SurfaceCoating.CoatedMatte, SurfaceCoating.CoatedSilk).contains(mainMaterial(m).surfaceCoating))
          assert(finishTypes(m).contains(FinishType.SoftTouchCoating))
          assert(m.cmd.components.head.inkConfiguration.exists(_.isSingleSided))
          val e = proposalOf(eco.last)
          assert(eco.size == 2, "eco asks no finish question: everything was in one message")
          assert(e.quote.configuration.product.categoryName(Language.En) == "Flyers")
          assert(mainMaterial(e).properties.contains(MaterialProperty.Recyclable))
          assert(mainMaterial(e).surfaceCoating == SurfaceCoating.NaturalTextured)
          assert(!finishTypes(e).exists(_.category == FinishCategory.Surface))
          assert(e.cmd.specs.quantity.value == 500)
        end for
      }
    }

    "a combination the engine rejects falls back to the category preset, still priced by the engine" in {
      withChat(Language.En) { (facade, chat, token, _) =>
        for
          // Eco picks the textured cotton stock, and hot foil needs a smooth substrate: the rule engine rejects it.
          t   <- converse(chat, token, Language.En)("eco business cards with gold foil, 250, both sides")
          cat <- facade.getCatalog
          p = proposalOf(t.last)
          gross <- repriced(facade, token, p)
        yield
          assert(keyOf(t.last) == "assistant-proposal-fallback")
          assert(!finishTypes(p).contains(FinishType.FoilStamping))
          val presetMaterials = cat.categories.values
            .find(_.name(Language.En) == "Business Cards")
            .toList
            .flatMap(_.presets.map(_.components.head.materialId))
          assert(presetMaterials.contains(p.cmd.components.head.materialId))
          assert(p.cmd.specs.quantity.value == 250)
          t.last.text match
            case AssistantText.Localized(_, args) => assert(args.get("reason").exists(_(Language.En).nonEmpty))
            case other                            => throw new AssertionError(s"unexpected $other")
          assert(gross == p.quote.pricing.effectiveQuote.grossTotal)
        end for
      }
    }

    "edits: \"make it 500\" and corners change the configuration on screen, or else the last proposal" in {
      withChat(Language.En) { (_, chat, token, i18n) =>
        for
          t <- converse(chat, token, Language.En)("shiny business cards, 250, both sides, keep it simple")
          first    = proposalOf(t.last)
          onScreen = AssistantDraft(first.cmd, first.speed)
          bigger <- converse(chat, token, Language.En, draft = Some(onScreen))("make it 500")
          corner <- converse(chat, token, Language.En, draft = Some(onScreen))("add rounded corners")
          // No draft (catalog page): the edit applies to the last proposal of the conversation.
          off   <- chipText(i18n, chip(t, "assistant-chip-make-quantity"), Language.En)
          last  <- converse(chat, token, Language.En, start = t)(off)
          czech <- converse(chat, token, Language.Cs, draft = Some(onScreen))("udělat 1 000 ks")
        yield
          val b = proposalOf(bigger.last)
          assert(keyOf(bigger.last) == "assistant-edit-done")
          assert(b.cmd.specs.quantity.value == 500)
          assert(b.cmd.components.head.materialId == first.cmd.components.head.materialId)
          assert(b.cmd.components.head.finishes == first.cmd.components.head.finishes)
          assert(b.quote.pricing.effectiveQuote.netTotal.value > first.quote.pricing.effectiveQuote.netTotal.value)
          assert(finishTypes(proposalOf(corner.last)).contains(FinishType.RoundCorners))
          assert(off == "Make it 500 pcs")
          assert(proposalOf(last.last).cmd.specs.quantity.value == 500)
          assert(proposalOf(czech.last).cmd.specs.quantity.value == 1000)
        end for
      }
    }

    "anything else gets the demo's fallback with the catalog's products; \"something else\" starts over" in {
      withChat(Language.En) { (_, chat, token, _) =>
        for
          t     <- converse(chat, token, Language.En)("what is the weather like?")
          again <- converse(chat, token, Language.En)("shiny business cards", "something else", "100")
        yield
          assert(keyOf(t.last) == "assistant-fallback")
          assert(t.last.proposal.isEmpty)
          assert(
            t.last.quickReplies.map(_.label).collect { case AssistantText.Catalog(n) => n(Language.En) } ==
              List("Business Cards", "Flyers", "Stickers & Labels")
          )
          assert(keyOf(again(3)) == "assistant-start-over")
          // After starting over, a bare number is no longer an answer about business cards.
          assert(keyOf(again.last) == "assistant-fallback")
        end for
      }
    }

    "quantity parsing reads piece counts, not sizes, grammages, ink notations or side counts" in {
      def q(text: String) = ScriptedAssistant.quantityIn(ScriptedAssistant.fold(text))
      assert(q("250") == Some(250))
      assert(q("250 ks") == Some(250))
      assert(q("make it 500") == Some(500))
      assert(q("Udělat 1 000 ks") == Some(1000))
      assert(q("1,000 pcs") == Some(1000))
      assert(q("250, both sides") == Some(250))
      assert(q("A5 flyers") == None)
      assert(q("85×55 mm") == None)
      assert(q("350 g paper") == None)
      assert(q("4/4") == None)
      assert(q("2 sides") == None)
    }
  }
end ScriptedAssistantSpec
