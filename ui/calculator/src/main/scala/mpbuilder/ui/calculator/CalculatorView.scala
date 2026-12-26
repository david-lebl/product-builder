package mpbuilder.ui.calculator

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.syntax.all.*
import mpbuilder.ui.kit.components.{Button, Controls, FormLayout, TextArea, TextField}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.{Form, FormField, Rule}
import mpbuilder.ui.kit.state.Ref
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
      emailModal = Ref.make[Option[(DraftConfig, ProductBuilderQuoteResult)]](None)
      copied     = Ref.make(false)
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
      def openEmail(subject: String, summary: String): IO[Unit] =
        val message = (recipient.valid, senderName.valid, senderEmail.valid, note.valid).mapN {
          (to, name, from, text) =>
            val header = List(name.map(n => s"From: $n"), from.map(e => s"Reply-To: $e"), text.map(n => s"Note: $n"))
            (to, List(header.flatten.mkString("\n"), summary).filter(_.nonEmpty).mkString("\n\n"))
        }
        emailForm.submit(message)((to, body) => onOpenMailto(to, subject, body))

      def emailDialog(draft: DraftConfig, quoteRes: ProductBuilderQuoteResult, lang: Language): UI =
        val summaryText = formatEmailSummary(catalog, draft, quoteRes, quoteRes.pricing.effectiveQuote.currency, lang)
        val catName     = catalog.categories.get(draft.categoryId).map(_.name(lang)).getOrElse(draft.categoryId.value)
        val subject     = if lang == Language.Cs then s"Poptávka tisku: $catName (${draft.specs.quantity.value} ks)"
        else s"Print Quote Request: $catName (${draft.specs.quantity.value} pcs)"
        val copyLabel =
          copied.signal.flatMapSwitch(done => i18n.t(if done then "calc-email-copied" else "calc-email-copy"))

        div(
          cls := "mp-modal-backdrop",
          div(
            cls := "mp-modal",
            div(
              cls := "mp-row-between",
              h2(cls := "mp-section-title", margin := "0", i18n.t("calc-email-title")),
              Button(i18n.t("nav-close"))(_.ghost, _.small, onClick.run(emailModal.set(None)))
            ),
            FormLayout.form(openEmail(subject, summaryText))(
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
                  border          := s"1px solid ${Palette.borderDefault}",
                  fontSize        := "12px",
                  fontFamily      := monoStack,
                  overflowX       := "auto",
                  summaryText
                )
              ),
              FormLayout.actions(
                Button(i18n.t("calc-email-open-client"))(_.primary, _.submit),
                Button(copyLabel)(onClick.run(onCopyText(summaryText) *> copied.set(true)))
              )
            )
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
          Controls.languageSwitch(i18n, Languages.switchOptions, i18n.setLanguage(_))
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
        emailModal.signal.combineLatest(i18n.language).render { (open, lang) =>
          open.fold[UI](UI.empty)((draft, quoteRes) => emailDialog(draft, quoteRes, lang))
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
