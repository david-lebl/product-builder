package mpbuilder.ui.calculator

import kyo.*
import kyo.UI.*
import kyo.Style.{Prop as _, *}
import mpbuilder.catalog.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.shared.i18n.Languages
import mpbuilder.ui.configurator.*
import mpbuilder.ui.kit.components.{Button, Controls, FormLayout, TextArea, TextField}
import mpbuilder.ui.kit.components.SignalOps.*
import mpbuilder.ui.kit.form.{Form, FormField, Rule}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

final case class CalculatorConfig(
    initialLanguage: Language = Language.En,
    initialCurrency: Currency = Currency.CZK,
    initialCategoryId: Option[CategoryId] = None,
    orderEmail: Option[String] = None
)

/** Standalone embeddable Price Calculator Widget built on the same Kyo UI `ConfiguratorView`. */
object CalculatorView:

  def render(
      client: StorefrontFacade,
      i18n: AppI18n[Language],
      config: CalculatorConfig = CalculatorConfig(),
      onCopyText: String => Unit < Sync = _ => Kyo.unit,
      onOpenMailto: (String, String, String) => Unit < Sync = (_, _, _) => Kyo.unit
  )(using Frame): UI < (Async & Scope) =
    for
      catalog     <- client.getCatalog
      currencyRef <- Signal.initRef[Currency](config.initialCurrency)
      noSession   <- Signal.initRef[Option[mpbuilder.identity.SessionToken]](None)
      ctrl        <- ConfiguratorController.init(
        client = client,
        catalog = catalog,
        i18n = i18n,
        currency = currencyRef,
        sessionToken = noSession,
        initialCategoryId = config.initialCategoryId
      )
      emailModal <- Signal.initRef[Option[(DraftConfig, ProductBuilderQuoteResult)]](None)
      copied     <- Signal.initRef(false)
      recipient  <- FormField.init(
        "mp-calc-recipient",
        config.orderEmail.getOrElse("orders@printcraft.studio"),
        Rule.email
      )
      senderName  <- FormField.init("mp-calc-name", "", Rule.optional(Rule.required))
      senderEmail <- FormField.init("mp-calc-email", "", Rule.optional(Rule.email))
      note        <- FormField.init("mp-calc-note", "", Rule.optional(Rule.required))
      emailForm   <- Form.init(ctrl.loaders)(recipient, senderName, senderEmail, note)
    yield
      val host = ConfiguratorHost.Calculator(
        orderEmail = config.orderEmail,
        onRequestEmailOrder = (draft, quoteRes) => copied.set(false).andThen(emailModal.set(Some((draft, quoteRes))))
      )

      /** Opens the visitor's e-mail client with the summary under what they filled in. */
      def openEmail(subject: String, summary: String): Unit < Async =
        val message =
          for
            to   <- recipient.valid
            name <- senderName.valid
            from <- senderEmail.valid
            text <- note.valid
          yield
            val header = List(name.map(n => s"From: $n"), from.map(e => s"Reply-To: $e"), text.map(n => s"Note: $n"))
            (to, (header.flatten.mkString("\n") :: summary :: Nil).filter(_.nonEmpty).mkString("\n\n"))
        emailForm.submit(message)((to, body) => onOpenMailto(to, subject, body))

      def emailDialog(draft: DraftConfig, quoteRes: ProductBuilderQuoteResult, lang: Language): UI =
        given AppI18n[?] = i18n
        val copyLabel    =
          copied.switchMap(done => i18n.t(if done then "calc-email-copied" else "calc-email-copy")).prompt
        val summaryText = formatEmailSummary(catalog, draft, quoteRes, quoteRes.pricing.effectiveQuote.currency, lang)
        val catName     = catalog.categories.get(draft.categoryId).map(_.name(lang)).getOrElse(draft.categoryId.value)
        val subject     = if lang == Language.Cs then s"Poptávka tisku: $catName (${draft.specs.quantity.value} ks)"
        else s"Print Quote Request: $catName (${draft.specs.quantity.value} pcs)"

        div.cssClass("mp-modal-backdrop")(
          div.cssClass("mp-modal")(
            div.style(rowBetween)(
              h2(i18n.t("calc-email-title")).style(sectionTitle.margin(0.px)),
              Button(i18n.t("nav-close")).ghost.small.onClick(emailModal.set(None)).ui
            ),
            FormLayout.form(openEmail(subject, summaryText))(
              FormLayout.row(
                TextField(recipient, i18n.t("calc-email-recipient")).email.ui,
                TextField(senderName, i18n.t("calc-email-your-name")).placeholder("Jan Novák").ui
              ),
              TextField(senderEmail, i18n.t("calc-email-your-email")).email.placeholder("jan@example.com").ui,
              TextArea(note, i18n.t("calc-email-note")).ui,
              div.style(Style.column.gap(6.px))(
                label.style(labelStyle)(i18n.t("calc-email-preview")),
                pre(summaryText).style(
                  Style
                    .margin(0.px)
                    .padding(12.px)
                    .rounded(10.px)
                    .bg(surfaceAlt)
                    .border(1.px, Palette.border)
                    .fontSize(12.px)
                    .fontFamily(FontFamily.Monospace)
                    .overflowX(Overflow.auto)
                )
              ),
              FormLayout.actions(
                Button(i18n.t("calc-email-open-client")).primary.submit.ui,
                Button(copyLabel)
                  .onClick(onCopyText(summaryText).andThen(copied.set(true)))
                  .ui
              )
            )
          )
        )

      div.cssClass("mp-calc-root")(
        // Top Widget Header
        div.style(
          Style.row.flexWrap(FlexWrap.wrap).justify(Justification.spaceBetween).align(Alignment.center).gap(12.px)
        )(
          div.style(Style.column.gap(2.px))(
            h2(i18n.t("calc-title")).style(Style.margin(0.px).fontSize(20.px).fontWeight(FontWeight.w800).color(ink)),
            span(i18n.t("brand-name")).style(smallText)
          ),
          Controls.languageSwitch(i18n, Languages.switchOptions, i18n.setLanguage(_))
        ),

        // Indicative turnaround notice
        div.style(
          Style
            .padding(10.px, 14.px)
            .rounded(10.px)
            .bg(brandSoft)
            .border(1.px, brandBorder)
            .color(brandDark)
            .fontSize(13.px)
        )(
          i18n.t("calc-disclaimer")
        ),

        // Shared Product Configurator
        ConfiguratorView.render(ctrl, host, showHeader = false),

        // Email Order Modal
        emailModal.combineLatest(i18n.language).prompt.render { (open, lang) =>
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
