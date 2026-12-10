package mpbuilder.ui.storefront

import kyo.*
import mpbuilder.ui.shared.KyoOps.*
import kyo.UI.*
import kyo.Style.*
import mpbuilder.artwork.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.storefront.OrderAccess
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.Icons
import mpbuilder.ui.shared.components.LineSpecFormat
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.components.QrCodeVisual
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** A placed order as the customer sees it — shared by the account's order history and a guest order's link page. */
object OrderCard:

  /** One order with its progress, payment, lines, production notes and per-component artwork (upload / replace
    * while allowed). `access` is how the caller reaches the order: their own, or a guest order's link.
    */
  def render(
      state: StorefrontState,
      order: OrderView,
      access: OrderAccess,
      artworks: List[ArtworkSubmissionView],
      lang: Language
  ): UI =
    val isCs       = lang == Language.Cs
    val statusTone = orderStatusTone(order.status)

    div.style(Style.column.gap(12.px).padding(16.px).rounded(12.px).border(1.px, Palette.border).bg(surfaceAlt))(
      // Top header row: Order number, Stage badge, Decoupled Payment badge, Total + Payment options button
      div.style(rowBetween.flexWrap(FlexWrap.wrap))(
        div.style(Style.row.align(Alignment.center).gap(8.px).flexWrap(FlexWrap.wrap))(
          span(order.orderNumber.value).style(Style.fontWeight(FontWeight.w800).fontSize(15.px).color(ink)),
          badge(orderStatusLabel(order.status, lang), statusTone),
          paymentStatusBadge(order.payment.status, lang),
          badge(paymentMethodLabel(order.payment.method, lang), BadgeTone.Neutral)
        ),
        div.style(Style.row.align(Alignment.center).gap(10.px).flexWrap(FlexWrap.wrap))(
          if !order.isPaid && !order.status.isTerminal then
            button
              .cssClass("mp-btn mp-btn-secondary mp-btn-sm")
              .onClick(state.openPaymentInstructions(order, access))(state.i18n.t("account-view-payment"))
          else UI.empty,
          span(formatMoney(order.totals.grandTotalGross, order.totals.currency, lang))
            .style(Style.fontWeight(FontWeight.w800).fontSize(17.px).color(ink))
        )
      ),

      div.style(rowBetween.flexWrap(FlexWrap.wrap))(
        span(formatInstant(order.placedAt)).style(smallText),
        span(
          s"${if isCs then "Odhadovaný termín" else "Estimated target"}: ${formatInstant(order.calculatedDeadline)}"
        ).style(smallText.fontWeight(FontWeight.w600))
      ),

      // 5-Step Visual Order Progress Bar
      div.style(Style.padding(8.px, 12.px).rounded(10.px).bg(surface).border(1.px, Palette.border))(
        orderProgressStepper(order.status, lang)
      ),

      // Order Lines & Per-Line Print Artwork (upload/replace before acceptance or on changes requested)
      div.style(Style.column.gap(10.px).padding(10.px, 0.px, 0.px, 0.px).borderTop(1.px, Palette.border))(
        div.style(rowBetween.flexWrap(FlexWrap.wrap))(
          span(state.i18n.t("account-artwork-title")).style(smallText.fontWeight(FontWeight.w800)),
          if !order.status.allowsCustomerArtworkUpload then
            badge(
              s"🔒 ${if isCs then "Objednávka přijata — nahrávání uzamčeno" else "Order accepted — uploads locked"}",
              BadgeTone.Neutral
            )
          else UI.empty
        ),
        div.style(stackSm)(
          order.lines.toList.zipWithIndex.map { case (ln, lineIdx) =>
            val lineArts = artworks.filter { a =>
              a.owner match
                case ArtworkOwner.OrderLineRef(oid, idx) => oid == order.id && idx == lineIdx
                case _                                   => false
            }
            val artsByComp     = lineArts.map(a => a.componentKey -> a).toMap
            val printableComps = ln.product.components.toList.filter(_.printingMethodId.isDefined)
            val fallbackComps = if printableComps.nonEmpty then printableComps else ln.product.components.toList.take(1)

            div.style(Style.column.gap(8.px).padding(12.px).rounded(10.px).bg(surface).border(1.px, Palette.border))(
              div.style(rowBetween.flexWrap(FlexWrap.wrap))(
                div.style(stackXs)(
                  span(
                    s"${ln.copies.value}× ${ln.product.categoryName(lang)} (${ln.runQuantity.value} pcs, ${speedLabel(ln.speed, lang)})"
                  ).style(Style.fontSize(13.px).fontWeight(FontWeight.w700).color(ink)),
                  span(
                    ln.product.components.toList
                      .map(c => s"${c.materialName(lang)} · ${formatDimension(c.finishedSize)}")
                      .mkString(" / ")
                  ).style(smallText),
                  span(LineSpecFormat.lineSummary(ln.product, lang)).cssClass("mp-order-line-spec").style(smallText)
                ),
                span(formatMoney(ln.lineGrossTotal, ln.price.currency, lang))
                  .style(Style.fontWeight(FontWeight.w700).fontSize(14.px))
              ),

              // Customer's production instructions for this line (editable until the order is accepted)
              state.noteEditor.render(
                key = s"order-${order.id.value}-${ln.lineId.value}",
                current = ln.productionNote,
                editable = order.status.allowsCustomerArtworkUpload,
                i18n = state.i18n,
                onSave = note => state.updateOrderLineProductionNote(access, ln.lineId, note)
              ),

              // Component artwork slots for this order line
              div.style(stackSm)(
                fallbackComps.map { comp =>
                  val expectedTrim  = comp.finishedSize
                  val expectedPages = None
                  artsByComp.get(comp.key) match
                    case Some(art) =>
                      val rev           = art.latestRevision
                      val needsReupload = art.status match
                        case ArtworkStatus.ChangesRequested(_) | ArtworkStatus.PreflightFailed => true
                        case _                                                                 => false
                      val canUploadOrReplace = order.status.allowsCustomerArtworkUpload || needsReupload
                      val noteOpt            = art.status match
                        case ArtworkStatus.ChangesRequested(n) => Some(n.value)
                        case ArtworkStatus.Rejected(r)         => Some(r.value)
                        case _                                 => None
                      val ctxTitle    = Some(s"${order.orderNumber.value} · ${ln.product.categoryName(lang)}")
                      val replaceZone =
                        state.orderUploads.zone(
                          OrderArtworkSlot.Revision(access, art.id, expectedTrim, expectedPages)
                        )

                      div.style(stackSm.padding(10.px).rounded(10.px).bg(surfaceAlt).border(1.px, Palette.border))(
                        div.style(rowBetween.flexWrap(FlexWrap.wrap))(
                          div.style(Style.row.align(Alignment.center).gap(10.px).minWidth(0.px).flexGrow(1.0))(
                            mpbuilder.ui.shared.components.ArtworkComponents.renderThumbnail(
                              rev,
                              state.blobLinks,
                              sizePx = 48,
                              onClick = Some(() => state.artworkPreview.open(art, contextTitle = ctxTitle))
                            ),
                            div.style(stackXs.minWidth(0.px))(
                              div.style(rowXs.flexWrap(FlexWrap.wrap))(
                                span(s"${rev.file.fileName.value} (v${art.revisionCount})")
                                  .style(Style.fontSize(13.px).fontWeight(FontWeight.w700).color(ink)),
                                artworkStatusBadge(art.status, lang)
                              ),
                              div.style(rowXs.flexWrap(FlexWrap.wrap))(
                                span(
                                  mpbuilder.ui.shared.components.ArtworkComponents
                                    .formatFileSize(rev.file.original.size)
                                )
                                  .style(smallText),
                                badge(s"${rev.extractedSpecs.resolutionDpi} DPI", BadgeTone.Neutral),
                                badge(rev.extractedSpecs.colorSpace.toString, BadgeTone.Brand),
                                span(formatInstant(rev.uploadedAt)).style(smallText)
                              )
                            )
                          ),
                          div.style(rowXs.flexWrap(FlexWrap.wrap))(
                            button
                              .cssClass("mp-btn mp-btn-secondary mp-btn-sm")
                              .onClick(state.artworkPreview.open(art, contextTitle = ctxTitle))(
                                state.i18n.t("cfg-artwork-preview")
                              ),
                            mpbuilder.ui.shared.components.ArtworkComponents.downloadButton(rev, state.blobLinks, lang),
                            mpbuilder.ui.shared.components.ArtworkComponents.copyLinkButton(
                              rev,
                              state.blobLinks,
                              lang,
                              onCopied = state.notifyLinkCopied
                            ),
                            // Demo shortcut: re-upload a corrected press-ready sample file as the next revision.
                            if needsReupload then
                              button
                                .cssClass("mp-btn mp-btn-primary mp-btn-sm")
                                .onClick(
                                  replaceZone.pick(
                                    mpbuilder.ui.shared.components.ArtworkComponents
                                      .demoPrintReadyFile(comp.key, expectedTrim)
                                  )
                                )(state.i18n.t("account-artwork-reupload"))
                            else UI.empty
                          )
                        ),
                        noteOpt match
                          case Some(msg) =>
                            div.style(
                              Style
                                .padding(6.px, 10.px)
                                .rounded(8.px)
                                .bg(amberSoft)
                                .color(amberInk)
                                .border(1.px, amberBorder)
                                .fontSize(12.px)
                            )(s"⚠ $msg")
                          case None => UI.empty,
                        if canUploadOrReplace then
                          mpbuilder.ui.shared.components.ArtworkComponents.dropZone(
                            zoneId = s"acct-replace-${order.id.value}-$lineIdx-${comp.key.value}",
                            expectedTrim = expectedTrim,
                            componentKey = comp.key,
                            lang = lang,
                            upload = replaceZone,
                            titleOpt = Some(
                              if isCs then s"Nahradit tisková data (${comp.key.value}) — přetáhněte soubor"
                              else s"Replace artwork (${comp.key.value}) — drag & drop or browse"
                            ),
                            compact = true,
                            showDemoQuickAttach = true
                          )
                        else UI.empty
                      )

                    case None =>
                      if order.status.allowsCustomerArtworkUpload then
                        mpbuilder.ui.shared.components.ArtworkComponents.dropZone(
                          zoneId = s"acct-upload-${order.id.value}-$lineIdx-${comp.key.value}",
                          expectedTrim = expectedTrim,
                          componentKey = comp.key,
                          lang = lang,
                          upload = state.orderUploads.zone(
                            OrderArtworkSlot.Line(access, lineIdx, comp.key, expectedTrim, expectedPages)
                          ),
                          titleOpt = Some(
                            if isCs then s"Nahrát tisková data pro ${comp.key.value} — přetáhněte nebo klikněte"
                            else s"Upload print artwork for ${comp.key.value} — drag & drop or browse"
                          ),
                          compact = true,
                          showDemoQuickAttach = true
                        )
                      else
                        div.style(
                          Style.row
                            .align(Alignment.center)
                            .gap(8.px)
                            .padding(8.px, 10.px)
                            .rounded(8.px)
                            .bg(surfaceAlt)
                            .border(1.px, Palette.border)
                            .fontSize(12.px)
                            .color(inkMuted)
                        )(
                          span(state.i18n.t("account-artwork-no-files"))
                        )
                }*
              )
            )
          }*
        )
      )
    )

  /** Payment instructions of an unpaid order (bank transfer QR, scheduled invoice, pending card). */
  def paymentModal(
      state: StorefrontState,
      order: OrderView,
      instr: PaymentInstructions,
      lang: Language
  ): UI =
    div.cssClass("mp-modal-backdrop")(
      div.cssClass("mp-modal")(
        div.style(rowBetween)(
          div.style(stackXs)(
            h3(state.i18n.t("account-payment-modal-title"))
              .style(Style.margin(0.px).fontSize(18.px).fontWeight(FontWeight.w800).color(ink)),
            span(
              s"${order.orderNumber.value} · ${formatMoney(order.totals.grandTotalGross, order.totals.currency, lang)}"
            ).style(mutedText)
          ),
          button
            .cssClass("mp-icon-btn mp-icon-btn-sm")
            .aria("label", "Close")
            .onClick(state.closePaymentInstructions)(Icons(Icons.Icon.Close, 16))
        ),
        instr match
          case PaymentInstructions.BankTransferQR(iban, bicOpt, holder, vs, amount, cur, qrPayload) =>
            div.style(stackMd)(
              div.style(Style.row.flexWrap(FlexWrap.wrap).gap(16.px).align(Alignment.center))(
                QrCodeVisual(qrPayload, 148),
                div.style(stackXs.flexGrow(1.0))(
                  profileField(if lang == Language.Cs then "IBAN" else "IBAN", iban.value),
                  bicOpt.fold(UI.empty: UI)(b => profileField("BIC / SWIFT", b.value)),
                  profileField(if lang == Language.Cs then "Majitel účtu" else "Account Holder", holder.value),
                  profileField(if lang == Language.Cs then "Variabilní symbol" else "Variable Symbol", vs.value),
                  profileField(if lang == Language.Cs then "Částka" else "Amount Due", formatMoney(amount, cur, lang))
                )
              ),
              div.style(Style.padding(8.px, 10.px).rounded(8.px).bg(surfaceAlt).fontSize(11.px).color(inkSecondary))(
                qrPayload
              )
            )
          case PaymentInstructions.InvoiceScheduled(dueDays, ref) =>
            alertBanner(
              BadgeTone.Emerald,
              span(state.i18n.t("confirm-invoice-title")),
              List(
                if lang == Language.Cs then s"Faktura č. ${ref.value} se splatností $dueDays dní."
                else s"Invoice ${ref.value} scheduled with $dueDays-day net terms."
              )
            )
          case PaymentInstructions.CardPending(_, message) =>
            alertBanner(
              BadgeTone.Brand,
              span(state.i18n.t("confirm-card-title")),
              List(message)
            ),
        div.style(Style.row.justify(Justification.end))(
          button
            .cssClass("mp-btn mp-btn-primary mp-btn-sm")
            .onClick(state.closePaymentInstructions)(state.i18n.t("account-close"))
        )
      )
    )

  def formatAddress(a: Address): String =
    s"${a.street.value}, ${a.postalCode.value} ${a.city.value}, ${a.countryCode.value}"

  def profileField(title: String, value: String): UI =
    div.cssClass("mp-field")(
      span(title).style(smallText.fontWeight(FontWeight.w700)),
      span(value).style(Style.fontSize(14.px).fontWeight(FontWeight.w600).color(ink))
    )
