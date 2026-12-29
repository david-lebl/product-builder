package mpbuilder.ui.storefront

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import zio.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.artwork.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.storefront.OrderAccess
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.shared.components.LineSpecFormat
import mpbuilder.ui.shared.components.CommonComponents.*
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

    div(
      flexDirection.column,
      gap          := "12px",
      padding      := "16px",
      borderRadius := "12px",
      border       := s"1px solid ${Palette.edge}",
      backgroundColor := surfaceAlt, // Top header row: Order number, Stage badge, Decoupled Payment badge, Total + Payment options button
      div(
        cls      := "mp-row-between",
        flexWrap := "wrap",
        div(
          flexDirection.row,
          alignItems := "center",
          gap        := "8px",
          flexWrap   := "wrap",
          span(fontWeight := ("800"), fontSize := "15px", color := ink, order.orderNumber.value),
          Badge(orderStatusLabel(order.status, lang))(_.tone := statusTone),
          paymentStatusBadge(order.payment.status, lang),
          Badge(paymentMethodLabel(order.payment.method, lang))()
        ),
        div(
          flexDirection.row,
          alignItems := "center",
          gap        := "10px",
          flexWrap   := "wrap",
          if !order.isPaid && !order.status.isTerminal then
            Button(state.i18n.t("account-view-payment"))(
              _.small,
              onClick.run(state.openPaymentInstructions(order, access))
            )
          else UI.empty,
          span(
            fontWeight := ("800"),
            fontSize   := "17px",
            color      := ink,
            formatMoney(order.totals.grandTotalGross, order.totals.currency, lang)
          )
        )
      ),
      div(
        cls      := "mp-row-between",
        flexWrap := "wrap",
        span(cls := "mp-small", formatInstant(order.placedAt)),
        span(
          cls        := "mp-small",
          fontWeight := ("600"),
          s"${if isCs then "Odhadovaný termín" else "Estimated target"}: ${formatInstant(order.calculatedDeadline)}"
        )
      ), // 5-Step Visual Order Progress Bar
      div(
        cls := "mp-order-progress",
        orderProgress(order.status)(using state.i18n)
      ), // Order Lines & Per-Line Print Artwork (upload/replace before acceptance or on changes requested)
      div(
        flexDirection.column,
        gap       := "10px",
        padding   := "10px 0px 0px 0px",
        borderTop := s"1px solid ${Palette.edge}",
        div(
          cls      := "mp-row-between",
          flexWrap := "wrap",
          span(cls := "mp-small", fontWeight := ("800"), state.i18n.t("account-artwork-title")),
          if !order.status.allowsCustomerArtworkUpload then
            Badge(
              s"🔒 ${if isCs then "Objednávka přijata — nahrávání uzamčeno" else "Order accepted — uploads locked"}"
            )()
          else UI.empty
        ),
        div(
          cls := "mp-stack-sm",
          order.lines.toList.zipWithIndex.map { case (ln, lineIdx) =>
            val lineArts = artworks.filter { a =>
              a.owner match
                case ArtworkOwner.OrderLineRef(oid, idx) => oid == order.id && idx == lineIdx
                case _                                   => false
            }
            val artsByComp     = lineArts.map(a => a.componentKey -> a).toMap
            val printableComps = ln.product.components.toList.filter(_.printingMethodId.isDefined)
            val fallbackComps = if printableComps.nonEmpty then printableComps else ln.product.components.toList.take(1)

            div(
              flexDirection.column,
              gap             := "8px",
              padding         := "12px",
              borderRadius    := "10px",
              backgroundColor := surface,
              border          := s"1px solid ${Palette.edge}",
              div(
                cls      := "mp-row-between",
                flexWrap := "wrap",
                div(
                  cls := "mp-stack-xs",
                  span(
                    fontSize   := "13px",
                    fontWeight := ("700"),
                    color      := ink,
                    s"${ln.copies.value}× ${ln.product.categoryName(lang)} (${ln.runQuantity.value} pcs, ${speedLabel(ln.speed, lang)})"
                  ),
                  span(
                    cls := "mp-small",
                    ln.product.components.toList
                      .map(c => s"${c.materialName(lang)} · ${formatDimension(c.finishedSize)}")
                      .mkString(" / ")
                  ),
                  span(cls := "mp-order-line-spec", cls := "mp-small", LineSpecFormat.lineSummary(ln.product, lang))
                ),
                span(fontWeight := ("700"), fontSize := "14px", formatMoney(ln.lineGrossTotal, ln.price.currency, lang))
              ), // Customer's production instructions for this line (editable until the order is accepted)
              state.noteEditor.render(
                key = s"order-${order.id.value}-${ln.lineId.value}",
                current = ln.productionNote,
                editable = order.status.allowsCustomerArtworkUpload,
                i18n = state.i18n,
                onSave = note => state.updateOrderLineProductionNote(access, ln.lineId, note)
              ), // Component artwork slots for this order line
              div(
                cls := "mp-stack-sm",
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

                      div(
                        cls             := "mp-stack-sm",
                        padding         := "10px",
                        borderRadius    := "10px",
                        backgroundColor := surfaceAlt,
                        border          := s"1px solid ${Palette.edge}",
                        div(
                          cls      := "mp-row-between",
                          flexWrap := "wrap",
                          div(
                            flexDirection.row,
                            alignItems := "center",
                            gap        := "10px",
                            minWidth   := "0px",
                            flexGrow   := "1",
                            mpbuilder.ui.shared.components.ArtworkComponents.renderThumbnail(
                              rev,
                              state.blobLinks,
                              sizePx = 48,
                              onOpen = Some(() => state.artworkPreview.open(art, contextTitle = ctxTitle))
                            ),
                            div(
                              cls      := "mp-stack-xs",
                              minWidth := "0px",
                              div(
                                cls      := "mp-row-xs",
                                flexWrap := "wrap",
                                span(
                                  fontSize   := "13px",
                                  fontWeight := ("700"),
                                  color      := ink,
                                  s"${rev.file.fileName.value} (v${art.revisionCount})"
                                ),
                                artworkStatusBadge(art.status, lang)
                              ),
                              div(
                                cls      := "mp-row-xs",
                                flexWrap := "wrap",
                                span(
                                  cls := "mp-small",
                                  mpbuilder.ui.shared.components.ArtworkComponents
                                    .formatFileSize(rev.file.original.size)
                                ),
                                Badge(s"${rev.extractedSpecs.resolutionDpi} DPI")(),
                                Badge(rev.extractedSpecs.colorSpace.toString)(_.tone := Tone.Info),
                                span(cls := "mp-small", formatInstant(rev.uploadedAt))
                              )
                            )
                          ),
                          div(
                            cls      := "mp-row-xs",
                            flexWrap := "wrap",
                            Button(state.i18n.t("cfg-artwork-preview"))(
                              _.small,
                              onClick.run(state.artworkPreview.open(art, contextTitle = ctxTitle))
                            ),
                            mpbuilder.ui.shared.components.ArtworkComponents.downloadButton(rev, state.blobLinks, lang),
                            mpbuilder.ui.shared.components.ArtworkComponents.copyLinkButton(
                              rev,
                              state.blobLinks,
                              lang,
                              onCopied = state.notifyLinkCopied
                            ), // Demo shortcut: re-upload a corrected press-ready sample file as the next revision.
                            if needsReupload then
                              Button(state.i18n.t("account-artwork-reupload"))(
                                _.primary,
                                _.small,
                                whiteSpace := "normal",
                                onClick.run(
                                  replaceZone.pick(
                                    mpbuilder.ui.shared.components.ArtworkComponents
                                      .demoPrintReadyFile(comp.key, expectedTrim)
                                  )
                                )
                              )
                            else UI.empty
                          )
                        ),
                        noteOpt.fold(UI.empty)(note => Alert(Tone.Warning, note)()(using state.i18n)),
                        if canUploadOrReplace then
                          mpbuilder.ui.shared.components.ArtworkComponents.dropZone(
                            zoneId = s"acct-replace-${order.id.value}-$lineIdx-${comp.key.value}",
                            expectedTrim = expectedTrim,
                            componentKey = comp.key,
                            lang = lang,
                            upload = replaceZone,
                            i18n = state.i18n,
                            titleOpt = Some(
                              if isCs then s"Nahradit tisková data (${comp.key.value})"
                              else s"Replace artwork (${comp.key.value})"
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
                          i18n = state.i18n,
                          upload = state.orderUploads.zone(
                            OrderArtworkSlot.Line(access, lineIdx, comp.key, expectedTrim, expectedPages)
                          ),
                          titleOpt = Some(
                            if isCs then s"Nahrát tisková data pro ${comp.key.value}"
                            else s"Upload print artwork for ${comp.key.value}"
                          ),
                          compact = true,
                          showDemoQuickAttach = true
                        )
                      else
                        div(
                          flexDirection.row,
                          alignItems      := "center",
                          gap             := "8px",
                          padding         := "8px 10px",
                          borderRadius    := "8px",
                          backgroundColor := surfaceAlt,
                          border          := s"1px solid ${Palette.edge}",
                          fontSize        := "12px",
                          color           := inkMuted,
                          span(state.i18n.t("account-artwork-no-files"))
                        )
                }
              )
            )
          }
        )
      )
    )

  /** How to pay the order whose payment the customer has opened: bank transfer with a QR code, invoice or card. Once
    * per page.
    */
  def paymentDialog(state: StorefrontState)(using i18n: AppI18n[Language]): UI =
    Dialog(
      "order-payment",
      i18n.t("account-payment-modal-title"),
      state.paymentModal.map(_.isDefined),
      state.closePaymentInstructions
    )(
      _.subtitle <-- state.paymentModal.combineLatest(i18n.language).map {
        case (Some((order, _)), lang) =>
          s"${order.orderNumber.value} · ${formatMoney(order.totals.grandTotalGross, order.totals.currency, lang)}"
        case (None, _) => ""
      },
      _.body(state.paymentModal.combineLatest(i18n.language).render {
        case (Some((_, instructions)), lang) => paymentInstructions(instructions, lang)
        case (None, _)                       => UI.empty
      }),
      _.footer(Button(i18n.t("action-close"))(_.primary, onClick.run(state.closePaymentInstructions)))
    )

  /** Shown after an order is placed, too. */
  def paymentInstructions(instructions: PaymentInstructions, lang: Language)(using
      i18n: AppI18n[Language]
  ): UI = instructions match
    case PaymentInstructions.BankTransferQR(iban, bic, holder, symbol, amount, currency, qrPayload) =>
      div(
        cls := "mp-pay-transfer",
        div(
          cls := "mp-pay-qr",
          QrCodeVisual(qrPayload, 160),
          span(cls := "mp-small", i18n.t("confirm-qr-title"))
        ),
        Facts()(
          Fact(i18n.t("confirm-iban"))(iban.value),
          bic.fold(UI.empty)(code => Fact(i18n.t("confirm-bic"))(code.value)),
          Fact(i18n.t("confirm-holder"))(holder.value),
          Fact(i18n.t("confirm-vs"))(symbol.value),
          Fact(i18n.t("confirm-amount"))(formatMoney(amount, currency, lang)),
          Fact(i18n.t("confirm-qr-payload"))(code(cls := "mp-pay-code", qrPayload))
        )
      )
    case PaymentInstructions.InvoiceScheduled(dueDays, invoice) =>
      Alert(Tone.Success, i18n.t("confirm-invoice-title"))(
        _.text <-- i18n.t("confirm-invoice-desc", Map("ref" -> invoice.value, "days" -> dueDays.toString))
      )
    case PaymentInstructions.CardPending(checkoutUrl, message) =>
      val pay = checkoutUrl.filter(_.trim.nonEmpty).map { url =>
        Button(i18n.t("confirm-card-pay"))(_.primary, _.small, _.icon := Icons.Icon.CreditCard, _.href := url)
      }
      Alert(Tone.Info, i18n.t("confirm-card-title"))(_.text := message, _.action(pay.toList*))

  def formatAddress(a: Address): String =
    s"${a.street.value}, ${a.postalCode.value} ${a.city.value}, ${a.countryCode.value}"
