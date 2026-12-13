package mpbuilder.ui.calculator

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.catalog.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.configurator.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

final case class CalculatorConfig(
    initialLanguage: Language = Language.En,
    initialCurrency: Currency = Currency.CZK,
    initialCategoryId: Option[CategoryId] = None,
    orderEmail: Option[String] = None
)

/** Standalone embeddable Price Calculator Widget built on the same `ConfiguratorView`. */
object CalculatorView:

  def render(
      client: StorefrontFacade,
      i18n: AppI18n[Language],
      config: CalculatorConfig = CalculatorConfig(),
      onCopyText: String => IO[Unit] = _ => IO.unit,
      onOpenMailto: (String, String, String) => IO[Unit] = (_, _, _) => IO.unit
  ): Resource[IO, UI] =
    for
      catalog <- Resource.eval(client.getCatalog)
      currencyRef = Ref.make[Currency](config.initialCurrency)
      noSession   = Ref.make[Option[mpbuilder.identity.SessionToken]](None)
      ctrl <- ConfiguratorController.init(
        client = client,
        catalog = catalog,
        i18n = i18n,
        currency = currencyRef,
        sessionToken = noSession,
        initialCategoryId = config.initialCategoryId
      )
      emailModal   = Ref.make[Option[(DraftConfig, ProductBuilderQuoteResult)]](None)
      recipientRef = Ref.make(config.orderEmail.getOrElse("orders@printcraft.studio"))
      senderName   = Ref.make("")
      senderEmail  = Ref.make("")
      noteRef      = Ref.make("")
      copiedRef    = Ref.make(false)
    yield
      val host = ConfiguratorHost.Calculator(
        orderEmail = config.orderEmail,
        onRequestEmailOrder = (draft, quoteRes) => copiedRef.set(false) *> emailModal.set(Some((draft, quoteRes)))
      )

      def switchLanguage(lang: Language): IO[Unit] =
        i18n.setLanguage(lang)

      div(
        cls := "mp-calc-root", // Top Widget Header
        div(
          flexDirection.row,
          flexWrap       := "wrap",
          justifyContent := "space-between",
          alignItems     := "center",
          gap            := "12px",
          div(
            flexDirection.column,
            gap := "2px",
            h2(margin := "0", fontSize := "20px", fontWeight := ("800"), color := ink, i18n.t("calc-title")),
            span(cls  := "mp-small", i18n.t("brand-name"))
          ),
          i18n.language.render { lang =>
            div(
              flexDirection.row,
              alignItems := "center",
              gap        := "8px",
              flexWrap   := "wrap",
              div(
                flexDirection.row,
                gap             := "2px",
                padding         := "3px",
                borderRadius    := "10px",
                backgroundColor := surface,
                border          := s"1px solid ${Palette.borderDefault}",
                List(Language.En -> "EN", Language.Cs -> "CS").map { case (l, code) =>
                  button(
                    cls := (if lang == l then "mp-btn mp-btn-primary mp-btn-sm" else "mp-btn mp-btn-ghost mp-btn-sm"),
                    padding  := "4px 8px",
                    fontSize := "12px",
                    onClick.run(switchLanguage(l)),
                    code
                  )
                }
              )
            )
          }
        ), // Indicative turnaround notice
        div(
          padding         := "10px 14px",
          borderRadius    := "10px",
          backgroundColor := brandSoft,
          border          := s"1px solid ${brandBorder}",
          color           := brandDark,
          fontSize        := "13px",
          i18n.t("calc-disclaimer")
        ),                                                       // Shared Product Configurator
        ConfiguratorView.render(ctrl, host, showHeader = false), // Email Order Modal
        emailModal
          .combineLatest(i18n.language)
          .combineLatest(copiedRef)
          .render { case ((modalOpt, lang), copied) =>
            modalOpt match
              case None                    => UI.empty
              case Some((draft, quoteRes)) =>
                val summaryText =
                  formatEmailSummary(catalog, draft, quoteRes, quoteRes.pricing.effectiveQuote.currency, lang)
                val catName =
                  catalog.categories.get(draft.categoryId).map(_.name(lang)).getOrElse(draft.categoryId.value)
                val subject = if lang == Language.Cs then s"Poptávka tisku: $catName (${draft.specs.quantity.value} ks)"
                else s"Print Quote Request: $catName (${draft.specs.quantity.value} pcs)"

                div(
                  cls := "mp-modal-backdrop",
                  div(
                    cls := "mp-modal",
                    div(
                      cls := "mp-row-between",
                      h2(cls := "mp-section-title", margin := "0", i18n.t("calc-email-title")),
                      button(
                        cls := "mp-btn mp-btn-ghost mp-btn-sm",
                        onClick.run(emailModal.set(None)),
                        i18n.t("nav-close")
                      )
                    ),
                    div(
                      cls := "mp-field-row",
                      div(
                        cls := "mp-field",
                        label(cls := "mp-label", i18n.t("calc-email-recipient")),
                        input(tpe := "email", cls := "mp-input", bindValue(recipientRef))
                      ),
                      div(
                        cls := "mp-field",
                        label(cls := "mp-label", i18n.t("calc-email-your-name")),
                        input(cls := "mp-input", bindValue(senderName), placeholder.bind("Jan Novák"))
                      )
                    ),
                    div(
                      cls := "mp-field",
                      label(cls := "mp-label", i18n.t("calc-email-your-email")),
                      input(
                        tpe := "email",
                        cls := "mp-input",
                        bindValue(senderEmail),
                        placeholder.bind("jan@example.com")
                      )
                    ),
                    div(
                      cls := "mp-field",
                      label(cls    := "mp-label", i18n.t("calc-email-note")),
                      textArea(cls := "mp-input", bindValue(noteRef), minHeight := "68px")
                    ),
                    div(
                      flexDirection.column,
                      gap := "6px",
                      label(cls := "mp-label", i18n.t("calc-email-preview")),
                      pre(
                        margin          := "0",
                        padding         := "12px",
                        borderRadius    := "10px",
                        backgroundColor := surfaceAlt,
                        border          := s"1px solid ${Palette.borderDefault}",
                        fontSize        := "12px",
                        fontFamily      := monoStack,
                        overflowX       := "auto",
                        summaryText
                      )
                    ),
                    div(
                      flexDirection.row,
                      flexWrap := "wrap",
                      gap      := "8px",
                      button(
                        cls      := "mp-btn mp-btn-primary",
                        flexGrow := "1",
                        onClick.run({
                          for
                            to   <- recipientRef.get
                            name <- senderName.get
                            from <- senderEmail.get
                            note <- noteRef.get
                            fullBody =
                              val header = List(
                                Option(name.trim).filter(_.nonEmpty).map(n => s"From: $n"),
                                Option(from.trim).filter(_.nonEmpty).map(e => s"Reply-To: $e"),
                                Option(note.trim).filter(_.nonEmpty).map(n => s"Note: $n")
                              ).flatten
                              if header.isEmpty then summaryText else header.mkString("\n") + "\n\n" + summaryText
                            _ <- onOpenMailto(to.trim, subject, fullBody)
                          yield ()
                        }),
                        i18n.t("calc-email-open-client")
                      ),
                      button(
                        cls := "mp-btn mp-btn-secondary",
                        onClick.run(onCopyText(summaryText).flatMap(_ => copiedRef.set(true))),
                        if copied then i18n.t("calc-email-copied") else i18n.t("calc-email-copy")
                      )
                    )
                  )
                )
          }
      )

  def formatEmailSummary(
      catalog: ProductCatalog,
      draft: DraftConfig,
      res: ProductBuilderQuoteResult,
      currency: Currency,
      lang: Language
  ): String =
    val prod      = res.configuration.product
    val q         = res.pricing.effectiveQuote
    val compLines = prod.components.toList.map { c =>
      val printStr = c.print.map(p => s", ${p.printingMethod.name(lang)} (${p.ink.notation})").getOrElse("")
      val finStr   =
        if c.finishes.isEmpty then ""
        else ", " + c.finishes.map(_.finish.name(lang)).mkString(", ")
      s"  - ${c.key.value}: ${c.material.name(lang)}$printStr$finStr"
    }
    val breakdown = res.localizedBreakdown.map(l => s"  - ${l.label}: ${formatMoney(l.total, currency, lang)}")

    (List(
      s"Product: ${prod.categoryName(lang)}",
      s"Dimensions: ${formatDimension(prod.specs.dimensions.finishedBoundingBox)}",
      s"Quantity: ${prod.specs.quantity.value} pcs (Versions: ${prod.specs.versionCount.value})",
      s"Speed: ${speedLabel(draft.speed, lang)}",
      "Components:"
    ) ++ compLines ++ List(
      "Price Breakdown:"
    ) ++ breakdown ++ List(
      s"Net Total: ${formatMoney(q.netTotal, currency, lang)}",
      s"Gross Total (incl. VAT): ${formatMoney(q.grossTotal, currency, lang)}"
    )).mkString("\n")
