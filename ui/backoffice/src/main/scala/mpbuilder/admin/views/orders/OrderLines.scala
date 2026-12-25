package mpbuilder.admin.views.orders

import com.raquo.laminar.api.L.{Button as _, *}
import mpbuilder.admin.state.BackofficeState
import mpbuilder.admin.state.StaffIssue.refuse
import mpbuilder.artwork.{ArtworkOwner, ArtworkStatus, ArtworkSubmissionView}
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.{Button, FormLayout, Icons, NumberField, SelectField, TextArea}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.{Field, Form}
import mpbuilder.ui.shared.components.LineSpecFormat
import mpbuilder.ui.shared.form.DomainRules
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.shared.components.CommonComponents.*
import zio.*

/** The lines of an order: specification, price breakdown and an inline editor. A card belongs to its line, so an order
  * refresh neither closes a breakdown nor disturbs an editor.
  */
private[views] final class OrderLines(state: BackofficeState, order: Signal[OrderView], canIntake: Signal[Boolean]):
  import OrderLines.*

  private given i18n: AppI18n[Language] = state.i18n

  private val canEdit: Signal[Boolean] =
    order.combineWithFn(canIntake)((ord, intake) => intake && isEditable(ord)).distinct

  /** Edits the quantity, speed and specification note of one line. */
  final class Editor(orderId: OrderId, line: OrderLine, number: Int, close: UIO[Unit]):
    private val id = s"order-line-$number"

    val quantity: Field[String, Quantity] =
      Field(s"$id-quantity", line.runQuantity.value.toString, DomainRules.quantity())
    val copies: Field[String, Quantity]   = Field(s"$id-copies", line.copies.value.toString, DomainRules.quantity())
    val speed: VarRef[ManufacturingSpeed] = VarRef(line.speed)
    val note: Field[String, String]       = Field.text(s"$id-note", line.specNote.getOrElse(""))
    val form: Form                        = Form(quantity, copies, note)

    val save: UIO[Unit] = form.submit(
      for
        run  <- quantity.result
        sets <- copies.result
        text <- note.result
      yield EditOrderLineCmd(
        orderId = orderId,
        lineId = line.lineId,
        runQuantity = Some(run),
        copies = Some(sets),
        speed = Some(speed.now()),
        specNote = Some(Option.when(text.nonEmpty)(text))
      )
    )(state.editOrderLine(_).foldZIO(form.refuse, _ => close))

    lazy val ui: HtmlElement =
      div(
        padding         := "12px",
        borderRadius    := "10px",
        backgroundColor := surface,
        border          := s"1px solid ${brandBorder}",
        FormLayout.form(save)(
          FormLayout.grid(3)(
            NumberField(quantity).label(i18n.t("adm-od-line-quantity")).required.min(BigDecimal(1)).ui,
            NumberField(copies).label(i18n.t("adm-od-line-copies")).required.min(BigDecimal(1)).ui,
            SelectField
              .of(speed, s"$id-speed", ManufacturingSpeed.values.toSeq)(s => i18n.language.map(speedLabel(s, _)))
              .label(i18n.t("adm-od-line-speed"))
              .ui
          ),
          TextArea(note)
            .label(i18n.t("adm-od-line-spec-note"))
            .placeholder(i18n.t("adm-od-line-spec-example"))
            .rows(3)
            .ui,
          FormLayout.issue(form.issue),
          FormLayout.actions(
            Button.submit(i18n.t("adm-cat-save")).primary.small.loading(form.busy).ui,
            Button(i18n.t("adm-cat-cancel"), close).ghost.small.ui
          )
        )
      )

  val ui: HtmlElement =
    div(
      stackSm,
      div(
        rowBetween,
        h2(sectionTitle, margin := "0", child.text <-- i18n.t("adm-od-lines-card")),
        child <-- order.map(_.lines.size).distinct.map(count => badge(count.toString, BadgeTone.Neutral))
      ),
      div(
        stackSm,
        children <-- order
          .map(_.lines.toList.zipWithIndex)
          .distinct
          .split(_._1.lineId)((_, _, line) => card(line.map(_._1).distinct, line.map(_._2).distinct))
      )
    )

  private def card(line: Signal[OrderLine], index: Signal[Int]): HtmlElement =
    val expanded = VarRef(false)
    val editor   = VarRef(Option.empty[Editor])

    def toggleEditor: UIO[Unit] = editor.get.flatMap {
      case Some(_) => editor.set(None)
      case None    =>
        for
          ord    <- order.current
          ln     <- line.current
          number <- index.current
          form = Editor(ord.id, ln, number + 1, editor.set(None))
          _ <- editor.set(Some(form)) *> form.quantity.focus
        yield ()
    }

    div(
      flexDirection.column,
      gap             := "10px",
      padding         := "14px",
      borderRadius    := "12px",
      backgroundColor := surfaceAlt,
      border          := s"1px solid ${Palette.edge}",
      div(
        rowBetween,
        flexWrap := "wrap",
        child <-- line.combineWithFn(index, order, state.selectedOrderArtwork.signal, i18n.language)(headline),
        div(
          rowSm,
          span(
            fontWeight := "800",
            fontSize   := "15px",
            color      := ink,
            child.text <-- line.combineWithFn(i18n.language)((ln, lang) =>
              formatMoney(ln.lineGrossTotal, ln.price.currency, lang)
            )
          ),
          button(
            typ := "button",
            cls := "mp-btn mp-btn-ghost mp-btn-sm",
            aria.expanded <-- expanded,
            onClick.run(expanded.update(!_)),
            child <-- expanded.map(open => Icons(if open then Icon.ChevronDown else Icon.ChevronRight, 15)),
            span(child.text <-- i18n.t("adm-od-line-breakdown"))
          ),
          Button(i18n.t("adm-od-line-edit"), toggleEditor).small
            .mods(hidden <-- canEdit.map(!_), aria.expanded <-- editor.mapDistinct(_.isDefined))
            .ui
        )
      ),
      child <-- line.combineWithFn(i18n.language)(specification),
      child.maybe <-- expanded.signal.combineWithFn(line, i18n.language)((open, ln, lang) =>
        Option.when(open)(breakdown(ln, lang))
      ),
      child.maybe <-- editor.signal.combineWithFn(canEdit)((open, allowed) => open.filter(_ => allowed).map(_.ui))
    )

  private def headline(
      ln: OrderLine,
      index: Int,
      ord: OrderView,
      artworks: List[ArtworkSubmissionView],
      lang: Language
  ): HtmlElement =
    val isCs                   = lang == Language.Cs
    val lineArts               = artworks.filter(_.owner == ArtworkOwner.OrderLineRef(ord.id, index))
    val lineArtworkBadge: Node =
      if lineArts.isEmpty then reactiveBadge(i18n.t("adm-od-artwork-missing-badge"), BadgeTone.Rose)
      else if lineArts.forall(_.status.isInstanceOf[ArtworkStatus.OperatorApproved]) then
        badge(
          if isCs then s"✓ Data schválena (${lineArts.size})"
          else s"✓ Artwork Approved (${lineArts.size})",
          BadgeTone.Emerald
        )
      else
        badge(
          if isCs then s"⚠ Data ke kontrole (${lineArts.size})"
          else s"⚠ Artwork Review (${lineArts.size})",
          BadgeTone.Amber
        )
    div(
      rowSm,
      flexWrap := "wrap",
      span(
        fontWeight := "800",
        fontSize   := "15px",
        color      := ink,
        s"#${index + 1} ${ln.product.categoryName(lang)}"
      ),
      badge(s"${ln.runQuantity.value} ${if isCs then "ks" else "pcs"} × ${ln.copies.value}", BadgeTone.Brand),
      badge(
        speedLabel(ln.speed, lang),
        if ln.speed == ManufacturingSpeed.Express then BadgeTone.Rose else BadgeTone.Neutral
      ),
      lineArtworkBadge,
      span(smallText, s"⏱ ${formatInstant(ln.estimatedDeadline(ord.placedAt))}")
    )

  private def specification(ln: OrderLine, lang: Language): HtmlElement =
    val isCs = lang == Language.Cs
    div(
      flexDirection.column,
      gap := "10px",
      // Full technical specification per component
      div(
        stackXs,
        ln.product.components.toList.map { comp =>
          div(
            flexDirection.column,
            gap             := "2px",
            padding         := "8px 10px",
            borderRadius    := "8px",
            backgroundColor := surface,
            border          := s"1px solid ${Palette.edge}",
            div(
              rowWrap,
              span(
                fontWeight := "700",
                fontSize   := "12px",
                color      := ink,
                s"${comp.key.value}: ${comp.materialName(lang)}"
              ),
              comp.printingMethodId
                .map(pm => badge(pm.value, BadgeTone.Neutral))
                .getOrElse(emptyNode),
              comp.inkNotation.map(inkN => badge(inkN, BadgeTone.Brand)).getOrElse(emptyNode)
            ),
            span(
              smallText,
              s"${if isCs then "Čistý rozměr" else "Finished"}: ${formatDimension(comp.finishedSize)} · " +
                s"${if isCs then "Rozložený" else "Flat"}: ${formatDimension(comp.flatSize)} · " +
                s"${comp.sheetsUsed} ${if isCs then "archů" else "sheets"}"
            ),
            LineSpecFormat.componentFinishes(comp, lang) match
              case Nil      => emptyNode
              case finishes =>
                span(
                  cls := "mp-od-line-finishes",
                  smallText,
                  s"${if isCs then "Zušlechtění" else "Finishes"}: ${finishes.mkString(" · ")}"
                )
          )
        }
      ),

      // Ordered physical spec (orientation, bleed, binding, delivery format, …)
      div(
        cls := "mp-od-line-spec",
        rowWrap,
        gap := "6px",
        LineSpecFormat.specRows(ln.product.specs, lang).map { case (label, value) =>
          span(
            fontSize        := "12px",
            color           := ink,
            padding         := "3px 8px",
            borderRadius    := "6px",
            backgroundColor := surface,
            border          := s"1px solid ${Palette.edge}",
            s"$label: $value"
          )
        }
      ),

      // Product summary & plain-text staff specification note
      ln.product.summaryNotes.map(n => div(smallText, n)).getOrElse(emptyNode),
      ln.productionNote match {
        case Some(cn) =>
          div(
            cls := "mp-od-customer-note",
            flexDirection.column,
            gap             := "2px",
            padding         := "8px 10px",
            borderRadius    := "8px",
            backgroundColor := amberSoft,
            border          := s"1px solid ${amberBorder}",
            span(
              fontSize   := "11px",
              fontWeight := "800",
              color      := amberInk,
              child.text <-- i18n.t("adm-od-line-customer-note")
            ),
            span(fontSize := "13px", color := ink, whiteSpace := "pre-wrap", cn)
          )
        case None => emptyNode
      },
      ln.specNote match {
        case Some(sn) =>
          div(
            padding         := "8px 10px",
            borderRadius    := "8px",
            backgroundColor := brandSoft,
            border          := s"1px solid ${brandBorder}",
            fontSize        := "12px",
            color           := brandDark,
            s"📝 ${if isCs then "Doplňující specifikace" else "Spec Note"}: $sn"
          )
        case None => emptyNode
      }
    )

  private def breakdown(ln: OrderLine, lang: Language): HtmlElement =
    val isCs = lang == Language.Cs
    div(
      flexDirection.column,
      gap             := "6px",
      padding         := "10px 12px",
      borderRadius    := "10px",
      backgroundColor := surface,
      border          := s"1px solid ${Palette.edge}",
      span(labelStyle, child.text <-- i18n.t("adm-od-line-breakdown")),
      totalRow(
        span(if isCs then "Jednotková cena za sadu (bez DPH)" else "Per-copy Net"),
        formatMoney(ln.price.netAmount, ln.price.currency, lang)
      ),
      totalRow(
        span(s"${if isCs then "DPH za sadu" else "Per-copy VAT"} (${ln.price.taxRate.value}%)"),
        formatMoney(ln.price.taxAmount, ln.price.currency, lang)
      ),
      totalRow(span(if isCs then "Počet sad / kopií" else "Copies"), s"× ${ln.copies.value}"),
      hr(dividerStyle),
      totalRow(
        span(if isCs then "Celkem položka bez DPH" else "Line Net Total"),
        formatMoney(ln.lineNetTotal, ln.price.currency, lang)
      ),
      totalRow(
        span(if isCs then "Celkem DPH" else "Line VAT Total"),
        formatMoney(ln.lineTaxTotal, ln.price.currency, lang)
      ),
      totalRow(
        span(if isCs then "Celkem položka s DPH" else "Line Gross Total"),
        formatMoney(ln.lineGrossTotal, ln.price.currency, lang),
        brand
      ),
      span(
        smallText,
        s"Pricelist: ${ln.price.pricelistId.value} v${ln.price.pricelistVersion.value} · Quote: ${ln.price.quoteId.value}"
      )
    )

private[views] object OrderLines:

  /** Lines can change until production starts. */
  private def isEditable(ord: OrderView): Boolean = ord.status match
    case OrderStatus.Placed | OrderStatus.AwaitingPayment | OrderStatus.Confirmed | OrderStatus.Accepted |
        OrderStatus.OnHold(_) =>
      true
    case _ => false

  /** An amount with its label. */
  def totalRow(labelNode: Node, amountText: String, valueColor: String = ink): HtmlElement =
    div(
      rowBetween,
      fontSize := "13px",
      span(color      := inkSecondary, labelNode),
      span(fontWeight := "700", color := valueColor, amountText)
    )
