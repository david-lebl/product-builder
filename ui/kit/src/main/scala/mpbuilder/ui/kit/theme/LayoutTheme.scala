package mpbuilder.ui.kit.theme

/** CSS of the layout, navigation and data (`Card`, `Tabs`, `DataTable`, dates, …); part of `KitTheme.css`. */
object LayoutTheme:

  private val cards: String =
    """.mp-card { flex-direction: column; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border); border-radius: 16px; padding: 20px; gap: 14px; box-shadow: 0 1px 2px 0 var(--mp-shadow-sm); }
      |.mp-card-section { width: 100%; min-width: 0; gap: 12px; padding: 14px 16px; border: 1px solid var(--mp-border); border-radius: 14px; background-color: var(--mp-surface); }
      |.mp-card.mp-card-tight { padding: 14px 16px; gap: 10px; }
      |.mp-card-section.mp-card-tight { padding: 10px 12px; gap: 8px; }
      |.mp-card-active { border-color: var(--mp-brand-border); box-shadow: 0 0 0 3px var(--mp-brand-soft); }
      |.mp-card-head { flex-direction: row; flex-wrap: wrap; align-items: center; gap: 8px 10px; }
      |.mp-card-icon { justify-content: center; width: 28px; height: 28px; flex-shrink: 0; border-radius: 8px; background-color: var(--mp-brand-soft); color: var(--mp-brand); }
      |.mp-card-names { flex: 1 1 0; min-width: min(110px, 100%); gap: 3px; }
      |.mp-card-title { font-size: 18px; font-weight: 700; letter-spacing: -0.2px; line-height: 1.3; color: var(--mp-ink); }
      |.mp-card-section > .mp-card-head .mp-card-title { font-size: 14px; font-weight: 800; letter-spacing: 0; }
      |.mp-card-note { font-size: 13px; line-height: 1.5; color: var(--mp-ink-muted); }
      |.mp-card-actions { flex-direction: row; flex-wrap: wrap; align-items: center; gap: 6px; }
      |.mp-card-foot { flex-direction: row; flex-wrap: wrap; align-items: center; gap: 10px; padding-top: 14px; border-top: 1px solid var(--mp-border); }
      |.mp-kpi-row { flex-direction: row; flex-wrap: wrap; gap: 14px; width: 100%; }
      |.mp-kpi { display: flex; flex-direction: column; align-items: stretch; flex: 1 1 160px; min-width: 0; gap: 10px; padding: 16px 18px; border: 1px solid var(--mp-border); border-radius: 16px; background-color: var(--mp-surface); color: var(--mp-ink); font-family: inherit; text-align: left; box-shadow: 0 1px 2px 0 var(--mp-shadow-sm); transition: all 160ms ease-out; }
      |a.mp-kpi, button.mp-kpi { cursor: pointer; }
      |a.mp-kpi:hover, button.mp-kpi:hover { border-color: var(--mp-brand-border); transform: translate(0, -2px); box-shadow: 0 12px 24px -10px var(--mp-shadow-md); }
      |.mp-kpi-head { align-items: flex-start; justify-content: space-between; gap: 10px; }
      |.mp-kpi-label { font-size: 12px; font-weight: 600; line-height: 1.35; color: var(--mp-ink-secondary); }
      |.mp-kpi-glyph { justify-content: center; width: 34px; height: 34px; flex-shrink: 0; border-radius: 10px; background-color: var(--tone-soft); color: var(--tone); }
      |.mp-kpi-number { font-size: 28px; font-weight: 800; letter-spacing: -0.6px; line-height: 1.05; font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }
      |.mp-kpi.mp-tone-danger .mp-kpi-number { color: var(--tone); }
      |.mp-kpi-hint { font-size: 12px; line-height: 1.4; color: var(--mp-ink-muted); }
      |.mp-kpi-sm { flex-basis: 130px; gap: 4px; padding: 10px 12px; border-radius: 12px; }
      |.mp-kpi-sm > .mp-kpi-number { font-size: 17px; letter-spacing: -0.2px; line-height: 1.3; }
      |.mp-empty { flex-direction: column; align-items: center; justify-content: center; text-align: center; gap: 10px; padding: 48px 24px; border-radius: 18px; background-color: var(--mp-surface); border-width: 1px; border-style: dashed; border-color: var(--mp-border-strong); }
      |.mp-empty-compact { gap: 8px; padding: 22px 16px; border-color: transparent; background-color: transparent; }
      |.mp-empty-icon { flex-direction: row; align-items: center; justify-content: center; width: 52px; height: 52px; border-radius: 16px; background-color: var(--mp-brand-soft); color: var(--mp-brand); }
      |.mp-empty-compact .mp-empty-icon { width: 40px; height: 40px; border-radius: 12px; }
      |.mp-empty-title { margin-top: 4px; font-size: 17px; font-weight: 700; color: var(--mp-ink); }
      |.mp-empty-compact .mp-empty-title { margin-top: 0; font-size: 14px; }
      |.mp-empty-text { max-width: 420px; font-size: 14px; line-height: 1.55; color: var(--mp-ink-muted); }
      |.mp-empty-compact .mp-empty-text { font-size: 13px; }
      |.mp-error-state { border-color: var(--mp-rose-border); }
      |.mp-error-state.mp-empty-compact { border-color: transparent; }
      |.mp-error-state > .mp-empty-icon { background-color: var(--mp-rose-soft); color: var(--mp-rose); }
      |.mp-error-detail { display: block; max-width: min(520px, 100%); padding: 6px 10px; border-radius: 8px; background-color: var(--mp-surface-alt); color: var(--mp-ink-secondary); font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: 12px; line-height: 1.5; overflow-wrap: anywhere; user-select: text; }
      |""".stripMargin

  private val small: String =
    """.mp-badge { display: inline-flex; align-items: center; gap: 5px; width: fit-content; padding: 3px 9px; border: 1px solid var(--tone-border); border-radius: 999px; background-color: var(--tone-soft); color: var(--tone-ink); font-size: 12px; font-weight: 600; line-height: 1.2; }
      |.mp-badge-sm { padding: 1px 7px; font-size: 11px; gap: 4px; }
      |.mp-count { justify-content: center; min-width: 20px; padding: 2px 6px; border-radius: 999px; background-color: var(--tone-soft); color: var(--tone-ink); font-size: 11px; font-weight: 700; line-height: 1.3; font-variant-numeric: tabular-nums; }
      |.mp-avatar { flex-direction: row; align-items: center; justify-content: center; width: 32px; height: 32px; flex-shrink: 0; overflow: hidden; border-radius: 999px; background: linear-gradient(to bottom right, #4F46E5 0%, #7C3AED 100%); color: #ffffff; font-size: 12px; font-weight: 800; letter-spacing: 0.3px; line-height: 1; }
      |.mp-avatar-sm { width: 24px; height: 24px; font-size: 10px; }
      |.mp-avatar-lg { width: 40px; height: 40px; font-size: 14px; }
      |.mp-avatar-img { display: block; width: 100%; height: 100%; object-fit: cover; }
      |.mp-facts { display: grid; grid-template-columns: repeat(auto-fill, minmax(min(100%, max(140px, (100% - (var(--cols) - 1) * 16px) / var(--cols))), 1fr)); gap: 12px 16px; width: 100%; margin: 0; }
      |.mp-fact { gap: 2px; min-width: 0; }
      |.mp-fact > dt { font-size: 12px; font-weight: 700; line-height: 1.4; color: var(--mp-ink-muted); }
      |.mp-fact > dd { margin: 0; font-size: 14px; line-height: 1.45; color: var(--mp-ink); overflow-wrap: anywhere; }
      |.mp-facts-inline { gap: 6px 24px; }
      |.mp-facts-inline > .mp-fact { flex-direction: row; align-items: baseline; justify-content: space-between; gap: 12px; }
      |.mp-facts-inline > .mp-fact > dt { font-size: 13px; font-weight: 500; color: var(--mp-ink-secondary); }
      |.mp-facts-inline > .mp-fact > dd { font-size: 13px; font-weight: 700; text-align: right; }
      |""".stripMargin

  private val navigation: String =
    """.mp-tabs { flex-direction: row; flex-wrap: wrap; align-items: flex-end; gap: 4px; width: 100%; border-width: 0 0 1px 0; border-style: solid; border-color: transparent transparent var(--mp-border-strong) transparent; }
      |.mp-tabs-sm { gap: 2px; border-color: transparent transparent var(--mp-border) transparent; }
      |.mp-tab { flex-direction: row; align-items: center; gap: 7px; padding: 9px 15px; border-radius: 8px 8px 0 0; background-color: transparent; color: var(--mp-ink-secondary); font-family: inherit; font-size: 13px; font-weight: 600; border-style: solid; border-width: 0 0 2px 0; border-color: transparent; margin: 0 0 -1px 0; cursor: pointer; transition: all 140ms ease-out; }
      |.mp-tab:hover { background-color: var(--mp-surface-hover); color: var(--mp-ink); }
      |.mp-tab-sm { padding: 7px 12px; font-size: 12px; gap: 5px; }
      |.mp-tab[aria-selected="true"] { background-color: var(--mp-brand-soft); color: var(--mp-brand-ink); font-weight: 700; border-color: transparent transparent var(--mp-brand) transparent; }
      |.mp-tab > .mp-count { margin: -3px 0; }
      |.mp-tab:focus-visible { box-shadow: 0 0 0 3px var(--mp-focus-ring); border-color: var(--mp-brand); }
      |.mp-tabs-box { width: 100%; gap: 16px; }
      |.mp-acc { width: 100%; border: 1px solid var(--mp-border); border-radius: 14px; background-color: var(--mp-surface); overflow: hidden; }
      |.mp-fold { width: 100%; border: 1px solid var(--mp-border); border-radius: 14px; background-color: var(--mp-surface); }
      |.mp-acc > .mp-fold { border: 0 none transparent; border-radius: 0; }
      |.mp-acc > .mp-fold + .mp-fold { border-top: 1px solid var(--mp-border); }
      |.mp-fold-title { display: flex; align-items: center; gap: 10px; padding: 12px 16px; border-radius: inherit; font-size: 14px; font-weight: 700; color: var(--mp-ink); cursor: pointer; list-style: none; }
      |.mp-fold-title::-webkit-details-marker { display: none; }
      |.mp-fold-title:hover { background-color: var(--mp-surface-alt); }
      |.mp-fold-title:focus-visible { outline: none; box-shadow: inset 0 0 0 3px var(--mp-focus-ring); }
      |.mp-fold-name { flex: 1 1 0; min-width: 0; }
      |.mp-fold-chevron { flex-shrink: 0; color: var(--mp-ink-muted); transition: transform 160ms ease-out; }
      |.mp-fold[open] > .mp-fold-title .mp-fold-chevron { transform: rotate(180deg); }
      |.mp-fold-body { gap: 12px; padding: 4px 16px 16px; font-size: 14px; line-height: 1.55; color: var(--mp-ink-secondary); }
      |.mp-crumbs { width: 100%; font-size: 13px; }
      |.mp-crumbs-list { flex-direction: row; flex-wrap: wrap; align-items: center; gap: 4px 8px; }
      |.mp-crumb { gap: 8px; min-width: 0; color: var(--mp-ink-muted); }
      |.mp-crumb-link { padding: 2px 0; border: 0 none transparent; background-color: transparent; color: var(--mp-ink-secondary); font-family: inherit; font-size: 13px; font-weight: 600; cursor: pointer; }
      |.mp-crumb-link:hover { color: var(--mp-brand); text-decoration: underline; }
      |.mp-crumb-here { color: var(--mp-ink); font-weight: 600; }
      |""".stripMargin

  /** Steps below each other. */
  private def stacked(steps: String): String =
    s"""$steps { flex-direction: column; gap: 0; }
       |$steps > .mp-step { flex: none; flex-direction: row; align-items: flex-start; gap: 12px; min-height: 48px; padding-bottom: 12px; text-align: left; }
       |$steps > .mp-step:last-child { min-height: 0; padding-bottom: 0; }
       |$steps > .mp-step:not(:first-child)::before { display: none; }
       |$steps > .mp-step:not(:last-child)::after { content: ""; position: absolute; top: 24px; bottom: 0; left: 11px; width: 2px; background-color: var(--mp-border); }
       |$steps > .mp-step-done:not(:last-child)::after { background-color: var(--mp-emerald); }
       |$steps > .mp-step > .mp-step-text { align-items: flex-start; padding-top: 3px; }
       |$steps > .mp-step .mp-step-name { font-size: 13px; }
       |""".stripMargin

  private val steps: String =
    """.mp-steps { flex-direction: row; align-items: flex-start; width: 100%; }
      |.mp-step { position: relative; flex-direction: column; flex: 1 1 0; min-width: 0; gap: 6px; text-align: center; }
      |.mp-step:not(:first-child)::before { content: ""; position: absolute; top: 11px; right: calc(50% + 16px); left: calc(-50% + 16px); height: 2px; background-color: var(--mp-emerald); }
      |.mp-step-upcoming:not(:first-child)::before { background-color: var(--mp-border); }
      |.mp-step-dot { justify-content: center; width: 24px; height: 24px; flex-shrink: 0; border: 2px solid var(--tone); border-radius: 999px; background-color: var(--tone); color: #ffffff; font-size: 11px; font-weight: 800; }
      |.mp-step-upcoming > .mp-step-dot { border-color: var(--mp-border-strong); background-color: var(--mp-surface); color: var(--mp-ink-muted); }
      |.mp-step-text { align-items: center; gap: 2px; min-width: 0; padding: 0 4px; }
      |.mp-step-name { font-size: 12px; font-weight: 700; line-height: 1.3; color: var(--tone-ink); }
      |.mp-step-upcoming .mp-step-name { font-weight: 500; color: var(--mp-ink-muted); }
      |.mp-step-note { font-size: 12px; line-height: 1.4; color: var(--mp-ink-muted); }
      |""".stripMargin + stacked(".mp-steps-vertical")

  private val tables: String =
    """.mp-dt-root { flex-direction: column; width: 100%; gap: 12px; }
      |.mp-dt-header-top { flex-direction: row; align-items: center; justify-content: space-between; gap: 14px; width: 100%; }
      |.mp-dt-title-block { flex-direction: column; gap: 2px; flex-grow: 1; flex-shrink: 1; flex-basis: 0; min-width: 0; }
      |.mp-dt-controls { flex-direction: row; align-items: center; justify-content: flex-end; gap: 8px; flex-shrink: 0; }
      |.mp-dt-split { flex-direction: row; width: 100%; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border); border-radius: 14px; box-shadow: 0 1px 4px 0 var(--mp-shadow-sm); align-items: stretch; min-height: 440px; }
      |.mp-dt-search { width: 230px; min-width: 160px; max-width: 300px; }
      |.mp-dt-list-pane { flex-direction: column; flex-grow: 1; flex-shrink: 1; flex-basis: 0; min-width: 0; width: 100%; }
      |.mp-dt-list-pane-split { flex-grow: 0; flex-shrink: 0; }
      |.mp-dt-splitter { flex-direction: row; align-items: center; justify-content: center; width: 10px; touch-action: none; user-select: none; flex-shrink: 0; background-color: var(--mp-surface-alt); border-width: 0 1px; border-color: transparent var(--mp-border); cursor: col-resize; transition: all 120ms ease-out; }
      |.mp-dt-splitter:hover { background-color: var(--mp-brand-soft); border-color: var(--mp-brand-border); }
      |.mp-dt-splitter-grip { width: 3px; height: 34px; border-radius: 999px; background-color: var(--mp-border-strong); }
      |.mp-dt-detail-pane { flex-direction: column; flex-grow: 1; flex-shrink: 1; flex-basis: 0; min-width: 0; background-color: var(--mp-surface); max-height: 78vh; }
      |.mp-dt-detail-header { flex-direction: row; justify-content: space-between; align-items: center; gap: 10px; padding: 9px 16px; background-color: var(--mp-surface-alt); border-width: 0 0 1px 0; border-color: transparent transparent var(--mp-border) transparent; flex-shrink: 0; }
      |.mp-dt-detail-pane > .mp-dt-detail-header:first-child { border-radius: 0 13px 0 0; }
      |.mp-dt-detail-body { flex-direction: column; flex-grow: 1; min-height: 0; overflow-y: auto; padding: 18px 20px; gap: 14px; }
      |.mp-dt-mobile-back { display: none; }
      |.mp-dt-header-filters { flex-direction: row; flex-wrap: wrap; align-items: center; gap: 10px; padding: 10px 14px; background-color: var(--mp-surface-alt); border-width: 0 0 1px 0; border-color: transparent transparent var(--mp-border) transparent; width: 100%; }
      |.mp-dt-filter-group { flex-direction: row; flex-wrap: wrap; align-items: center; gap: 6px; }
      |.mp-dt-filter-group > .mp-field { flex: 0 1 auto; width: auto; }
      |.mp-dt-filter-group:has(> .mp-dt-filter-select) { flex: 1 1 320px; flex-wrap: nowrap; max-width: 440px; }
      |.mp-dt-filter-group > .mp-dt-filter-select { flex: 1 1 0; }
      |.mp-dt-list-pane > .mp-dt-header-filters:first-child { border-radius: 13px 13px 0 0; }
      |.mp-dt-filter-label { font-size: 11px; font-weight: 800; color: var(--mp-ink-muted); text-transform: uppercase; letter-spacing: 0.4px; margin: 0 2px 0 0; }
      |.mp-dt-table-scroll { width: 100%; overflow-x: auto; }
      |.mp-dt-table { width: 100%; border-collapse: collapse; font-size: 13px; }
      |.mp-dt-th { padding: 10px 12px; background-color: var(--mp-surface-alt); color: var(--mp-ink-secondary); font-size: 11px; font-weight: 700; text-transform: uppercase; letter-spacing: 0.3px; border-width: 0 0 1px 0; border-color: transparent transparent var(--mp-border) transparent; }
      |.mp-dt-td { padding: 11px 12px; border-width: 0 0 1px 0; border-color: transparent transparent var(--mp-border) transparent; color: var(--mp-ink); }
      |.mp-dt-th-btn { flex-direction: row; align-items: center; gap: 4px; width: 100%; background-color: transparent; border-width: 0; border-style: none; border-color: transparent; padding: 0; color: var(--mp-ink-secondary); font-size: 11px; font-weight: 700; text-transform: uppercase; letter-spacing: 0.3px; cursor: pointer; }
      |.mp-dt-th-btn:hover { color: var(--mp-brand); }
      |.mp-dt-row { cursor: pointer; transition: all 120ms ease-out; }
      |.mp-dt-row:hover { background-color: var(--mp-surface-alt); }
      |.mp-dt-row-selected { background-color: var(--mp-brand-soft); }
      |.mp-dt-row-selected:hover { background-color: var(--mp-brand-soft); }
      |.mp-dt-title { margin: 0; font-size: 20px; font-weight: 800; line-height: 1.25; color: var(--mp-ink); }
      |.mp-dt-th { text-align: left; }
      |.mp-dt-right { text-align: right; }
      |.mp-dt-right span { justify-content: flex-end; }
      |.mp-dt-right .mp-dt-th-btn { justify-content: flex-end; }
      |.mp-dt-th-btn, .mp-dt-open { font-family: inherit; text-align: inherit; }
      |.mp-dt-sort { opacity: 0.5; }
      |[aria-sort='ascending'] .mp-dt-sort, [aria-sort='descending'] .mp-dt-sort { opacity: 1; color: var(--mp-brand); }
      |.mp-dt-open { display: flex; flex-direction: column; align-items: stretch; width: 100%; padding: 0; border: 0; border-radius: 6px; background-color: transparent; color: inherit; font-size: inherit; font-weight: inherit; line-height: inherit; letter-spacing: inherit; text-align: inherit; cursor: inherit; }
      |.mp-dt-none { padding: 32px 16px; text-align: center; color: var(--mp-ink-muted); }
      |.mp-dt-detail-name { flex-direction: row; align-items: center; gap: 8px; min-width: 0; }
      |.mp-dt-detail-title { font-size: 12px; font-weight: 700; color: var(--mp-ink-muted); overflow-wrap: anywhere; }
      |.mp-dt-detail-title-strong { font-size: 15px; font-weight: 800; color: var(--mp-ink); }
      |.mp-dt-detail-actions { flex-direction: row; align-items: center; gap: 6px; flex-shrink: 0; }
      |.mp-pager { display: flex; flex-direction: row; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 10px 16px; width: 100%; container-type: inline-size; }
      |.mp-dt-pager > .mp-pager { padding: 10px 16px; border-top: 1px solid var(--mp-border); }
      |.mp-pager-range { font-size: 12px; color: var(--mp-ink-muted); }
      |.mp-pager-sizes { flex-direction: row; align-items: center; gap: 4px; font-size: 12px; color: var(--mp-ink-muted); }
      |.mp-pager-pages { flex-direction: row; align-items: center; gap: 6px; }
      |.mp-pager-numbers { flex-direction: row; align-items: center; gap: 2px; }
      |.mp-pager-gap { padding: 0 4px; color: var(--mp-ink-muted); }
      |.mp-pager-compact { display: none; font-size: 12px; font-weight: 600; color: var(--mp-ink-secondary); }
      |.mp-pager[hidden], .mp-pager-pages[hidden] { display: none; }
      |@container (max-width: 640px) {
      |  .mp-pager-numbers { display: none; }
      |  .mp-pager-compact { display: inline; }
      |}
      |""".stripMargin

  private val dates: String =
    """.mp-date-box { position: relative; }
      |.mp-cal { gap: 8px; width: 292px; max-width: calc(100vw - 24px); padding: 12px; font-size: 13px; cursor: default; }
      |.mp-cal-caption { font-size: 11px; font-weight: 800; letter-spacing: 0.4px; text-transform: uppercase; color: var(--mp-brand); }
      |.mp-cal-head { flex-direction: row; align-items: center; justify-content: space-between; gap: 8px; }
      |.mp-cal-month { font-size: 14px; font-weight: 700; color: var(--mp-ink); }
      |.mp-cal-month::first-letter { text-transform: uppercase; }
      |.mp-cal-grid { width: 100%; border-collapse: collapse; table-layout: fixed; }
      |.mp-cal-weekday { padding: 4px 0; font-size: 11px; font-weight: 600; text-align: center; color: var(--mp-ink-muted); }
      |.mp-cal-cell { padding: 1px 0; }
      |.mp-cal-between { background-color: var(--mp-brand-soft); }
      |.mp-cal-day { display: flex; align-items: center; justify-content: center; width: 100%; height: 34px; padding: 0; border: 1px solid transparent; border-radius: 8px; background-color: transparent; color: var(--mp-ink); font-family: inherit; font-size: 13px; font-variant-numeric: tabular-nums; cursor: pointer; }
      |.mp-cal-day:hover { background-color: var(--mp-surface-hover); }
      |.mp-cal-day-out { color: var(--mp-ink-muted); }
      |.mp-cal-day[aria-current="date"] { border-color: var(--mp-brand-border); font-weight: 800; }
      |.mp-cal-day[aria-disabled="true"] { background-color: transparent; color: var(--mp-ink-muted); opacity: 0.45; text-decoration: line-through; cursor: not-allowed; }
      |[aria-selected="true"] > .mp-cal-day { background-color: var(--mp-brand); color: #ffffff; font-weight: 700; opacity: 1; }
      |.mp-range { gap: 6px; width: 100%; }
      |.mp-range-ends { position: relative; flex-direction: row; flex-wrap: wrap; gap: 0 12px; width: 100%; }
      |.mp-range-ends > .mp-field { flex: 1 1 140px; min-width: 0; }
      |.mp-drop { gap: 6px; width: 100%; }
      |.mp-drop-zone { position: relative; display: flex; flex-direction: row; align-items: center; justify-content: center; gap: 12px; width: 100%; padding: 20px 16px; border: 2px dashed var(--mp-border-strong); border-radius: 12px; background-color: var(--mp-surface-alt); cursor: pointer; transition: all 140ms ease-out; }
      |.mp-drop-zone:hover { border-color: var(--mp-brand); background-color: var(--mp-brand-soft); }
      |.mp-drop-zone.mp-drop-over { border-color: var(--mp-brand); background-color: var(--mp-brand-soft); box-shadow: 0 0 0 3px var(--mp-brand-border); }
      |.mp-drop-zone.mp-drop-off { border-color: var(--mp-border); background-color: var(--mp-surface-alt); opacity: 0.6; cursor: not-allowed; }
      |.mp-drop-compact { justify-content: flex-start; padding: 10px 12px; gap: 10px; border-radius: 10px; }
      |.mp-drop-icon { justify-content: center; width: 38px; height: 38px; flex-shrink: 0; border-radius: 999px; background-color: var(--mp-brand-soft); color: var(--mp-brand); }
      |.mp-drop-compact .mp-drop-icon { width: 28px; height: 28px; }
      |.mp-drop-text { flex-direction: column; align-items: flex-start; gap: 2px; min-width: 0; line-height: 1.4; }
      |.mp-drop-name { font-size: 13px; font-weight: 700; color: var(--mp-ink); }
      |.mp-drop-how { font-size: 12px; color: var(--mp-ink-secondary); }
      |.mp-drop-hint { font-size: 12px; color: var(--mp-ink-muted); }
      |.mp-drop-hint:empty { display: none; }
      |""".stripMargin

  private val focus: String =
    """.mp-crumb-link:focus-visible { outline: none; border-radius: 6px; box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |a.mp-kpi:focus-visible, button.mp-kpi:focus-visible { outline: none; border-color: var(--mp-brand); box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |.mp-dt-open:focus-visible, .mp-dt-th-btn:focus-visible { outline: none; box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |.mp-cal-day:focus-visible { outline: none; border-color: var(--mp-brand); box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |.mp-drop-zone:has(input:focus-visible) { border-color: var(--mp-brand); box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |.mp-dt-splitter:focus-visible { outline: none; background-color: var(--mp-brand-soft); border-color: var(--mp-brand); }
      |""".stripMargin

  private val compact: String =
    """@media (max-width: 960px) {
      |  .mp-dt-split { flex-direction: column; min-height: 0; }
      |  .mp-dt-list-pane-split { display: none; }
      |  .mp-dt-splitter { display: none; }
      |  .mp-dt-detail-pane > .mp-dt-detail-header:first-child { border-radius: 13px 13px 0 0; }
      |  .mp-dt-detail-pane { width: 100%; flex-basis: auto; max-height: none; }
      |  .mp-dt-mobile-back { display: flex; flex-direction: row; align-items: center; gap: 6px; }
      |}
      |""".stripMargin

  private val phone: String =
    s"""@media (max-width: 640px) {
       |.mp-card { padding: 14px; }
       |.mp-kpi { flex-basis: 140px; padding: 12px 14px; }
       |.mp-kpi-number { font-size: 22px; }
       |.mp-dt-header-top { flex-direction: column; align-items: stretch; gap: 10px; }
       |.mp-dt-controls { flex-wrap: wrap; justify-content: flex-start; width: 100%; }
       |${stacked(".mp-steps")}}
       |""".stripMargin

  val css: String = cards + small + navigation + steps + tables + dates + focus + compact + phone
end LayoutTheme
