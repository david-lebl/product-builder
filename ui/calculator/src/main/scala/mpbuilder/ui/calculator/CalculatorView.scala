package mpbuilder.ui.calculator

import com.raquo.laminar.api.L.{Button as _, TextArea as _, *, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.catalog.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.configurator.*
import mpbuilder.ui.kit.components.{Button, Controls, FormLayout, TextArea, TextField}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.{Field, Form, Rule}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.shared.i18n.Languages
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

final case class CalculatorConfig(
    initialLanguage: Language = Language.En,
    initialCurrency: Currency = Currency.CZK,
    initialCategoryId: Option[CategoryId] = None,
    orderEmail: Option[String] = None
)

/** Standalone embeddable Price Calculator Widget built on the same Laminar `ConfiguratorView`. */
object CalculatorView:

  /** @param idPrefix starts the DOM id of every field; unique per calculator on the host page */
  def render(
      client: StorefrontFacade,
      i18n: AppI18n[Language],
      idPrefix: String,
      config: CalculatorConfig = CalculatorConfig(),
      onCopyText: String => UIO[Unit] = _ => ZIO.unit,
      onOpenMailto: (String, String, String) => UIO[Unit] = (_, _, _) => ZIO.unit
  ): ZIO[Scope, StorefrontError, HtmlElement] =
    for
      catalog     <- client.getCatalog
      currencyRef <- VarRef.make[Currency](config.initialCurrency)
      noSession   <- VarRef.make[Option[mpbuilder.identity.SessionToken]](None)
      ctrl        <- ConfiguratorController.init(
        client = client,
        catalog = catalog,
        i18n = i18n,
        currency = currencyRef,
        sessionToken = noSession,
        initialCategoryId = config.initialCategoryId
      )
      emailOrder = EmailOrder(catalog, i18n, idPrefix, config, onCopyText, onOpenMailto)
    yield
      val host = ConfiguratorHost.Calculator(
        orderEmail = config.orderEmail,
        onRequestEmailOrder = emailOrder.open
      )
      div(
        cls := "mp-calc-root",
        // Top widget header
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
          Controls.languageSwitch(i18n, Languages.switchOptions, i18n.setLanguage(_))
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
        ConfiguratorView.render(ctrl, host, idPrefix, showHeader = false),
        emailOrder.dialog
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

/** "Order by email": the configured product summed up in a message the shopper sends from their own mail client. */
private final class EmailOrder(
    catalog: ProductCatalog,
    i18n: AppI18n[Language],
    idPrefix: String,
    config: CalculatorConfig,
    onCopyText: String => UIO[Unit],
    onOpenMailto: (String, String, String) => UIO[Unit]
):
  private given AppI18n[Language] = i18n

  private final case class Request(draft: DraftConfig, quote: ProductBuilderQuoteResult):
    def summary(lang: Language): String =
      CalculatorView.formatEmailSummary(catalog, draft, quote, quote.pricing.effectiveQuote.currency, lang)

    def subject(lang: Language): String =
      val category = catalog.categories.get(draft.categoryId).map(_.name(lang)).getOrElse(draft.categoryId.value)
      val quantity = draft.specs.quantity.value
      if lang == Language.Cs then s"Poptávka tisku: $category ($quantity ks)"
      else s"Print Quote Request: $category ($quantity pcs)"

  private val request = VarRef(Option.empty[Request])
  private val copied  = VarRef(false)

  private val recipient = Field(
    s"$idPrefix-email-recipient",
    config.orderEmail.getOrElse("orders@printcraft.studio"),
    Rule.required.andThen(Rule.email)
  )
  private val senderName  = Field.text(s"$idPrefix-email-name")
  private val senderEmail = Field(s"$idPrefix-email-sender", "", Rule.email.optional)
  private val note        = Field.text(s"$idPrefix-email-note")
  private val form        = Form(recipient, senderName, senderEmail, note)

  def open(draft: DraftConfig, quote: ProductBuilderQuoteResult): UIO[Unit] =
    copied.set(false) *> request.set(Some(Request(draft, quote)))

  private def close: UIO[Unit] = request.set(None)

  private def send(order: Request): UIO[Unit] =
    form.submit(
      for
        to   <- recipient.result
        name <- senderName.result
        from <- senderEmail.result
        text <- note.result
      yield (
        to,
        List(
          Option.when(name.nonEmpty)(s"From: $name"),
          from.map(email => s"Reply-To: $email"),
          Option.when(text.nonEmpty)(s"Note: $text")
        ).flatten
      )
    ) { (to, header) =>
      i18n.currentLanguage.flatMap { lang =>
        val summary = order.summary(lang)
        val body    = if header.isEmpty then summary else header.mkString("\n") + "\n\n" + summary
        onOpenMailto(to, order.subject(lang), body)
      }
    }

  def dialog: Node =
    div(display.contents, child.maybe <-- request.map(_.map(content)))

  private def content(order: Request): HtmlElement =
    val titleId = s"$idPrefix-email-title"
    div(
      cls := "mp-modal-backdrop",
      div(
        cls                     := "mp-modal",
        role                    := "dialog",
        attr("aria-modal")      := "true",
        attr("aria-labelledby") := titleId,
        div(
          rowBetween,
          h2(idAttr := titleId, sectionTitle, margin := "0", child.text <-- i18n.t("calc-email-title")),
          Button(i18n.t("nav-close"), close).ghost.small.ui
        ),
        FormLayout.form(send(order))(
          FormLayout.grid()(
            TextField.email(recipient).label(i18n.t("calc-email-recipient")).required.ui,
            TextField(senderName)
              .label(i18n.t("calc-email-your-name"))
              .placeholder("Jan Novák")
              .autoComplete("name")
              .ui
          ),
          TextField.email(senderEmail).label(i18n.t("calc-email-your-email")).placeholder("jan@example.com").ui,
          TextArea(note).label(i18n.t("calc-email-note")).ui,
          div(
            flexDirection.column,
            gap := "6px",
            div(labelStyle, child.text <-- i18n.t("calc-email-preview")),
            pre(
              margin          := "0",
              padding         := "12px",
              borderRadius    := "10px",
              backgroundColor := surfaceAlt,
              border          := s"1px solid ${Palette.edge}",
              fontSize        := "12px",
              fontFamily      := "monospace",
              overflowX       := "auto",
              child.text <-- i18n.language.map(order.summary)
            )
          ),
          FormLayout.actions(
            Button.submit(i18n.t("calc-email-open-client")).primary.icon(Icon.Mail).mods(flexGrow := 1.0).ui,
            Button(
              copied.signal.flatMapSwitch(done => i18n.t(if done then "calc-email-copied" else "calc-email-copy")),
              i18n.currentLanguage.flatMap(lang => onCopyText(order.summary(lang))) *> copied.set(true)
            ).ui
          )
        )
      )
    )
end EmailOrder
