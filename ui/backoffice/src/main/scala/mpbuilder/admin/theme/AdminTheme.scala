package mpbuilder.admin.theme

import mpbuilder.ui.kit.theme.KitTheme
import mpbuilder.ui.shared.theme.SharedTheme

/** Responsive Backoffice CSS on top of the kit and shared CSS (`KitTheme`, `SharedTheme`).
  *
  * Layout:
  *   - Desktop (> 960px): Fixed 252px dark slate sidebar + scrollable fluid content workspace
  *   - Tablet/Mobile (<= 960px): Collapsible slide-down nav bar + single-column cards & scrollable tables
  */
object AdminTheme:

  /** The dark sidebar's static colors (the same in both themes). */
  object AdminPalette:
    val sidebarBg: String         = "#0E1424"
    val sidebarHover: String      = "rgba(148, 163, 184, 0.1)"
    val sidebarActive: String     = "rgba(129, 140, 248, 0.18)"
    val sidebarBorder: String     = "rgba(148, 163, 184, 0.12)"
    val sidebarText: String       = "#B6C0CF"
    val sidebarTextActive: String = "white"
    val sidebarMuted: String      = "#7D8AA0"
    val sidebarAccent: String     = "#A5B4FC"

  /** The backoffice-only rules: shell, sidebar, topbar, KPI cards, tables, timeline, order detail, editors. */
  val css: String =
    """.mp-admin-shell { flex-direction: row; min-height: 100vh; width: 100%; background-color: var(--mp-canvas); color: var(--mp-ink); font-family: "Inter", "InterVariable", ui-sans-serif, system-ui, -apple-system, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif; font-size: 14px; line-height: 1.5; }
      |.mp-admin-sidebar { flex-direction: column; position: sticky; top: 0; height: 100vh; overflow-y: auto; width: 256px; flex-shrink: 0; background-color: #0E1424; color: #B6C0CF; padding: 18px 12px; gap: 18px; border-width: 0 1px 0 0; border-color: transparent rgba(148, 163, 184, 0.12) transparent transparent; }
      |.mp-admin-nav-btn { flex-direction: row; align-items: center; gap: 11px; width: 100%; padding: 9px 12px; border-radius: 10px; background-color: transparent; color: #B6C0CF; font-size: 14px; font-weight: 600; cursor: pointer; border-width: 1px; border-style: solid; border-color: transparent; text-align: left; transition: all 140ms ease-out; }
      |.mp-admin-nav-btn:hover { background-color: rgba(148, 163, 184, 0.1); color: #ffffff; }
      |.mp-admin-nav-btn-active { flex-direction: row; align-items: center; gap: 11px; width: 100%; padding: 9px 12px; border-radius: 10px; background-color: rgba(129, 140, 248, 0.18); color: #ffffff; font-size: 14px; font-weight: 700; cursor: pointer; border-width: 1px; border-style: solid; border-color: rgba(129, 140, 248, 0.35) rgba(129, 140, 248, 0.35) rgba(129, 140, 248, 0.35) rgba(129, 140, 248, 0.35); text-align: left; box-shadow: 0 0 0 0 transparent; }
      |.mp-admin-workspace { flex-direction: column; flex-grow: 1; min-width: 0; min-height: 100vh; background-color: var(--mp-canvas); }
      |.mp-admin-topbar-wrap { flex-direction: column; position: sticky; top: 0; z-index: 35; width: 100%; }
      |.mp-admin-topbar { flex-direction: row; width: 100%; min-height: 60px; background-color: var(--mp-glass); border-width: 0 0 1px; border-color: transparent transparent var(--mp-border) transparent; padding: 10px 24px; align-items: center; justify-content: space-between; gap: 12px; }
      |.mp-admin-content { flex-direction: column; width: 100%; max-width: 1560px; padding: 28px; gap: 22px; flex-grow: 1; animation: mp-fade-in 180ms ease-out both; }
      |.mp-admin-mobile-nav { flex-direction: column; width: 100%; background-color: var(--mp-surface); border-width: 0 0 1px; border-color: transparent transparent var(--mp-border) transparent; padding: 10px 12px; gap: 2px; max-height: 80vh; overflow-y: auto; animation: mp-drop-in 160ms ease-out both; }
      |.mp-kpi-grid { flex-direction: row; flex-wrap: wrap; gap: 14px; width: 100%; }
      |.mp-kpi-card { flex-direction: column; align-items: stretch; background-color: var(--mp-surface); color: var(--mp-ink); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); border-radius: 16px; padding: 16px 18px; gap: 10px; flex-grow: 1; flex-basis: 160px; text-align: left; cursor: pointer; box-shadow: 0 1px 2px 0 var(--mp-shadow-sm); transition: all 160ms ease-out; }
      |.mp-kpi-card:hover { border-color: var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border); transform: translate(0, -2px); box-shadow: 0 12px 24px -10px var(--mp-shadow-md); }
      |.mp-table-wrap { width: 100%; overflow-x: auto; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); border-radius: 16px; }
      |.mp-table { width: 100%; font-size: 13px; }
      |.mp-admin-split { flex-direction: row; width: 100%; gap: 20px; align-items: flex-start; }
      |.mp-admin-split-left { flex-direction: column; flex-grow: 1; flex-basis: 360px; min-width: 0; gap: 12px; }
      |.mp-admin-split-right { flex-direction: column; flex-grow: 1.3; flex-basis: 420px; min-width: 0; gap: 16px; }
      |.mp-admin-login-shell { flex-direction: column; min-height: 100vh; width: 100%; background-color: var(--mp-canvas); color: var(--mp-ink); font-family: "Inter", "InterVariable", ui-sans-serif, system-ui, -apple-system, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif; align-items: center; justify-content: center; padding: 32px 24px; }
      |.mp-admin-login-card { flex-direction: column; width: 480px; max-width: 100%; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); border-radius: 22px; padding: 32px; gap: 18px; animation: mp-rise-in 260ms ease-out both; box-shadow: 0 24px 60px -16px var(--mp-shadow-lg); }
      |.mp-timeline { flex-direction: column; gap: 12px; padding: 4px 0 4px 14px; border-width: 0 0 0 2px; border-color: transparent transparent transparent var(--mp-brand-border); }
      |.mp-kpi-icon { flex-direction: row; align-items: center; justify-content: center; width: 34px; height: 34px; border-radius: 10px; flex-shrink: 0; }
      |.mp-kpi-value { font-size: 28px; font-weight: 800; letter-spacing: -0.6px; line-height: 1.05; color: var(--mp-ink); }
      |.mp-admin-nav-label { padding: 0 12px; margin: 6px 0 2px; font-size: 11px; font-weight: 700; letter-spacing: 0.8px; text-transform: uppercase; color: #7D8AA0; }
      |.mp-admin-nav-count { flex-direction: row; align-items: center; justify-content: center; min-width: 20px; height: 20px; padding: 0 6px; margin: 0 0 0 auto; border-radius: 999px; background-color: var(--mp-amber); color: #ffffff; font-size: 11px; font-weight: 800; line-height: 1; }
      |.mp-admin-profile { flex-direction: column; gap: 10px; padding: 12px; border-radius: 14px; background-color: rgba(148, 163, 184, 0.07); border-width: 1px; border-style: solid; border-color: rgba(148, 163, 184, 0.12) rgba(148, 163, 184, 0.12) rgba(148, 163, 184, 0.12) rgba(148, 163, 184, 0.12); }
      |.mp-admin-side-btn { flex-direction: row; align-items: center; justify-content: center; gap: 8px; flex-grow: 1; padding: 8px 10px; border-radius: 9px; background-color: rgba(148, 163, 184, 0.1); color: #B6C0CF; border-width: 1px; border-style: solid; border-color: rgba(148, 163, 184, 0.12) rgba(148, 163, 184, 0.12) rgba(148, 163, 184, 0.12) rgba(148, 163, 184, 0.12); font-size: 13px; font-weight: 600; cursor: pointer; transition: all 140ms ease-out; }
      |.mp-admin-side-btn:hover { background-color: rgba(148, 163, 184, 0.18); color: #ffffff; }
      |.mp-list-row { flex-direction: row; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 12px; padding: 12px 14px; border-radius: 12px; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); transition: all 140ms ease-out; }
      |.mp-list-row:hover { border-color: var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border); background-color: var(--mp-surface-alt); }
      |.mp-admin-nav-btn:focus-visible { box-shadow: 0 0 0 3px var(--mp-focus-ring); border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); }
      |.mp-admin-nav-btn-active:focus-visible { box-shadow: 0 0 0 3px var(--mp-focus-ring); border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); }
      |.mp-kpi-card:focus-visible { box-shadow: 0 0 0 3px var(--mp-focus-ring); border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); }
      |.mp-cust-head-actions { flex-direction: row; flex-wrap: wrap; align-items: center; gap: 8px; width: 100%; }
      |.mp-cust-stats { flex-direction: row; flex-wrap: wrap; gap: 8px; width: 100%; }
      |.mp-cust-stat { flex-direction: column; align-items: flex-start; gap: 2px; flex-grow: 1; flex-basis: 120px; min-width: 0; padding: 10px 12px; border-radius: 12px; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); text-align: left; cursor: pointer; transition: all 140ms ease-out; }
      |.mp-cust-stat:hover { border-color: var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border); background-color: var(--mp-surface-alt); }
      |.mp-cust-stat:focus-visible { box-shadow: 0 0 0 3px var(--mp-focus-ring); border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); }
      |.mp-cust-stat-label { font-size: 11px; font-weight: 700; color: var(--mp-ink-muted); text-transform: uppercase; letter-spacing: 0.4px; }
      |.mp-cust-stat-value { font-size: 16px; font-weight: 800; color: var(--mp-ink); line-height: 1.25; }
      |.mp-cust-stat-sub { font-size: 11px; color: var(--mp-ink-muted); line-height: 1.3; }
      |.mp-cust-banner { flex-direction: row; align-items: flex-start; gap: 10px; width: 100%; padding: 10px 12px; border-radius: 12px; font-size: 13px; line-height: 1.4; }
      |.mp-cust-banner-amber { background-color: var(--mp-amber-soft); border-width: 1px; border-style: solid; border-color: var(--mp-amber-border) var(--mp-amber-border) var(--mp-amber-border) var(--mp-amber-border); color: var(--mp-amber-ink); }
      |.mp-cust-banner-rose { background-color: var(--mp-rose-soft); border-width: 1px; border-style: solid; border-color: var(--mp-rose-border) var(--mp-rose-border) var(--mp-rose-border) var(--mp-rose-border); color: var(--mp-rose-ink); }
      |.mp-cust-banner-neutral { background-color: var(--mp-surface-alt); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); color: var(--mp-ink-secondary); }
      |.mp-cust-card { flex-direction: column; gap: 12px; width: 100%; padding: 14px 16px; border-radius: 14px; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); }
      |.mp-cust-card-editing { border-color: var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border); box-shadow: 0 0 0 3px var(--mp-brand-soft); }
      |.mp-cust-card-head { flex-direction: row; justify-content: space-between; align-items: center; gap: 10px; flex-wrap: wrap; }
      |.mp-cust-card-icon { flex-direction: row; align-items: center; justify-content: center; width: 28px; height: 28px; border-radius: 8px; background-color: var(--mp-brand-soft); color: var(--mp-brand); flex-shrink: 0; }
      |.mp-cust-card-btn { padding: 4px 9px; font-size: 12px; gap: 5px; white-space: nowrap; }
      |.mp-cust-danger { color: var(--mp-rose); }
      |.mp-cust-empty { font-size: 13px; color: var(--mp-ink-muted); }
      |.mp-cust-kv { flex-direction: row; flex-wrap: wrap; gap: 20px; }
      |.mp-cust-kv-item { flex-direction: column; gap: 2px; min-width: 120px; }
      |.mp-cust-contact { flex-direction: row; align-items: center; gap: 10px; flex-wrap: wrap; padding: 10px 12px; border-radius: 10px; background-color: var(--mp-surface-alt); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); }
      |.mp-cust-contact-primary { background-color: var(--mp-brand-soft); border-color: var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border); }
      |.mp-cust-subform { flex-direction: column; gap: 10px; padding: 12px; border-radius: 10px; background-color: var(--mp-surface-alt); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); }
      |.mp-cust-address { flex-direction: column; gap: 2px; }
      |.mp-cust-address-row { flex-direction: row; align-items: center; gap: 8px; flex-wrap: wrap; padding: 6px 0; border-width: 0 0 1px; border-color: transparent transparent var(--mp-border) transparent; }
      |.mp-cust-inline-note { flex-direction: row; flex-wrap: wrap; align-items: center; gap: 6px; padding: 8px 10px; border-radius: 10px; background-color: var(--mp-surface-alt); font-size: 12px; color: var(--mp-ink-secondary); }
      |.mp-cust-confirm-row { flex-direction: row; flex-wrap: wrap; align-items: center; gap: 10px; padding: 10px 12px; border-radius: 10px; background-color: var(--mp-amber-soft); border-width: 1px; border-style: solid; border-color: var(--mp-amber-border) var(--mp-amber-border) var(--mp-amber-border) var(--mp-amber-border); }
      |.mp-cust-agreement { flex-direction: row; flex-wrap: wrap; align-items: center; gap: 8px; padding: 8px 10px; border-radius: 10px; background-color: var(--mp-surface-alt); }
      |.mp-cust-meter { width: 100%; height: 8px; border-radius: 999px; background-color: var(--mp-surface-alt); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); overflow: hidden; }
      |.mp-cust-meter-fill { height: 100%; border-radius: 999px; }
      |.mp-cust-meter-ok { background-color: var(--mp-emerald); }
      |.mp-cust-meter-warn { background-color: var(--mp-amber); }
      |.mp-cust-meter-over { background-color: var(--mp-rose); }
      |.mp-cust-form-group { flex-direction: column; gap: 10px; padding: 12px 0 0; border-width: 1px 0 0; border-color: var(--mp-border) transparent transparent transparent; }
      |.mp-cust-form-legend { font-size: 12px; font-weight: 800; color: var(--mp-ink-secondary); text-transform: uppercase; letter-spacing: 0.4px; }
      |.mp-cust-form-actions { flex-direction: row; flex-wrap: wrap; align-items: center; gap: 8px; padding: 4px 0 0; }
      |.mp-cust-error-box { flex-direction: column; gap: 6px; padding: 10px 12px; border-radius: 10px; background-color: var(--mp-rose-soft); border-width: 1px; border-style: solid; border-color: var(--mp-rose-border) var(--mp-rose-border) var(--mp-rose-border) var(--mp-rose-border); color: var(--mp-rose-ink); font-size: 12px; }
      |.mp-field-required { color: var(--mp-rose); }
      |.mp-field-error { font-size: 12px; font-weight: 600; color: var(--mp-rose); }
      |.mp-input-invalid { border-color: var(--mp-rose) var(--mp-rose) var(--mp-rose) var(--mp-rose); }
      |.mp-cust-order-row { flex-direction: row; align-items: center; gap: 12px; width: 100%; padding: 10px 12px; border-radius: 10px; background-color: var(--mp-surface-alt); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); color: var(--mp-ink-muted); text-align: left; cursor: pointer; transition: all 140ms ease-out; }
      |.mp-cust-order-row:hover { border-color: var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border); background-color: var(--mp-surface); }
      |.mp-cust-order-row:focus-visible { box-shadow: 0 0 0 3px var(--mp-focus-ring); border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); }
      |.mp-cust-note { flex-direction: column; gap: 2px; padding: 8px 10px; border-radius: 8px; background-color: var(--mp-surface-alt); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); }
      |@media (max-width: 960px) {
      |.mp-admin-sidebar { display: none; }
      |.mp-admin-split { flex-direction: column; gap: 16px; }
      |.mp-admin-split-left { width: 100%; flex-basis: auto; }
      |.mp-admin-split-right { width: 100%; flex-basis: auto; }
      |.mp-admin-topbar { padding: 10px 16px; }
      |.mp-admin-content { padding: 16px; }
      |}
      |@media (max-width: 640px) {
      |.mp-kpi-card { flex-basis: 140px; padding: 12px 14px; }
      |.mp-admin-login-card { padding: 20px; border-radius: 14px; }
      |.mp-admin-content { padding: 14px 12px; }
      |.mp-kpi-value { font-size: 22px; }
      |}
      |""".stripMargin

  /** Everything the backoffice page renders: `<body>` reset, kit, shared widgets and the admin-only rules. */
  val pageCss: String =
    KitTheme.bodyCss + "\n" + KitTheme.css + "\n" + SharedTheme.css + "\n" + css

  /** Full-height "one big table" layout, applied automatically whenever the routed view contains a `DataTable`
    * (`.mp-dt-root`) — Orders, Catalog, Customers, and the Pricing table tabs.
    *
    * The workspace is pinned to the viewport so the page itself never scrolls; every wrapper between
    * `.mp-admin-content` and the table becomes a flexible column, and only the table body
    * (`.mp-dt-table-scroll`, with sticky column headers) and the detail pane body scroll. The page header,
    * search / create buttons, filters and pager therefore stay visible, as does the top of the split
    * detail pane while browsing the last rows. The content width cap is raised from 1560px to 2400px
    * (centred) so only ultra-wide screens are limited.
    *
    * Phones (<= 640px) keep the regular page-scroll layout.
    * Injected by the full-page backoffice hosts after the kit and shared document CSS ([[pageDocumentCss]]).
    */
  val documentCss: String =
    """@media (min-width: 641px){
      |.mp-admin-workspace:has(.mp-dt-root){height:100vh;height:100dvh;min-height:0}
      |.mp-admin-content:has(.mp-dt-root){flex:1 1 0;min-height:0;max-width:2400px;margin-left:auto;margin-right:auto;overflow-y:auto}
      |.mp-admin-content :has(.mp-dt-root){display:flex;flex-direction:column;flex:1 1 0;min-height:0;align-self:stretch}
      |.mp-admin-content .mp-dt-root{flex:1 1 0;min-height:0}
      |.mp-admin-content .mp-dt-header-top{flex-shrink:0}
      |.mp-admin-content .mp-dt-split{flex:1 1 0;min-height:320px}
      |.mp-admin-content .mp-dt-list-pane{min-height:0}
      |.mp-admin-content .mp-dt-header-filters,.mp-admin-content .mp-dt-pager{flex-shrink:0}
      |.mp-admin-content .mp-dt-table-scroll{flex:1 1 0;min-height:0;overflow:auto}
      |.mp-admin-content .mp-dt-th{position:sticky;top:0;z-index:2;box-shadow:inset 0 -1px 0 var(--mp-border)}
      |.mp-admin-content .mp-dt-detail-pane{flex:1 1 0;min-height:0;max-height:none}
      |}
      |""".stripMargin

  /** Document-level CSS of the backoffice page (kit + shared + backoffice). */
  val pageDocumentCss: String =
    KitTheme.documentCss + SharedTheme.documentCss + documentCss
