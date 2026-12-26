package mpbuilder.ui.calculator

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import zio.*
import mpbuilder.ui.kit.components.{Alert, Button, Controls, Dialog, FormLayout, TextArea, TextField, Tone}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.form.{Form, FormField, Rule}
import mpbuilder.ui.kit.reactive.*
import mpbuilder.catalog.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.shared.i18n.Languages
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
      onCopyText: String => UIO[Unit] = _ => ZIO.unit,
      onOpenMailto: (String, String, String) => UIO[Unit] = (_, _, _) => ZIO.unit
  ): URIO[Scope, HtmlElement] =
    for
      catalog <- client.getCatalog
      currencyRef = VarRef[Currency](config.initialCurrency)
      noSession   = VarRef[Option[mpbuilder.identity.SessionToken]](None)
      ctrl <- ConfiguratorController.init(
        client = client,
        catalog = catalog,
        i18n = i18n,
        currency = currencyRef,
        sessionToken = noSession,
        initialCategoryId = config.initialCategoryId
      )
      emailModal = VarRef[Option[(DraftConfig, ProductBuilderQuoteResult)]](None)
      copied     = VarRef(false)
      recipient  = FormField.text(
        "mp-calc-recipient",
        Rule.email,
        initial = config.orderEmail.getOrElse("orders@printcraft.studio")
      )
      senderName  = FormField.text("mp-calc-name", Rule.optional(Rule.required))
      senderEmail = FormField.text("mp-calc-email", Rule.optional(Rule.email))
      note        = FormField.text("mp-calc-note", Rule.optional(Rule.required))
      emailForm   = Form(recipient, senderName, senderEmail, note)
    yield
      given AppI18n[?] = i18n
      val host         = ConfiguratorHost.Calculator(
        orderEmail = config.orderEmail,
        onRequestEmailOrder = (draft, quoteRes) => copied.set(false) *> emailModal.set(Some((draft, quoteRes)))
      )

      /** Opens the visitor's e-mail client with the summary under what they filled in. */
      def openEmail(subject: String, summary: String): UIO[Unit] =
        val message = for
          to   <- recipient.valid
          name <- senderName.valid
          from <- senderEmail.valid
          text <- note.valid
        yield
          val header = List(name.map(n => s"From: $n"), from.map(e => s"Reply-To: $e"), text.map(n => s"Note: $n"))
          (to, List(header.flatten.mkString("\n"), summary).filter(_.nonEmpty).mkString("\n\n"))
        emailForm.submit(message) { case (to, body) => onOpenMailto(to, subject, body) }

      def emailContent(draft: DraftConfig, quoteRes: ProductBuilderQuoteResult, lang: Language): UI =
        val summary  = formatEmailSummary(catalog, draft, quoteRes, quoteRes.pricing.effectiveQuote.currency, lang)
        val name     = catalog.categories.get(draft.categoryId).map(_.name(lang)).getOrElse(draft.categoryId.value)
        val quantity = draft.specs.quantity.value
        val subject  =
          if lang == Language.Cs then s"Poptávka tisku: $name ($quantity ks)"
          else s"Print Quote Request: $name ($quantity pcs)"
        val copyLabel =
          copied.signal.flatMapSwitch(done => i18n.t(if done then "calc-email-copied" else "calc-email-copy"))
        FormLayout.form(openEmail(subject, summary))(
          FormLayout.row(
            TextField(recipient, i18n.t("calc-email-recipient"))(_.email),
            TextField(senderName, i18n.t("calc-email-your-name"))(_.placeholder := "Jan Novák")
          ),
          TextField(senderEmail, i18n.t("calc-email-your-email"))(_.email, _.placeholder := "jan@example.com"),
          TextArea(note, i18n.t("calc-email-note"))(),
          div(
            flexDirection.column,
            gap := "6px",
            span(cls := "mp-label", i18n.t("calc-email-preview")),
            pre(
              margin          := "0",
              padding         := "12px",
              borderRadius    := "10px",
              backgroundColor := surfaceAlt,
              border          := s"1px solid ${Palette.edge}",
              fontSize        := "12px",
              fontFamily      := monoStack,
              overflowX       := "auto",
              summary
            )
          ),
          FormLayout.actions(
            Button(i18n.t("calc-email-open-client"))(_.primary, _.submit),
            Button(copyLabel)(onClick.run(onCopyText(summary) *> copied.set(true)))
          )
        )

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
          Controls.languageSwitch("calc-lang", i18n, Languages.switchOptions)(i18n.setLanguage(_))
        ), // Indicative turnaround notice
        Alert(Tone.Info, i18n.t("calc-disclaimer"))(),
        ConfiguratorView.render(ctrl, host, showHeader = false),
        Dialog("calc-email", i18n.t("calc-email-title"), emailModal.map(_.isDefined), emailModal.set(None))(
          _.body(emailModal.signal.combineLatest(i18n.language).render { (open, lang) =>
            open.fold[UI](UI.empty)((draft, quoteRes) => emailContent(draft, quoteRes, lang))
          })
        )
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
