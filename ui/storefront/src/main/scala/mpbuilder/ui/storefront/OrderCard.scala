package mpbuilder.ui.storefront

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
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

    div(
      flexDirection.column,
      gap          := "12px",
      padding      := "16px",
      borderRadius := "12px",
      border       := s"1px solid ${Palette.borderDefault}",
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
          badge(orderStatusLabel(order.status, lang), statusTone),
          paymentStatusBadge(order.payment.status, lang),
          badge(paymentMethodLabel(order.payment.method, lang), BadgeTone.Neutral)
        ),
        div(
          flexDirection.row,
          alignItems := "center",
          gap        := "10px",
          flexWrap   := "wrap",
          if !order.isPaid && !order.status.isTerminal then
            button(
              cls := "mp-btn mp-btn-secondary mp-btn-sm",
              onClick.run(state.openPaymentInstructions(order, access)),
              state.i18n.t("account-view-payment")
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
        padding         := "8px 12px",
        borderRadius    := "10px",
        backgroundColor := surface,
        border          := s"1px solid ${Palette.borderDefault}",
        orderProgressStepper(order.status, lang)
      ), // Order Lines & Per-Line Print Artwork (upload/replace before acceptance or on changes requested)
      div(
        flexDirection.column,
        gap       := "10px",
        padding   := "10px 0px 0px 0px",
        borderTop := s"1px solid ${Palette.borderDefault}",
        div(
          cls      := "mp-row-between",
          flexWrap := "wrap",
          span(cls := "mp-small", fontWeight := ("800"), state.i18n.t("account-artwork-title")),
          if !order.status.allowsCustomerArtworkUpload then
            badge(
              s"🔒 ${if isCs then "Objednávka přijata — nahrávání uzamčeno" else "Order accepted — uploads locked"}",
              BadgeTone.Neutral
            )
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
              border          := s"1px solid ${Palette.borderDefault}",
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
                        border          := s"1px solid ${Palette.borderDefault}",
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
                                badge(s"${rev.extractedSpecs.resolutionDpi} DPI", BadgeTone.Neutral),
                                badge(rev.extractedSpecs.colorSpace.toString, BadgeTone.Brand),
                                span(cls := "mp-small", formatInstant(rev.uploadedAt))
                              )
                            )
                          ),
                          div(
                            cls      := "mp-row-xs",
                            flexWrap := "wrap",
                            button(
                              cls := "mp-btn mp-btn-secondary mp-btn-sm",
                              onClick.run(state.artworkPreview.open(art, contextTitle = ctxTitle)),
                              state.i18n.t("cfg-artwork-preview")
                            ),
                            mpbuilder.ui.shared.components.ArtworkComponents.downloadButton(rev, state.blobLinks, lang),
                            mpbuilder.ui.shared.components.ArtworkComponents.copyLinkButton(
                              rev,
                              state.blobLinks,
                              lang,
                              onCopied = state.notifyLinkCopied
                            ), // Demo shortcut: re-upload a corrected press-ready sample file as the next revision.
                            if needsReupload then
                              button(
                                cls := "mp-btn mp-btn-primary mp-btn-sm",
                                onClick.run(
                                  replaceZone.pick(
                                    mpbuilder.ui.shared.components.ArtworkComponents
                                      .demoPrintReadyFile(comp.key, expectedTrim)
                                  )
                                ),
                                state.i18n.t("account-artwork-reupload")
                              )
                            else UI.empty
                          )
                        ),
                        (noteOpt match
                          case Some(msg) =>
                            div(
                              padding         := "6px 10px",
                              borderRadius    := "8px",
                              backgroundColor := amberSoft,
                              color           := amberInk,
                              border          := s"1px solid ${amberBorder}",
                              fontSize        := "12px",
                              s"⚠ $msg"
                            )
                          case None => UI.empty
                        ),
                        if canUploadOrReplace then
                          mpbuilder.ui.shared.components.ArtworkComponents.dropZone(
                            zoneId = s"acct-replace-${order.id.value}-$lineIdx-${comp.key.value}",
                            expectedTrim = expectedTrim,
                            componentKey = comp.key,
                            lang = lang,
                            upload = replaceZone,
                            i18n = state.i18n,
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
                          i18n = state.i18n,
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
                        div(
                          flexDirection.row,
                          alignItems      := "center",
                          gap             := "8px",
                          padding         := "8px 10px",
                          borderRadius    := "8px",
                          backgroundColor := surfaceAlt,
                          border          := s"1px solid ${Palette.borderDefault}",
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

  /** Payment instructions of an unpaid order (bank transfer QR, scheduled invoice, pending card). */
  def paymentModal(
      state: StorefrontState,
      order: OrderView,
      instr: PaymentInstructions,
      lang: Language
  ): UI =
    div(
      cls := "mp-modal-backdrop",
      div(
        cls := "mp-modal",
        div(
          cls := "mp-row-between",
          div(
            cls := "mp-stack-xs",
            h3(
              margin     := "0px",
              fontSize   := "18px",
              fontWeight := ("800"),
              color      := ink,
              state.i18n.t("account-payment-modal-title")
            ),
            span(
              cls := "mp-muted",
              s"${order.orderNumber.value} · ${formatMoney(order.totals.grandTotalGross, order.totals.currency, lang)}"
            )
          ),
          button(
            cls        := "mp-icon-btn mp-icon-btn-sm",
            aria.label := "Close",
            onClick.run(state.closePaymentInstructions),
            Icons(Icons.Icon.Close, 16)
          )
        ),
        (instr match
          case PaymentInstructions.BankTransferQR(iban, bicOpt, holder, vs, amount, cur, qrPayload) =>
            div(
              cls := "mp-stack-md",
              div(
                flexDirection.row,
                flexWrap   := "wrap",
                gap        := "16px",
                alignItems := "center",
                QrCodeVisual(qrPayload, 148),
                div(
                  cls      := "mp-stack-xs",
                  flexGrow := "1",
                  profileField(if lang == Language.Cs then "IBAN" else "IBAN", iban.value),
                  bicOpt.fold(UI.empty: UI)(b => profileField("BIC / SWIFT", b.value)),
                  profileField(if lang == Language.Cs then "Majitel účtu" else "Account Holder", holder.value),
                  profileField(if lang == Language.Cs then "Variabilní symbol" else "Variable Symbol", vs.value),
                  profileField(if lang == Language.Cs then "Částka" else "Amount Due", formatMoney(amount, cur, lang))
                )
              ),
              div(
                padding         := "8px 10px",
                borderRadius    := "8px",
                backgroundColor := surfaceAlt,
                fontSize        := "11px",
                color           := inkSecondary,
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
            )
        ),
        div(
          flexDirection.row,
          justifyContent := "flex-end",
          button(
            cls := "mp-btn mp-btn-primary mp-btn-sm",
            onClick.run(state.closePaymentInstructions),
            state.i18n.t("account-close")
          )
        )
      )
    )

  def formatAddress(a: Address): String =
    s"${a.street.value}, ${a.postalCode.value} ${a.city.value}, ${a.countryCode.value}"

  def profileField(title: String, value: String): UI =
    div(
      cls := "mp-field",
      span(cls      := "mp-small", fontWeight := ("700"), title),
      span(fontSize := "14px", fontWeight     := ("600"), color := ink, value)
    )
