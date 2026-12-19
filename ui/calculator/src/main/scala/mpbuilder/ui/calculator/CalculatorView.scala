package mpbuilder.ui.calculator

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.catalog.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.configurator.*
import mpbuilder.ui.files.StorefrontClient
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.shared.components.CommonComponents.*

import scala.concurrent.{ExecutionContext, Future}

final case class CalculatorConfig(
    initialLanguage: Language = Language.En,
    initialCurrency: Currency = Currency.CZK,
    initialCategoryId: Option[CategoryId] = None,
    orderEmail: Option[String] = None
)

/** Standalone embeddable Price Calculator Widget built on the same Laminar `ConfiguratorView`. */
object CalculatorView:

  def render(
      client: StorefrontClient,
      i18n: AppI18n[Language],
      config: CalculatorConfig = CalculatorConfig(),
      onCopyText: String => Unit = _ => (),
      onOpenMailto: (String, String, String) => Unit = (_, _, _) => ()
  )(using UiScope, ExecutionContext): Future[HtmlElement] =
    client.getCatalog.map { catalog =>
      val currencyRef = VarRef[Currency](config.initialCurrency)
      val noSession   = VarRef[Option[mpbuilder.identity.SessionToken]](None)
      val ctrl        = ConfiguratorController.init(
        client = client,
        catalog = catalog,
        i18n = i18n,
        currency = currencyRef,
        sessionToken = noSession,
        initialCategoryId = config.initialCategoryId
      )
      val emailModal   = VarRef[Option[(DraftConfig, ProductBuilderQuoteResult)]](None)
      val recipientRef = VarRef(config.orderEmail.getOrElse("orders@printcraft.studio"))
      val senderName   = VarRef("")
      val senderEmail  = VarRef("")
      val noteRef      = VarRef("")
      val copiedRef    = VarRef(false)

      val host = ConfiguratorHost.Calculator(
        orderEmail = config.orderEmail,
        onRequestEmailOrder = (draft, quoteRes) => {
          copiedRef.set(false)
          emailModal.set(Some((draft, quoteRes)))
        }
      )

      def switchLanguage(lang: Language): Unit =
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
            h2(
              margin     := "0",
              fontSize   := "20px",
              fontWeight := "800",
              color      := ink,
              child.text <-- i18n.t("calc-title")
            ),
            span(smallText, child.text <-- i18n.t("brand-name"))
          ),
          child <-- i18n.language.map({ lang =>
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
                border          := s"1px solid ${Palette.edge}",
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
          })
        ),

        // Indicative turnaround notice
        div(
          padding         := "10px 14px",
          borderRadius    := "10px",
          backgroundColor := brandSoft,
          border          := s"1px solid ${brandBorder}",
          color           := brandDark,
          fontSize        := "13px",
          child.text <-- i18n.t("calc-disclaimer")
        ),

        // Shared Product Configurator
        ConfiguratorView.render(ctrl, host, showHeader = false),

        // Email Order Modal
        child <-- emailModal
          .combineLatest(i18n.language)
          .combineLatest(copiedRef)
          .map[Node] { case ((modalOpt, lang), copied) =>
            modalOpt match
              case None                    => emptyNode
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
                      rowBetween,
                      h2(sectionTitle, margin := "0", child.text <-- i18n.t("calc-email-title")),
                      button(
                        cls := "mp-btn mp-btn-ghost mp-btn-sm",
                        onClick.run(emailModal.set(None)),
                        child.text <-- i18n.t("nav-close")
                      )
                    ),
                    div(
                      cls := "mp-field-row",
                      div(
                        cls := "mp-field",
                        label(labelStyle, child.text <-- i18n.t("calc-email-recipient")),
                        input(
                          typ := "email",
                          cls := "mp-input",
                          value <-- recipientRef.signal,
                          onInput.mapToValue --> recipientRef.writer
                        )
                      ),
                      div(
                        cls := "mp-field",
                        label(labelStyle, child.text <-- i18n.t("calc-email-your-name")),
                        input(
                          cls := "mp-input",
                          value <-- senderName.signal,
                          onInput.mapToValue --> senderName.writer,
                          placeholder := "Jan Novák"
                        )
                      )
                    ),
                    div(
                      cls := "mp-field",
                      label(labelStyle, child.text <-- i18n.t("calc-email-your-email")),
                      input(
                        typ := "email",
                        cls := "mp-input",
                        value <-- senderEmail.signal,
                        onInput.mapToValue --> senderEmail.writer,
                        placeholder := "jan@example.com"
                      )
                    ),
                    div(
                      cls := "mp-field",
                      label(labelStyle, child.text <-- i18n.t("calc-email-note")),
                      textArea(
                        cls := "mp-input",
                        value <-- noteRef.signal,
                        onInput.mapToValue --> noteRef.writer,
                        minHeight := "68px"
                      )
                    ),
                    div(
                      flexDirection.column,
                      gap := "6px",
                      label(labelStyle, child.text <-- i18n.t("calc-email-preview")),
                      pre(
                        margin          := "0",
                        padding         := "12px",
                        borderRadius    := "10px",
                        backgroundColor := surfaceAlt,
                        border          := s"1px solid ${Palette.edge}",
                        fontSize        := "12px",
                        fontFamily      := "monospace",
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
                        flexGrow := 1.0,
                        onClick.run {
                          val to     = recipientRef.get
                          val name   = senderName.get
                          val from   = senderEmail.get
                          val note   = noteRef.get
                          val header = List(
                            Option(name.trim).filter(_.nonEmpty).map(n => s"From: $n"),
                            Option(from.trim).filter(_.nonEmpty).map(e => s"Reply-To: $e"),
                            Option(note.trim).filter(_.nonEmpty).map(n => s"Note: $n")
                          ).flatten
                          val fullBody =
                            if header.isEmpty then summaryText else header.mkString("\n") + "\n\n" + summaryText
                          onOpenMailto(to.trim, subject, fullBody)
                        },
                        child.text <-- i18n.t("calc-email-open-client")
                      ),
                      button(
                        cls := "mp-btn mp-btn-secondary",
                        onClick.run {
                          onCopyText(summaryText)
                          copiedRef.set(true)
                        },
                        child.text <-- (if copied then i18n.t("calc-email-copied") else i18n.t("calc-email-copy"))
                      )
                    )
                  )
                )
          }
      )
    }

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
