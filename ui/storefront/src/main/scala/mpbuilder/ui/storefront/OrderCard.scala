package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.{Button as _, TextArea as _, *, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.artwork.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.storefront.OrderAccess
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.{Button, QrCodeVisual}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.shared.components.{ArtworkComponents, LineSpecFormat}
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** A placed order as the customer sees it — shared by the account's order history and a guest order's link page. */
object OrderCard:

  /** One order with its progress, payment, lines, production notes and per-component artwork (upload / replace
    * while allowed). `access` is how the caller reaches the order: their own, or a guest order's link. The card stays
    * mounted while the order is refreshed, so a production note being written survives it.
    */
  def render(
      state: StorefrontState,
      order: Signal[OrderView],
      access: OrderAccess,
      artworks: Signal[List[ArtworkSubmissionView]]
  ): HtmlElement =
    val lang  = state.i18n.language.signal
    val shown = order.distinct
    div(
      flexDirection.column,
      gap             := "12px",
      padding         := "16px",
      borderRadius    := "12px",
      border          := s"1px solid ${Palette.edge}",
      backgroundColor := surfaceAlt,
      child <-- shown.combineWithFn(lang)(header(state, _, access, _)),
      // Order Lines & Per-Line Print Artwork (upload/replace before acceptance or on changes requested)
      div(
        flexDirection.column,
        gap       := "10px",
        padding   := "10px 0 0 0",
        borderTop := s"1px solid ${Palette.edge}",
        div(
          rowBetween,
          flexWrap := "wrap",
          span(smallText, fontWeight := "800", child.text <-- state.i18n.t("account-artwork-title")),
          child.maybe <-- shown
            .map(_.status.allowsCustomerArtworkUpload)
            .distinct
            .combineWithFn(lang)((uploads, language) =>
              Option.when(!uploads)(
                badge(
                  s"🔒 ${
                      if language == Language.Cs then "Objednávka přijata — nahrávání uzamčeno"
                      else "Order accepted — uploads locked"
                    }",
                  BadgeTone.Neutral
                )
              )
            )
        ),
        div(
          stackSm,
          children <-- shown
            .map(_.lines.toList)
            .split(_.lineId)((lineId, _, line) =>
              orderLine(state, shown, access, artworks.distinct, lineId, line.distinct)
            )
        )
      )
    )

  private def header(state: StorefrontState, order: OrderView, access: OrderAccess, lang: Language): HtmlElement =
    val isCs = lang == Language.Cs
    div(
      flexDirection.column,
      gap := "12px", // Top header row: Order number, Stage badge, Decoupled Payment badge, Total + Payment options button
      div(
        rowBetween,
        flexWrap := "wrap",
        div(
          flexDirection.row,
          alignItems := "center",
          gap        := "8px",
          flexWrap   := "wrap",
          span(fontWeight := "800", fontSize := "15px", color := ink, order.orderNumber.value),
          badge(orderStatusLabel(order.status, lang), orderStatusTone(order.status)),
          paymentStatusBadge(order.payment.status, lang),
          badge(paymentMethodLabel(order.payment.method, lang), BadgeTone.Neutral)
        ),
        div(
          flexDirection.row,
          alignItems := "center",
          gap        := "10px",
          flexWrap   := "wrap",
          if !order.isPaid && !order.status.isTerminal then
            Button(state.i18n.t("account-view-payment"), state.openPaymentInstructions(order, access)).small.ui
          else emptyNode,
          span(
            fontWeight := "800",
            fontSize   := "17px",
            color      := ink,
            formatMoney(order.totals.grandTotalGross, order.totals.currency, lang)
          )
        )
      ),

      div(
        rowBetween,
        flexWrap := "wrap",
        span(smallText, formatInstant(order.placedAt)),
        span(
          smallText,
          fontWeight := "600",
          s"${if isCs then "Odhadovaný termín" else "Estimated target"}: ${formatInstant(order.calculatedDeadline)}"
        )
      ),

      // 5-Step Visual Order Progress Bar
      div(
        padding         := "8px 12px",
        borderRadius    := "10px",
        backgroundColor := surface,
        border          := s"1px solid ${Palette.edge}",
        orderProgressStepper(order.status, lang)
      )
    )

  private def orderLine(
      state: StorefrontState,
      order: Signal[OrderView],
      access: OrderAccess,
      artworks: Signal[List[ArtworkSubmissionView]],
      lineId: OrderLineId,
      line: Signal[OrderLine]
  ): HtmlElement =
    val lang = state.i18n.language.signal
    div(
      flexDirection.column,
      gap             := "8px",
      padding         := "12px",
      borderRadius    := "10px",
      backgroundColor := surface,
      border          := s"1px solid ${Palette.edge}",
      child <-- line.combineWithFn(lang)(lineHeader),

      // Customer's production instructions for this line (editable until the order is accepted)
      state.noteEditor.render(
        key = s"${orderKey(access)}-${lineId.value}",
        current = line.map(_.productionNote),
        editable = order.map(_.status.allowsCustomerArtworkUpload),
        i18n = state.i18n,
        onSave = note => state.updateOrderLineProductionNote(access, lineId, note)
      ),

      // Component artwork slots for this order line
      child <-- order.combineWithFn(artworks, lang)(artworkSlots(state, _, access, _, lineId, _))
    )

  private def orderKey(access: OrderAccess): String = access match
    case OrderAccess.Mine(id)  => s"order-${id.value}"
    case OrderAccess.Link(key) => s"order-link-${key.value}"

  private def lineHeader(ln: OrderLine, lang: Language): HtmlElement =
    div(
      rowBetween,
      flexWrap := "wrap",
      div(
        stackXs,
        span(
          fontSize   := "13px",
          fontWeight := "700",
          color      := ink,
          s"${ln.copies.value}× ${ln.product.categoryName(lang)} (${ln.runQuantity.value} pcs, ${speedLabel(ln.speed, lang)})"
        ),
        span(
          smallText,
          ln.product.components.toList
            .map(c => s"${c.materialName(lang)} · ${formatDimension(c.finishedSize)}")
            .mkString(" / ")
        ),
        span(cls := "mp-order-line-spec", smallText, LineSpecFormat.lineSummary(ln.product, lang))
      ),
      span(fontWeight := "700", fontSize := "14px", formatMoney(ln.lineGrossTotal, ln.price.currency, lang))
    )

  private def artworkSlots(
      state: StorefrontState,
      order: OrderView,
      access: OrderAccess,
      artworks: List[ArtworkSubmissionView],
      lineId: OrderLineId,
      lang: Language
  ): HtmlElement =
    val isCs = lang == Language.Cs
    div(
      stackSm,
      order.lines.toList.zipWithIndex.filter(_._1.lineId == lineId).flatMap { case (ln, lineIdx) =>
        val artsByComp = artworks
          .filter(_.owner == ArtworkOwner.OrderLineRef(order.id, lineIdx))
          .map(a => a.componentKey -> a)
          .toMap
        val printableComps = ln.product.components.toList.filter(_.printingMethodId.isDefined)
        val fallbackComps  = if printableComps.nonEmpty then printableComps else ln.product.components.toList.take(1)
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
                stackSm,
                padding         := "10px",
                borderRadius    := "10px",
                backgroundColor := surfaceAlt,
                border          := s"1px solid ${Palette.edge}",
                div(
                  rowBetween,
                  flexWrap := "wrap",
                  div(
                    flexDirection.row,
                    alignItems := "center",
                    gap        := "10px",
                    minWidth   := "0",
                    flexGrow   := 1.0,
                    ArtworkComponents.renderThumbnail(
                      rev,
                      state.blobLinks,
                      sizePx = 48,
                      onClick = Some(() => state.artworkPreview.open(art, contextTitle = ctxTitle))
                    ),
                    div(
                      stackXs,
                      minWidth := "0",
                      div(
                        rowXs,
                        flexWrap := "wrap",
                        span(
                          fontSize   := "13px",
                          fontWeight := "700",
                          color      := ink,
                          s"${rev.file.fileName.value} (v${art.revisionCount})"
                        ),
                        artworkStatusBadge(art.status, lang)
                      ),
                      div(
                        rowXs,
                        flexWrap := "wrap",
                        span(
                          smallText,
                          ArtworkComponents.formatFileSize(rev.file.original.size)
                        ),
                        badge(s"${rev.extractedSpecs.resolutionDpi} DPI", BadgeTone.Neutral),
                        badge(rev.extractedSpecs.colorSpace.toString, BadgeTone.Brand),
                        span(smallText, formatInstant(rev.uploadedAt))
                      )
                    )
                  ),
                  div(
                    rowXs,
                    flexWrap := "wrap",
                    Button(
                      state.i18n.t("cfg-artwork-preview"),
                      state.artworkPreview.open(art, contextTitle = ctxTitle)
                    ).small.ui,
                    ArtworkComponents.downloadButton(rev, state.blobLinks, lang),
                    ArtworkComponents.copyLinkButton(
                      rev,
                      state.blobLinks,
                      lang,
                      onCopied = state.notifyLinkCopied
                    ),
                    // Demo shortcut: re-upload a corrected press-ready sample file as the next revision.
                    if needsReupload then
                      Button(
                        state.i18n.t("account-artwork-reupload"),
                        replaceZone.pick(ArtworkComponents.demoPrintReadyFile(comp.key, expectedTrim))
                      ).primary.small.ui
                    else emptyNode
                  )
                ),
                noteOpt match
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
                  case None => emptyNode,
                if canUploadOrReplace then
                  ArtworkComponents.dropZone(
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
                else emptyNode
              )

            case None =>
              if order.status.allowsCustomerArtworkUpload then
                ArtworkComponents.dropZone(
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
                  border          := s"1px solid ${Palette.edge}",
                  fontSize        := "12px",
                  color           := inkMuted,
                  span(child.text <-- state.i18n.t("account-artwork-no-files"))
                )
        }
      }
    )

  /** Payment instructions of an unpaid order (bank transfer QR, scheduled invoice, pending card). */
  def paymentModal(state: StorefrontState): Mod[HtmlElement] =
    child.maybe <-- state.paymentModal.signal.combineWithFn(state.i18n.language.signal)((open, lang) =>
      open.map((order, instructions) => paymentDialog(state, order, instructions, lang))
    )

  private def paymentDialog(
      state: StorefrontState,
      order: OrderView,
      instr: PaymentInstructions,
      lang: Language
  ): HtmlElement =
    given AppI18n[Language] = state.i18n
    div(
      cls := "mp-modal-backdrop",
      div(
        cls                := "mp-modal",
        role               := "dialog",
        attr("aria-modal") := "true",
        aria.label <-- state.i18n.t("account-payment-modal-title"),
        div(
          rowBetween,
          div(
            stackXs,
            h3(
              margin     := "0",
              fontSize   := "18px",
              fontWeight := "800",
              color      := ink,
              child.text <-- state.i18n.t("account-payment-modal-title")
            ),
            span(
              mutedText,
              s"${order.orderNumber.value} · ${formatMoney(order.totals.grandTotalGross, order.totals.currency, lang)}"
            )
          ),
          Button.close(state.closePaymentInstructions).small.ui
        ),
        instr match
          case PaymentInstructions.BankTransferQR(iban, bicOpt, holder, vs, amount, cur, qrPayload) =>
            div(
              stackMd,
              div(
                flexDirection.row,
                flexWrap   := "wrap",
                gap        := "16px",
                alignItems := "center",
                QrCodeVisual(qrPayload, 148),
                div(
                  stackXs,
                  flexGrow := 1.0,
                  profileField(if lang == Language.Cs then "IBAN" else "IBAN", iban.value),
                  bicOpt.fold(emptyNode: Node)(b => profileField("BIC / SWIFT", b.value)),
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
              span(child.text <-- state.i18n.t("confirm-invoice-title")),
              List(
                if lang == Language.Cs then s"Faktura č. ${ref.value} se splatností $dueDays dní."
                else s"Invoice ${ref.value} scheduled with $dueDays-day net terms."
              )
            )
          case PaymentInstructions.CardPending(_, message) =>
            alertBanner(
              BadgeTone.Brand,
              span(child.text <-- state.i18n.t("confirm-card-title")),
              List(message)
            ),
        div(
          flexDirection.row,
          justifyContent := "flex-end",
          Button(state.i18n.t("account-close"), state.closePaymentInstructions).primary.small.ui
        )
      )
    )

  def formatAddress(a: Address): String =
    s"${a.street.value}, ${a.postalCode.value} ${a.city.value}, ${a.countryCode.value}"

  def profileField(title: String, value: String): Node =
    div(
      cls := "mp-field",
      span(smallText, fontWeight := "700", title),
      span(fontSize              := "14px", fontWeight := "600", color := ink, value)
    )
