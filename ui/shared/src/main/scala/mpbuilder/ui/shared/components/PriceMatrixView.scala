package mpbuilder.ui.shared.components

import com.raquo.laminar.api.L.{Button as _, *, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.kit.components.*

enum PriceMatrixStatus:
  case Loading
  case Ready(matrix: PriceMatrix)
  case Failed(error: StorefrontError)

/** Interactive Quantity × ManufacturingSpeed price tier table shared by the Configurator,
  * Calculator Widget, and Product Detail page.
  *
  * Clicking any available `(quantity, speed)` cell immediately applies that run size and speed.
  */
object PriceMatrixView:

  def render(
      status: PriceMatrixStatus,
      selectedQuantity: Quantity,
      selectedSpeed: ManufacturingSpeed,
      i18n: AppI18n[Language],
      lang: Language,
      subtitle: Signal[String],
      onSelect: (Quantity, ManufacturingSpeed) => UIO[Unit],
      speedOptions: List[SpeedTierOption] = Nil
  ): Node =
    status match
      case PriceMatrixStatus.Failed(_)                  => emptyNode
      case PriceMatrixStatus.Ready(m) if m.rows.isEmpty => emptyNode
      case _                                            =>
        div(
          cls := "mp-card mp-price-matrix",
          div(
            rowBetween,
            flexWrap   := "wrap",
            alignItems := "flex-end",
            div(
              stackXs,
              div(
                rowSm,
                span(color              := brand, flexDirection.row, alignItems := "center", Icons(Icon.Percent, 16)),
                h2(sectionTitle, margin := "0", child.text <-- i18n.t("matrix-title"))
              ),
              p(smallText, margin := "0", child.text <-- subtitle)
            ),
            span(smallText, child.text <-- i18n.t("matrix-unit-note"))
          ),
          status match
            case PriceMatrixStatus.Loading =>
              loadingSkeleton(i18n, speedOptions)
            case PriceMatrixStatus.Failed(_) =>
              emptyNode
            case PriceMatrixStatus.Ready(matrix) =>
              renderTable(matrix, selectedQuantity, selectedSpeed, i18n, lang, onSelect, speedOptions)
        )

  /** Renders the price matrix inside a dismissible modal dialog (used by the Configurator). */
  def renderModal(
      status: PriceMatrixStatus,
      selectedQuantity: Quantity,
      selectedSpeed: ManufacturingSpeed,
      i18n: AppI18n[Language],
      lang: Language,
      subtitle: Signal[String],
      onSelect: (Quantity, ManufacturingSpeed) => UIO[Unit],
      onClose: => UIO[Unit],
      speedOptions: List[SpeedTierOption] = Nil
  ): Node =
    div(
      cls := "mp-modal-backdrop",
      onClick.filter(e => e.target == e.currentTarget).run(onClose),
      div(
        cls                := "mp-modal mp-matrix-modal mp-price-matrix",
        role               := "dialog",
        attr("aria-modal") := "true",
        div(
          rowBetween,
          alignItems := "flex-start",
          gap        := "12px",
          div(
            stackXs,
            div(
              rowSm,
              span(color              := brand, flexDirection.row, alignItems := "center", Icons(Icon.Percent, 17)),
              h2(sectionTitle, margin := "0", child.text <-- i18n.t("matrix-title"))
            ),
            p(smallText, margin := "0", child.text <-- subtitle)
          ),
          Button.close(onClose)(using i18n).small.ui
        ),
        div(rowBetween, flexWrap := "wrap", span(smallText, child.text <-- i18n.t("matrix-unit-note"))),
        status match
          case PriceMatrixStatus.Loading =>
            loadingSkeleton(i18n, speedOptions)
          case PriceMatrixStatus.Failed(err) =>
            alertBanner(BadgeTone.Rose, span(child.text <-- i18n.t("cfg-errors-title")), List(err.message))
          case PriceMatrixStatus.Ready(matrix) if matrix.rows.isEmpty =>
            span(mutedText, child.text <-- i18n.t("matrix-unavailable"))
          case PriceMatrixStatus.Ready(matrix) =>
            renderTable(matrix, selectedQuantity, selectedSpeed, i18n, lang, onSelect, speedOptions)
      )
    )

  /** Default matrix shape before the tiers are known: a typical quantity ladder × every production speed. */
  val DefaultMatrixRows: Int = 5
  def defaultMatrixCols: Int = ManufacturingSpeed.values.length

  /** Quantity × speed price matrix placeholder reusing the real grid classes, so the table keeps its footprint. */
  def skeleton(label: Signal[String], rows: Int = DefaultMatrixRows, cols: Int = defaultMatrixCols): Node =
    val r = math.max(1, rows)
    val c = math.max(1, cols)
    LoadingIndicators.region(label, "mp-skel-matrix")(
      div(
        cls := "mp-matrix-scroll",
        div(
          cls := "mp-matrix-grid",
          div(
            cls := "mp-matrix-header",
            div(cls := "mp-matrix-qty-col", LoadingIndicators.block("56px", 12)),
            (1 to c).map(_ => div(cls := "mp-matrix-speed-col", LoadingIndicators.block("64px", 12)))
          ),
          (1 to r).map { _ =>
            div(
              cls := "mp-matrix-row",
              div(cls := "mp-matrix-qty-col", LoadingIndicators.block("64px", 14)),
              (1 to c).map(_ =>
                div(
                  cls := "mp-matrix-speed-col",
                  div(cls := "mp-skel-cell", LoadingIndicators.block("70%", 12), LoadingIndicators.block("50%", 10))
                )
              )
            )
          }
        )
      )
    )

  /** Grid-shaped placeholder: one column per known speed tier (all speeds until the quote lists them). */
  private def loadingSkeleton(i18n: AppI18n[Language], speedOptions: List[SpeedTierOption]): Node =
    skeleton(i18n.t("matrix-loading"), cols = if speedOptions.nonEmpty then speedOptions.size else defaultMatrixCols)

  private def renderTable(
      matrix: PriceMatrix,
      selectedQuantity: Quantity,
      selectedSpeed: ManufacturingSpeed,
      i18n: AppI18n[Language],
      lang: Language,
      onSelect: (Quantity, ManufacturingSpeed) => UIO[Unit],
      speedOptions: List[SpeedTierOption]
  ): Node =
    val isCs       = lang == Language.Cs
    val pcsSuffix  = if isCs then "ks" else "pcs"
    val pcSuffix   = if isCs then "ks" else "pc"
    val optBySpeed = speedOptions.map(o => o.speed -> o).toMap

    div(
      cls := "mp-matrix-scroll",
      div(
        cls        := "mp-matrix-grid mp-num",
        role       := "grid",
        aria.label := (if isCs then "Cenová matice" else "Price matrix"), // Column headers
        div(
          cls  := "mp-matrix-header",
          role := "row",
          div(
            cls  := "mp-matrix-qty-col",
            role := "columnheader",
            span(labelStyle, child.text <-- i18n.t("matrix-col-qty"))
          ),
          matrix.speeds.map { speed =>
            val pctBadge =
              optBySpeed.get(speed).map(_.surchargePercent.setScale(0, BigDecimal.RoundingMode.HALF_UP)) match
                case Some(pct) if pct < 0 => badge(s"$pct%", BadgeTone.Emerald)
                case Some(pct) if pct > 0 => badge(s"+$pct%", BadgeTone.Amber)
                case _                    => emptyNode
            div(
              cls  := "mp-matrix-speed-col",
              role := "columnheader",
              div(
                rowXs,
                justifyContent := "center",
                flexWrap       := "wrap",
                span(labelStyle, speedLabel(speed, lang)),
                pctBadge
              )
            )
          }
        ),
        // Quantity rows
        matrix.rows.map { row =>
          val isSelectedRow = row.quantity == selectedQuantity
          val rowCls        = if isSelectedRow then "mp-matrix-row mp-matrix-row-active" else "mp-matrix-row"
          val cellBySpeed   = row.cells.map(c => c.speed -> c).toMap

          div(
            cls  := rowCls,
            role := "row",
            div(
              cls  := "mp-matrix-qty-col",
              role := "rowheader",
              span(
                fontSize   := "14px",
                fontWeight := "700",
                color      := (if isSelectedRow then brandDark else ink),
                s"${formatQuantity(row.quantity.value, lang)} $pcsSuffix"
              ),
              row.savingsVsSmallestPercent match
                case Some(pct) if pct > BigDecimal(0) =>
                  reactiveBadge(i18n.t("matrix-save-badge", Map("pct" -> pct.toString)), BadgeTone.Emerald)
                case _ =>
                  emptyNode
            ),
            matrix.speeds.map { speed =>
              div(
                cls  := "mp-matrix-speed-col",
                role := "gridcell",
                cellBySpeed.get(speed) match
                  case Some(cell) if cell.available =>
                    val isActive = isSelectedRow && cell.speed == selectedSpeed
                    val btnCls   =
                      if isActive then "mp-matrix-cell-btn mp-matrix-cell-active" else "mp-matrix-cell-btn"
                    val unitCls =
                      if isActive then "mp-matrix-unit mp-matrix-unit-active" else "mp-matrix-unit"
                    button(
                      typ          := "button",
                      cls          := btnCls,
                      aria.pressed := isActive.toString,
                      onClick.run(onSelect(row.quantity, cell.speed)),
                      div(
                        rowXs,
                        justifyContent := "center",
                        if isActive then
                          span(color := brand, flexDirection.row, alignItems := "center", Icons(Icon.Check, 13, 2.5))
                        else emptyNode,
                        span(cls := unitCls, s"${formatMoney(cell.unitNet, matrix.currency, lang)}/$pcSuffix")
                      ),
                      span(cls := "mp-matrix-total", formatMoney(cell.grossTotal, matrix.currency, lang))
                    )
                  case Some(cell) =>
                    button(
                      typ      := "button",
                      cls      := "mp-matrix-cell-btn mp-matrix-cell-disabled",
                      disabled := true,
                      cell.unavailableReason.map(r => dataAttr("tooltip") := r),
                      span(fontSize := "13px", fontWeight := "700", "—"),
                      span(cls      := "mp-matrix-total", child.text <-- i18n.t("matrix-unavailable"))
                    )
                  case None =>
                    button(
                      typ      := "button",
                      cls      := "mp-matrix-cell-btn mp-matrix-cell-disabled",
                      disabled := true,
                      span("—")
                    )
              )
            }
          )
        }
      )
    )
