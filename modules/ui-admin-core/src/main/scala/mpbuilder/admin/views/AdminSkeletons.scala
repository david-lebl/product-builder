package mpbuilder.admin.views

import kyo.*
import kyo.UI.*
import kyo.Style.*
import mpbuilder.ui.components.LoadingIndicators
import mpbuilder.ui.components.LoadingIndicators.block
import mpbuilder.ui.theme.AppTheme.*
import mpbuilder.ui.theme.AppTheme.Palette.*

/** Shape-matched loading skeletons for Backoffice views, built on [[LoadingIndicators]].
  *
  * Every skeleton wraps its shimmering blocks in a polite live region announcing a translated label to assistive tech
  * while keeping the visual placeholders `aria-hidden`.
  */
object AdminSkeletons:

  private def kpiCardSkeleton: UI =
    div.cssClass("mp-kpi-card")(
      div.style(Style.row.align(Alignment.start).justify(Justification.spaceBetween).gap(10.px))(
        block(62.pct, 12),
        block(32.px, 32, "mp-skel-strong"),
      ),
      block(42.pct, 26, "mp-skel-strong"),
    )

  private def listRowSkeleton: UI =
    div.cssClass("mp-list-row")(
      div.style(Style.row.align(Alignment.center).gap(12.px).flexGrow(1.0).minWidth(0.px))(
        block(34.px, 34, "mp-skel-strong"),
        div.style(stackXs.flexGrow(1.0).minWidth(0.px))(
          block(45.pct, 14, "mp-skel-strong"),
          block(70.pct, 11),
        ),
      ),
      block(84.px, 28, "mp-skel-btn"),
    )

  /** Operations dashboard skeleton matching the 6+3 KPI grids and two-column operational lists. */
  def dashboard(label: Signal[String]): UI =
    LoadingIndicators.region(label)(
      div.style(stackLg.width(100.pct))(
        div.cssClass("mp-kpi-grid")(
          UI.fragment((1 to 6).map(_ => kpiCardSkeleton)*)
        ),
        div.cssClass("mp-kpi-grid")(
          UI.fragment((1 to 3).map(_ => kpiCardSkeleton)*)
        ),
        div.cssClass("mp-admin-split")(
          div.cssClass("mp-admin-split-right")(
            div.cssClass("mp-card")(
              div.style(rowBetween)(block(48.pct, 18, "mp-skel-strong"), block(34.px, 22, "mp-skel-strong")),
              div.style(stackSm)(UI.fragment((1 to 4).map(_ => listRowSkeleton)*)),
            )
          ),
          div.cssClass("mp-admin-split-left")(
            div.cssClass("mp-card")(
              div.style(rowBetween)(block(56.pct, 18, "mp-skel-strong"), block(34.px, 22, "mp-skel-strong")),
              div.style(stackSm)(
                UI.fragment(
                  (1 to 2).map(_ =>
                    div.style(Style.column.gap(8.px).padding(12.px, 14.px).rounded(12.px).bg(surfaceAlt).border(1.px, Palette.border))(
                      block(60.pct, 14, "mp-skel-strong"),
                      block(82.pct, 11),
                      div.style(rowSm)(block(96.px, 28, "mp-skel-btn"), block(72.px, 28, "mp-skel-btn")),
                    )
                  )*
                )
              ),
            )
          ),
        ),
      )
    )

  /** DataTable-shaped skeleton card (search/filter toolbar + header + shimmering rows). */
  def tableCard(label: Signal[String], rows: Int = 6, cols: Int = 5): UI =
    val r = math.max(1, rows)
    val c = math.max(2, cols)
    LoadingIndicators.region(label)(
      div.cssClass("mp-card")(
        div.style(rowBetween.flexWrap(FlexWrap.wrap))(
          block(260.px, 34, "mp-skel-btn"),
          div.style(rowSm)(block(92.px, 28, "mp-skel-btn"), block(92.px, 28, "mp-skel-btn")),
        ),
        div.style(stackXs.width(100.pct).padding(6.px, 0.px))(
          div.style(Style.row.gap(12.px).padding(8.px, 10.px).borderBottom(1.px, Palette.border))(
            UI.fragment((1 to c).map(i => block(if i == 1 then 22.pct else 16.pct, 12))*)
          ),
          UI.fragment(
            (1 to r).map { _ =>
              div.style(Style.row.align(Alignment.center).gap(12.px).padding(11.px, 10.px).borderBottom(1.px, Palette.border))(
                UI.fragment(
                  (1 to c).map { i =>
                    if i == 1 then
                      div.style(stackXs.width(24.pct))(block(78.pct, 13, "mp-skel-strong"), block(58.pct, 10))
                    else
                      block(16.pct, 13)
                  }*
                )
              )
            }*
          ),
        ),
      )
    )

  /** Order detail workspace skeleton (header + action bar + lines/summary/customer cards). */
  def orderDetail(label: Signal[String], embedded: Boolean = false): UI =
    LoadingIndicators.region(label)(
      div.style(stackMd.width(100.pct))(
        div.cssClass("mp-card")(
          div.style(rowBetween.flexWrap(FlexWrap.wrap))(
            div.style(stackXs.flexGrow(1.0))(
              block(220.px, 22, "mp-skel-strong"),
              div.style(rowSm)(block(88.px, 22), block(76.px, 22), block(96.px, 22)),
            ),
            div.style(rowSm)(block(140.px, 32, "mp-skel-btn"), block(84.px, 32, "mp-skel-btn")),
          )
        ),
        if embedded then
          div.style(stackMd)(
            div.cssClass("mp-card")(
              block(42.pct, 16, "mp-skel-strong"),
              div.style(stackSm)(listRowSkeleton, listRowSkeleton),
            ),
            div.cssClass("mp-card")(
              block(36.pct, 16, "mp-skel-strong"),
              block(100.pct, 12),
              block(80.pct, 12),
            ),
          )
        else
          div.cssClass("mp-admin-split")(
            div.cssClass("mp-admin-split-right")(
              div.cssClass("mp-card")(
                block(38.pct, 16, "mp-skel-strong"),
                div.style(stackSm)(listRowSkeleton, listRowSkeleton, listRowSkeleton),
              )
            ),
            div.cssClass("mp-admin-split-left")(
              div.cssClass("mp-card")(
                block(48.pct, 16, "mp-skel-strong"),
                block(90.pct, 12),
                block(72.pct, 12),
                block(64.pct, 12),
              )
            ),
          ),
      )
    )

  /** Artwork list skeleton (thumbnail + file metadata + action buttons). */
  def artworkList(label: Signal[String], count: Int = 2): UI =
    LoadingIndicators.region(label)(
      div.style(stackSm.width(100.pct))(
        UI.fragment(
          (1 to math.max(1, count)).map { _ =>
            div.style(rowBetween.flexWrap(FlexWrap.wrap).padding(12.px, 14.px).rounded(12.px).bg(surfaceAlt).border(1.px, Palette.border))(
              div.style(Style.row.align(Alignment.center).gap(12.px).flexGrow(1.0).minWidth(0.px))(
                block(52.px, 52, "mp-skel-strong"),
                div.style(stackXs.flexGrow(1.0).minWidth(0.px))(
                  block(46.pct, 14, "mp-skel-strong"),
                  block(68.pct, 11),
                ),
              ),
              div.style(rowSm)(block(76.px, 28, "mp-skel-btn"), block(76.px, 28, "mp-skel-btn")),
            )
          }*
        )
      )
    )

  /** Form card skeleton (for the Margin Simulator or settings forms while catalog/settings load). */
  def formCard(label: Signal[String], fields: Int = 4): UI =
    LoadingIndicators.region(label)(
      div.cssClass("mp-card")(
        block(34.pct, 18, "mp-skel-strong"),
        div.cssClass("mp-field-row")(
          UI.fragment(
            (1 to math.max(1, fields)).map { _ =>
              div.cssClass("mp-field")(
                block(44.pct, 11),
                block(100.pct, 36, "mp-skel-btn"),
              )
            }*
          )
        ),
        block(132.px, 36, "mp-skel-btn"),
      )
    )

  /** Stacked list card skeleton (for staff directory, pickup locations, couriers, bank accounts). */
  def cardList(label: Signal[String], count: Int = 3): UI =
    LoadingIndicators.region(label)(
      div.cssClass("mp-card")(
        block(36.pct, 18, "mp-skel-strong"),
        div.style(stackSm)(UI.fragment((1 to math.max(1, count)).map(_ => listRowSkeleton)*)),
      )
    )

  /** KPI stat strip skeleton (for the Margin Simulator result panel while calculating). */
  def kpiStrip(label: Signal[String], count: Int = 5): UI =
    LoadingIndicators.region(label)(
      div.cssClass("mp-card")(
        div.style(rowBetween)(block(42.pct, 18, "mp-skel-strong"), block(88.px, 24, "mp-skel-strong")),
        div.cssClass("mp-kpi-grid")(
          UI.fragment((1 to math.max(1, count)).map(_ => kpiCardSkeleton)*)
        ),
      )
    )
