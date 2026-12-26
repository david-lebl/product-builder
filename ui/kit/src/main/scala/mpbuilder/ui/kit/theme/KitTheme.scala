package mpbuilder.ui.kit.theme

import com.raquo.laminar.api.L.*

/** Domain-free design system of the kit: themable color tokens ([[Palette]]), layout & typography modifiers for
  * Laminar elements, and the CSS of the kit components. The UI libraries above the kit (`ui/shared`,
  * `ui/configurator`, `ui/storefront`, ...) contribute their own CSS sections; a host injects them in order
  * ([[css]] first).
  *
  * Mobile-first breakpoints:
  *   - Desktop: > 960px (2-column configurator/checkout with sticky side summary, 3-col catalog cards)
  *   - Tablet:  <= 960px (stacked configurator/checkout, 2-col catalog cards, compact header)
  *   - Mobile:  <= 640px (single-column cards, full-width drawer/modal, touch-friendly >= 40px targets)
  */
object KitTheme:

  // ── Design Tokens (CSS custom properties, light + dark) ────────────────────

  /** One themable color token, emitted as `--mp-<name>` with a light and a dark value. */
  final case class Token(name: String, light: String, dark: String):
    val cssVar: String = s"mp-$name"
    val color: String  = s"var(--$cssVar)"

  object Palette:
    private val registry = scala.collection.mutable.ListBuffer.empty[Token]
    private def token(name: String, light: String, dark: String): String =
      val t = Token(name, light, dark)
      registry += t
      t.color

    // Surfaces
    val canvas: String       = token("canvas", "#F6F7FB", "#0B0F19")
    val surface: String      = token("surface", "#FFFFFF", "#111827")
    val surfaceAlt: String   = token("surface-alt", "#F3F5F9", "#161F31")
    val surfaceHover: String = token("surface-hover", "#ECEFF5", "#1E293B")
    val edge: String         = token("border", "#E3E7EE", "#232E42")
    val edgeStrong: String   = token("border-strong", "#CBD2DD", "#334155")
    // Text
    val ink: String          = token("ink", "#0F172A", "#E6EAF1")
    val inkSecondary: String = token("ink-secondary", "#475569", "#B3BECD")
    val inkMuted: String     = token("ink-muted", "#64748B", "#8592A6")
    // Brand (indigo)
    val brand: String       = token("brand", "#4F46E5", "#6366F1")
    val brandHover: String  = token("brand-hover", "#4338CA", "#7C83F7")
    val brandSoft: String   = token("brand-soft", "#EEF2FF", "rgba(99, 102, 241, 0.16)")
    val brandBorder: String = token("brand-border", "#C7D2FE", "rgba(129, 140, 248, 0.40)")
    val brandDark: String   = token("brand-ink", "#3730A3", "#C7D2FE")
    // Semantic
    val emerald: String       = token("emerald", "#059669", "#10B981")
    val emeraldSoft: String   = token("emerald-soft", "#ECFDF5", "rgba(16, 185, 129, 0.14)")
    val emeraldBorder: String = token("emerald-border", "#A7F3D0", "rgba(16, 185, 129, 0.36)")
    val emeraldInk: String    = token("emerald-ink", "#065F46", "#6EE7B7")
    val amber: String         = token("amber", "#D97706", "#F59E0B")
    val amberSoft: String     = token("amber-soft", "#FFFBEB", "rgba(245, 158, 11, 0.14)")
    val amberBorder: String   = token("amber-border", "#FDE68A", "rgba(245, 158, 11, 0.36)")
    val amberInk: String      = token("amber-ink", "#92400E", "#FCD34D")
    val rose: String          = token("rose", "#DC2626", "#EF4444")
    val roseSoft: String      = token("rose-soft", "#FEF2F2", "rgba(239, 68, 68, 0.14)")
    val roseBorder: String    = token("rose-border", "#FECACA", "rgba(239, 68, 68, 0.38)")
    val roseInk: String       = token("rose-ink", "#991B1B", "#FCA5A5")
    val violet: String        = token("violet", "#7C3AED", "#A78BFA")
    val violetSoft: String    = token("violet-soft", "#F5F3FF", "rgba(139, 92, 246, 0.16)")
    val sky: String           = token("sky", "#0284C7", "#38BDF8")
    val skySoft: String       = token("sky-soft", "#F0F9FF", "rgba(14, 165, 233, 0.14)")
    // Customer tiers
    val silverBg: String       = token("silver-bg", "#E0F2FE", "rgba(14, 165, 233, 0.16)")
    val silverBorder: String   = token("silver-border", "#7DD3FC", "rgba(56, 189, 248, 0.42)")
    val silverInk: String      = token("silver-ink", "#0369A1", "#7DD3FC")
    val goldBg: String         = token("gold-bg", "#FEF3C7", "rgba(234, 179, 8, 0.16)")
    val goldBorder: String     = token("gold-border", "#FCD34D", "rgba(250, 204, 21, 0.42)")
    val goldInk: String        = token("gold-ink", "#B45309", "#FDE047")
    val platinumBg: String     = token("platinum-bg", "#F3E8FF", "rgba(168, 85, 247, 0.16)")
    val platinumBorder: String = token("platinum-border", "#C4B5FD", "rgba(192, 132, 252, 0.42)")
    val platinumInk: String    = token("platinum-ink", "#6D28D9", "#D8B4FE")
    // Overlays, glass & elevation
    val backdrop: String     = token("backdrop", "rgba(15, 23, 42, 0.42)", "rgba(2, 6, 23, 0.66)")
    val glassHeader: String  = token("glass", "rgba(255, 255, 255, 0.82)", "rgba(11, 15, 25, 0.78)")
    val shadowSubtle: String = token("shadow-sm", "rgba(15, 23, 42, 0.06)", "rgba(0, 0, 0, 0.30)")
    val shadowMedium: String = token("shadow-md", "rgba(15, 23, 42, 0.10)", "rgba(0, 0, 0, 0.42)")
    val shadowStrong: String = token("shadow-lg", "rgba(15, 23, 42, 0.18)", "rgba(0, 0, 0, 0.60)")
    val focusRing: String    = token("focus-ring", "rgba(79, 70, 229, 0.28)", "rgba(129, 140, 248, 0.45)")
    val roseRing: String     = token("rose-ring", "rgba(220, 38, 38, 0.22)", "rgba(239, 68, 68, 0.36)")
    val amberRing: String    = token("amber-ring", "rgba(217, 119, 6, 0.22)", "rgba(245, 158, 11, 0.36)")
    // Inverse surfaces (toasts, tooltips) stay dark-on-light in both themes
    val inverseBg: String  = token("inverse-bg", "#0F172A", "#1E293B")
    val inverseInk: String = token("inverse-ink", "#F8FAFC", "#F8FAFC")

    /** All themable tokens, in declaration order. */
    lazy val tokens: List[Token] = registry.toList

    // Static (non-themed) brand literals for gradients & illustrations that look right on both themes.
    val brandStatic: String  = "#4F46E5"
    val brandDeep: String    = "#312E81"
    val violetStatic: String = "#7C3AED"
    val skyStatic: String    = "#0284C7"
    val onBrand: String      = "#FFFFFF"

  import Palette.*

  // ── Layout & Typography Modifiers ──────────────────────────────────────────
  // Every `div` / `section` / `header` / `p` / … is a flex column and every `span` / `button` / `a` a centered flex
  // row ([[baseCss]]), so these only set the direction, gaps and alignment.

  val stackXs: Mod[HtmlElement]    = Seq(flexDirection.column, gap := "4px")
  val stackSm: Mod[HtmlElement]    = Seq(flexDirection.column, gap := "8px")
  val stackMd: Mod[HtmlElement]    = Seq(flexDirection.column, gap := "16px")
  val stackLg: Mod[HtmlElement]    = Seq(flexDirection.column, gap := "24px")
  val rowXs: Mod[HtmlElement]      = Seq(flexDirection.row, gap := "6px", alignItems := "center")
  val rowSm: Mod[HtmlElement]      = Seq(flexDirection.row, gap := "8px", alignItems := "center")
  val rowMd: Mod[HtmlElement]      = Seq(flexDirection.row, gap := "12px", alignItems := "center")
  val rowWrap: Mod[HtmlElement]    = Seq(flexDirection.row, gap := "8px", flexWrap := "wrap", alignItems := "center")
  val rowBetween: Mod[HtmlElement] =
    Seq(flexDirection.row, justifyContent := "space-between", alignItems := "center", gap := "12px")

  val labelStyle: Mod[HtmlElement] = Seq(fontSize := "13px", fontWeight := "600", color := inkSecondary)

  val mutedText: Mod[HtmlElement] = Seq(fontSize := "13px", color := inkMuted, lineHeight := "1.5")

  val smallText: Mod[HtmlElement] = Seq(fontSize := "12px", color := inkMuted, lineHeight := "1.4")

  val sectionTitle: Mod[HtmlElement] =
    Seq(fontSize := "18px", fontWeight := "700", color := ink, letterSpacing := "-0.2px")

  /** Hides content visually while keeping it in the accessibility tree (screen-reader label). */
  val visuallyHidden: Mod[HtmlElement] = cls := "mp-visually-hidden"

  val dividerStyle: Mod[HtmlElement] =
    Seq(height := "1px", width := "100%", backgroundColor := edge, styleAttr := "border:0")

  // ── Typography ─────────────────────────────────────────────────────────────

  /** Inter (loaded by the host page) with a native system-UI fallback, so embeds without the web font still look crisp. */
  val fontStack: String =
    "\"Inter\", \"InterVariable\", ui-sans-serif, system-ui, -apple-system, \"Segoe UI\", Roboto, \"Helvetica Neue\", Arial, sans-serif"

  val monoStack: String = "ui-monospace, \"SF Mono\", SFMono-Regular, Menlo, Consolas, monospace"

  // ── CSS ────────────────────────────────────────────────────────────────────

  /** The element reset every UI library is written against: box sizing, flex-column block elements, flex-row inline
    * elements, unstyled lists & links.
    */
  val baseCss: String =
    """*, *::before, *::after { box-sizing: border-box; }
      |body { font-family: system-ui, -apple-system, sans-serif; margin: 0; padding: 0; }
      |div, section, main, header, footer, form, article, aside, p, ul, ol, pre, code, h1, h2, h3, h4, h5, h6, label { display: flex; flex-direction: column; }
      |nav, li, span, button, a { display: flex; flex-direction: row; align-items: center; }
      |ul, ol { list-style: none; padding: 0; margin: 0; }
      |h1, h2, h3, h4, h5, h6, p { margin: 0; }
      |a { color: inherit; text-decoration: none; }
      |table { border-collapse: collapse; width: 100%; }
      |[hidden] { display: none !important; }
      |.mp-visually-hidden { position: absolute; width: 1px; height: 1px; padding: 0; margin: -1px; overflow: hidden; white-space: nowrap; border: 0; opacity: 0; }
      |""".stripMargin

  /** The token variables: light by default, dark under `[data-theme=dark]`, and under `[data-theme=system]` when the
    * OS prefers dark.
    */
  val themeCss: String =
    def vars(f: Token => String) = Palette.tokens.map(t => s"--${t.cssVar}: ${f(t)};").mkString(" ")
    s""":root { ${vars(_.light)} }
       |[data-theme="dark"] { ${vars(_.dark)} }
       |@media (prefers-color-scheme: dark) {
       |[data-theme="system"] { ${vars(_.dark)} }
       |}
       |""".stripMargin

  val motionCss: String =
    """@keyframes mp-fade-in {
      |  0% { opacity: 0; }
      |  100% { opacity: 1; }
      |}
      |@keyframes mp-rise-in {
      |  0% { opacity: 0; transform: translate(0, 10px); }
      |  100% { opacity: 1; transform: translate(0, 0); }
      |}
      |@keyframes mp-slide-in-right {
      |  0% { opacity: 0.6; transform: translate(32px, 0); }
      |  100% { opacity: 1; transform: translate(0, 0); }
      |}
      |@keyframes mp-slide-up {
      |  0% { opacity: 0.4; transform: translate(0, 48px); }
      |  100% { opacity: 1; transform: translate(0, 0); }
      |}
      |@keyframes mp-drop-in {
      |  0% { opacity: 0; transform: translate(0, -6px); }
      |  100% { opacity: 1; transform: translate(0, 0); }
      |}
      |@keyframes mp-spin {
      |  0% { transform: rotate(0deg); }
      |  100% { transform: rotate(360deg); }
      |}
      |@keyframes mp-slide-in-left {
      |  0% { opacity: 0.6; transform: translate(-32px, 0); }
      |  100% { opacity: 1; transform: translate(0, 0); }
      |}
      |""".stripMargin

  /** The kit components: skeletons, buttons, inputs, cards, pills, modals, toasts, tabs, action menus, combo box, data
    * table, segmented controls, icon buttons, avatars, responsive visibility helpers and focus rings.
    */
  val componentsCss: String =
    """.mp-skel { display: block; background-color: var(--mp-surface-hover); border-radius: 6px; flex-shrink: 0; max-width: 100%; }
      |.mp-skel-strong { border-radius: 8px; }
      |.mp-skel-region { flex-direction: column; gap: 8px; width: 100%; position: relative; }
      |.mp-skel-stack { flex-direction: column; gap: 8px; width: 100%; }
      |.mp-skel-inline { display: inline-flex; align-items: center; position: relative; }
      |.mp-net-bar { position: fixed; top: 0; left: 0; right: 0; height: 3px; z-index: 1000; overflow: hidden; background-color: var(--mp-brand-soft); animation: mp-fade-in 200ms ease-out both; animation-delay: 150ms; }
      |.mp-net-bar-fill { height: 100%; width: 40%; background-color: var(--mp-brand); border-radius: 0 3px 3px 0; }
      |.mp-mobile-only { display: none; }
      |.mp-card { flex-direction: column; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); border-radius: 16px; padding: 20px; gap: 14px; box-shadow: 0 1px 2px 0 var(--mp-shadow-sm); }
      |.mp-combo { position: relative; width: 100%; }
      |.mp-combo-trigger { flex-direction: row; align-items: center; gap: 12px; width: 100%; padding: 10px 12px; border-radius: 12px; border-width: 1px; border-style: solid; border-color: var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong); background-color: var(--mp-surface); color: var(--mp-ink); cursor: pointer; text-align: left; transition: all 120ms ease-out; }
      |.mp-combo-trigger:hover { border-color: var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border); background-color: var(--mp-surface-alt); }
      |.mp-combo-open { position: relative; z-index: 60; flex-direction: column; width: 100%; border-radius: 12px; border-width: 1px; border-style: solid; border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); background-color: var(--mp-surface); box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |.mp-combo-search { flex-direction: row; align-items: center; gap: 8px; padding: 4px 6px 4px 12px; }
      |.mp-combo-input { flex-grow: 1; min-width: 0; padding: 8px 0; border-width: 0; border-style: none; border-color: transparent; background-color: transparent; color: var(--mp-ink); font-size: 14px; }
      |.mp-combo-panel { position: absolute; top: 100%; left: 0; right: 0; z-index: 60; margin: 6px 0 0; flex-direction: column; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); border-radius: 12px; overflow: hidden; animation: mp-drop-in 140ms ease-out both; box-shadow: 0 18px 40px -8px var(--mp-shadow-lg); }
      |.mp-combo-scroll { flex-direction: column; max-height: 360px; overflow-y: auto; padding: 4px; }
      |.mp-combo-group { padding: 10px 10px 4px; font-size: 11px; font-weight: 800; letter-spacing: 0.5px; text-transform: uppercase; color: var(--mp-ink-muted); }
      |.mp-combo-option { flex-direction: row; align-items: center; gap: 12px; width: 100%; padding: 8px 10px; border-radius: 8px; background-color: transparent; border-width: 0; border-style: none; border-color: transparent; color: var(--mp-ink); cursor: pointer; text-align: left; }
      |.mp-combo-option:hover { background-color: var(--mp-surface-alt); }
      |.mp-combo-option-active { background-color: var(--mp-surface-hover); }
      |.mp-combo-option-active:hover { background-color: var(--mp-surface-hover); }
      |.mp-combo-option-selected .mp-combo-label { color: var(--mp-brand-ink); }
      |.mp-combo-leading { flex-direction: row; flex-shrink: 0; }
      |.mp-combo-text { flex-direction: column; gap: 2px; flex-grow: 1; min-width: 0; }
      |.mp-combo-label { font-size: 14px; font-weight: 700; color: var(--mp-ink); line-height: 1.3; }
      |.mp-combo-meta { font-size: 12px; color: var(--mp-ink-muted); line-height: 1.35; }
      |.mp-combo-trailing { flex-direction: row; flex-shrink: 0; }
      |.mp-combo-check { flex-direction: row; width: 16px; flex-shrink: 0; color: var(--mp-brand); }
      |.mp-combo-chevron { flex-direction: row; flex-shrink: 0; color: var(--mp-ink-muted); }
      |.mp-combo-mark { background-color: var(--mp-amber-soft); color: var(--mp-amber-ink); border-radius: 3px; }
      |.mp-combo-empty { flex-direction: column; align-items: center; gap: 10px; padding: 22px 16px; color: var(--mp-ink-muted); font-size: 13px; }
      |.mp-combo-footer { flex-direction: row; justify-content: space-between; gap: 10px; padding: 7px 12px; border-width: 1px 0 0; border-color: var(--mp-border) transparent transparent transparent; background-color: var(--mp-surface-alt); font-size: 11px; color: var(--mp-ink-muted); }
      |.mp-btn { flex-direction: row; align-items: center; justify-content: center; gap: 7px; padding: 9px 16px; border-radius: 10px; font-size: 14px; font-weight: 600; line-height: 1.25; white-space: nowrap; cursor: pointer; text-decoration: none; border-width: 1px; border-style: solid; border-color: transparent; transition: all 140ms ease-out; }
      |.mp-btn:active { transform: translate(0, 1px); }
      |.mp-btn-primary { background-color: var(--mp-brand); color: #ffffff; box-shadow: 0 1px 2px 0 var(--mp-shadow-md); }
      |.mp-btn-primary:hover { background-color: var(--mp-brand-hover); box-shadow: 0 6px 16px -6px rgba(79, 70, 229, 0.55); }
      |.mp-btn-primary:disabled { opacity: 0.5; cursor: not-allowed; }
      |.mp-btn-secondary { background-color: var(--mp-surface); color: var(--mp-ink); border-width: 1px; border-style: solid; border-color: var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong); box-shadow: 0 1px 2px 0 var(--mp-shadow-sm); }
      |.mp-btn-secondary:hover { background-color: var(--mp-surface-alt); border-color: var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border); }
      |.mp-btn-secondary:disabled { opacity: 0.5; cursor: not-allowed; }
      |.mp-btn-ghost { background-color: transparent; color: var(--mp-ink-secondary); }
      |.mp-btn-ghost:hover { background-color: var(--mp-surface-hover); color: var(--mp-ink); }
      |.mp-btn-ghost:disabled { opacity: 0.5; cursor: not-allowed; }
      |.mp-btn-nav-active { background-color: var(--mp-brand-soft); color: var(--mp-brand-ink); }
      |.mp-btn-nav-active:hover { background-color: var(--mp-brand-soft); color: var(--mp-brand-ink); }
      |.mp-btn-danger { background-color: var(--mp-rose-soft); color: var(--mp-rose-ink); border-width: 1px; border-style: solid; border-color: var(--mp-rose-border) var(--mp-rose-border) var(--mp-rose-border) var(--mp-rose-border); }
      |.mp-btn-danger:hover { background-color: var(--mp-rose); color: #ffffff; border-color: var(--mp-rose) var(--mp-rose) var(--mp-rose) var(--mp-rose); }
      |.mp-btn-danger:disabled { opacity: 0.5; cursor: not-allowed; }
      |.mp-btn-sm { padding: 6px 12px; font-size: 13px; border-radius: 8px; }
      |.mp-btn-success { background-color: var(--mp-emerald); color: #ffffff; box-shadow: 0 6px 16px -6px rgba(5, 150, 105, 0.55); animation: mp-fade-in 160ms ease-out both; }
      |.mp-btn-lg { padding: 12px 20px; font-size: 15px; border-radius: 12px; width: 100%; }
      |.mp-btn-full { width: 100%; }
      |.mp-btn-spinner { width: 14px; height: 14px; border-radius: 999px; border-width: 2px; border-style: solid; border-color: currentColor transparent currentColor currentColor; animation: mp-spin 0.7s linear infinite; flex-shrink: 0; }
      |.mp-check-label { flex-direction: row; align-items: flex-start; gap: 9px; cursor: pointer; font-size: 14px; color: var(--mp-ink); line-height: 1.4; }
      |.mp-check-label-disabled { opacity: 0.55; cursor: not-allowed; }
      |.mp-check-label-readonly { cursor: default; }
      |.mp-check-input { width: 17px; height: 17px; margin: 2px 0 0; flex-shrink: 0; accent-color: var(--mp-brand); cursor: pointer; }
      |.mp-check-label-disabled .mp-check-input { cursor: not-allowed; }
      |.mp-check-group { flex-direction: column; gap: 8px; }
      |.mp-check-group-row { flex-direction: row; flex-wrap: wrap; gap: 10px 18px; }
      |.mp-radio-input { width: 17px; height: 17px; margin: 2px 0 0; flex-shrink: 0; accent-color: var(--mp-brand); cursor: pointer; }
      |.mp-switch-wrap { flex-direction: row; align-items: center; gap: 10px; cursor: pointer; }
      |.mp-switch-wrap-disabled { opacity: 0.55; cursor: not-allowed; }
      |.mp-switch-track { flex-direction: row; align-items: center; position: relative; width: 40px; height: 22px; padding: 2px; border-radius: 999px; border-width: 1px; border-style: solid; border-color: var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong); background-color: var(--mp-surface-alt); flex-shrink: 0; cursor: pointer; transition: background-color 140ms ease-out, border-color 140ms ease-out; }
      |.mp-switch-track-sm { width: 32px; height: 18px; }
      |.mp-switch-track-on { background-color: var(--mp-brand); border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); }
      |.mp-switch-track:focus-visible { box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |.mp-switch-thumb { width: 16px; height: 16px; border-radius: 999px; background-color: #ffffff; box-shadow: 0 1px 3px 0 var(--mp-shadow-md); transition: transform 140ms ease-out; }
      |.mp-switch-track-sm .mp-switch-thumb { width: 12px; height: 12px; }
      |.mp-switch-track-on .mp-switch-thumb { transform: translate(18px, 0); }
      |.mp-switch-track-sm.mp-switch-track-on .mp-switch-thumb { transform: translate(14px, 0); }
      |.mp-option-grid { flex-direction: row; flex-wrap: wrap; gap: 10px; width: 100%; }
      |.mp-option-card { flex-direction: column; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); border-radius: 12px; padding: 12px 14px; gap: 4px; flex-grow: 1; flex-basis: 200px; align-items: stretch; cursor: pointer; text-align: left; color: var(--mp-ink); transition: all 140ms ease-out; }
      |.mp-option-card:hover { border-color: var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border); background-color: var(--mp-surface-alt); }
      |.mp-option-card:disabled { opacity: 0.55; cursor: not-allowed; }
      |.mp-option-card-active { flex-direction: column; background-color: var(--mp-brand-soft); border-width: 1.5px; border-style: solid; border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); border-radius: 12px; padding: 12px 14px; gap: 4px; flex-grow: 1; flex-basis: 200px; align-items: stretch; cursor: pointer; text-align: left; color: var(--mp-ink); box-shadow: 0 0 0 2px var(--mp-focus-ring); transition: all 140ms ease-out; }
      |.mp-option-card:focus-visible, .mp-option-card-active:focus-visible { box-shadow: 0 0 0 3px var(--mp-focus-ring); border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); }
      |.mp-ms-wrap { position: relative; width: 100%; }
      |.mp-ms-chips { flex-direction: row; flex-wrap: wrap; align-items: center; gap: 5px; flex-grow: 1; min-width: 0; padding: 4px 0; }
      |.mp-ms-chip { flex-direction: row; align-items: center; gap: 4px; padding: 2px 7px; border-radius: 6px; background-color: var(--mp-brand-soft); color: var(--mp-brand-ink); border-width: 1px; border-style: solid; border-color: var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border); font-size: 12px; font-weight: 700; line-height: 1.3; max-width: 100%; }
      |.mp-ms-chip-rm { flex-direction: row; align-items: center; justify-content: center; width: 15px; height: 15px; padding: 0; border-radius: 4px; border-width: 0; background-color: transparent; color: var(--mp-brand-ink); cursor: pointer; }
      |.mp-ms-chip-rm:hover { background-color: var(--mp-brand-border); }
      |.mp-ms-input { flex-grow: 1; min-width: 80px; border-width: 0; background-color: transparent; color: var(--mp-ink); font-size: 14px; padding: 3px 2px; outline: none; }
      |.mp-input-box-sm .mp-ms-input { font-size: 13px; }
      |.mp-ms-panel { position: absolute; top: 100%; left: 0; right: 0; z-index: 60; margin: 6px 0 0; flex-direction: column; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); border-radius: 12px; overflow: hidden; animation: mp-drop-in 140ms ease-out both; box-shadow: 0 18px 40px -8px var(--mp-shadow-lg); }
      |.mp-modal-sm { width: 400px; }
      |.mp-modal-lg { width: 760px; }
      |.mp-modal-full { width: 96vw; max-width: 1120px; height: 90vh; }
      |.mp-modal-header { flex-direction: row; align-items: center; justify-content: space-between; gap: 12px; width: 100%; flex-shrink: 0; }
      |.mp-modal-body { flex-direction: column; gap: 14px; flex-grow: 1; min-height: 0; overflow-y: auto; }
      |.mp-modal-footer { flex-direction: row; flex-wrap: wrap; align-items: center; justify-content: flex-end; gap: 10px; padding: 8px 0 0; border-width: 1px 0 0; border-style: solid; border-color: var(--mp-border) transparent transparent transparent; flex-shrink: 0; }
      |.mp-drawer-backdrop { position: fixed; top: 0; left: 0; right: 0; bottom: 0; z-index: 80; background-color: var(--mp-backdrop); animation: mp-fade-in 160ms ease-out both; flex-direction: row; justify-content: flex-end; }
      |.mp-drawer-backdrop-left { justify-content: flex-start; }
      |.mp-drawer-backdrop-bottom { flex-direction: column; justify-content: flex-end; align-items: stretch; }
      |.mp-drawer-panel { flex-direction: column; width: 440px; max-width: 100%; height: 100%; background-color: var(--mp-surface); color: var(--mp-ink); border-width: 0 0 0 1px; border-style: solid; border-color: transparent transparent transparent var(--mp-border); box-shadow: -16px 0 44px -10px var(--mp-shadow-lg); animation: mp-slide-in-right 200ms ease-out both; }
      |.mp-drawer-panel-left { border-width: 0 1px 0 0; border-color: transparent var(--mp-border) transparent transparent; box-shadow: 16px 0 44px -10px var(--mp-shadow-lg); animation: mp-slide-in-left 200ms ease-out both; }
      |.mp-drawer-panel-bottom { width: 100%; height: auto; max-height: 85vh; border-width: 1px 0 0; border-color: var(--mp-border) transparent transparent transparent; border-radius: 18px 18px 0 0; animation: mp-slide-up 200ms ease-out both; }
      |.mp-toast-stack { position: fixed; bottom: 20px; right: 20px; z-index: 100; flex-direction: column; align-items: flex-end; gap: 8px; max-width: 420px; pointer-events: none; }
      |.mp-toast-stack > .mp-toast { position: static; pointer-events: auto; width: 100%; }
      |.mp-toast-action { padding: 4px 9px; border-radius: 7px; border-width: 1px; border-style: solid; border-color: rgba(255, 255, 255, 0.22); background-color: rgba(255, 255, 255, 0.10); color: var(--mp-inverse-ink); font-size: 12px; font-weight: 700; cursor: pointer; white-space: nowrap; }
      |.mp-toast-action:hover { background-color: rgba(255, 255, 255, 0.20); }
      |.mp-popover-wrap { position: relative; display: inline-flex; flex-direction: row; align-items: center; }
      |.mp-popover-panel { position: absolute; z-index: 65; min-width: 220px; max-width: 360px; padding: 12px; border-radius: 12px; background-color: var(--mp-surface); color: var(--mp-ink); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); box-shadow: 0 18px 40px -8px var(--mp-shadow-lg); animation: mp-drop-in 140ms ease-out both; flex-direction: column; gap: 8px; }
      |.mp-popover-bottom-start { top: calc(100% + 6px); left: 0; }
      |.mp-popover-bottom-end { top: calc(100% + 6px); right: 0; }
      |.mp-popover-top-start { bottom: calc(100% + 6px); left: 0; }
      |.mp-popover-top-end { bottom: calc(100% + 6px); right: 0; }
      |.mp-alert { flex-direction: row; align-items: flex-start; gap: 10px; width: 100%; padding: 12px 14px; border-radius: 12px; border-width: 1px; border-style: solid; font-size: 13px; line-height: 1.45; }
      |.mp-alert-compact { padding: 8px 11px; border-radius: 10px; font-size: 12.5px; }
      |.mp-alert-info { background-color: var(--mp-brand-soft); border-color: var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border); color: var(--mp-brand-ink); }
      |.mp-alert-success { background-color: var(--mp-emerald-soft); border-color: var(--mp-emerald-border) var(--mp-emerald-border) var(--mp-emerald-border) var(--mp-emerald-border); color: var(--mp-emerald-ink); }
      |.mp-alert-warning { background-color: var(--mp-amber-soft); border-color: var(--mp-amber-border) var(--mp-amber-border) var(--mp-amber-border) var(--mp-amber-border); color: var(--mp-amber-ink); }
      |.mp-alert-danger { background-color: var(--mp-rose-soft); border-color: var(--mp-rose-border) var(--mp-rose-border) var(--mp-rose-border) var(--mp-rose-border); color: var(--mp-rose-ink); }
      |.mp-progress-wrap { flex-direction: column; gap: 5px; width: 100%; }
      |.mp-progress-track { width: 100%; height: 8px; border-radius: 999px; background-color: var(--mp-surface-alt); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); overflow: hidden; position: relative; }
      |.mp-progress-track-sm { height: 5px; }
      |.mp-progress-fill { height: 100%; border-radius: 999px; transition: width 180ms ease-out; }
      |.mp-progress-brand { background-color: var(--mp-brand); }
      |.mp-progress-emerald { background-color: var(--mp-emerald); }
      |.mp-progress-amber { background-color: var(--mp-amber); }
      |.mp-progress-rose { background-color: var(--mp-rose); }
      |.mp-progress-indet { width: 40%; animation: mp-net-sweep 1.1s cubic-bezier(0.4, 0, 0.2, 1) infinite; }
      |.mp-acc { flex-direction: column; width: 100%; border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); border-radius: 14px; background-color: var(--mp-surface); overflow: hidden; }
      |.mp-acc-item { flex-direction: column; width: 100%; border-width: 0 0 1px; border-style: solid; border-color: transparent transparent var(--mp-border) transparent; }
      |.mp-acc-item:last-child { border-width: 0; }
      |.mp-acc-trigger { flex-direction: row; align-items: center; justify-content: space-between; gap: 10px; width: 100%; padding: 13px 16px; background-color: transparent; border-width: 0; color: var(--mp-ink); font-size: 14px; font-weight: 700; text-align: left; cursor: pointer; transition: background-color 120ms ease-out; }
      |.mp-acc-trigger:hover { background-color: var(--mp-surface-alt); }
      |.mp-acc-trigger:focus-visible { box-shadow: inset 0 0 0 2px var(--mp-brand); }
      |.mp-acc-body { flex-direction: column; gap: 10px; padding: 0 16px 14px; font-size: 13.5px; color: var(--mp-ink-secondary); line-height: 1.5; }
      |.mp-sec-card { flex-direction: column; gap: 12px; width: 100%; padding: 16px 18px; border-radius: 14px; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); box-shadow: 0 1px 2px 0 var(--mp-shadow-sm); }
      |.mp-sec-card-editing { border-color: var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border); box-shadow: 0 0 0 3px var(--mp-brand-soft); }
      |.mp-sec-card-head { flex-direction: row; justify-content: space-between; align-items: center; gap: 10px; flex-wrap: wrap; }
      |.mp-sec-card-icon { flex-direction: row; align-items: center; justify-content: center; width: 28px; height: 28px; border-radius: 8px; background-color: var(--mp-brand-soft); color: var(--mp-brand); flex-shrink: 0; }
      |.mp-sec-card-foot { flex-direction: row; flex-wrap: wrap; align-items: center; justify-content: flex-end; gap: 8px; padding: 10px 0 0; border-width: 1px 0 0; border-style: solid; border-color: var(--mp-border) transparent transparent transparent; }
      |.mp-stepper { flex-direction: row; align-items: flex-start; justify-content: space-between; width: 100%; gap: 4px; padding: 8px 4px 4px; }
      |.mp-stepper-step { flex-direction: column; align-items: center; gap: 6px; flex-grow: 1; flex-basis: 0; text-align: center; }
      |.mp-stepper-vertical { flex-direction: column; gap: 0; padding: 4px 0; }
      |.mp-stepper-v-row { flex-direction: row; align-items: stretch; gap: 12px; width: 100%; }
      |.mp-stepper-dot { flex-direction: row; align-items: center; justify-content: center; width: 24px; height: 24px; border-radius: 999px; font-size: 11px; font-weight: 800; flex-shrink: 0; border-width: 2px; border-style: solid; }
      |.mp-split { flex-direction: row; width: 100%; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); border-radius: 14px; overflow: hidden; align-items: stretch; min-height: 220px; }
      |.mp-split-primary { flex-direction: column; flex-grow: 0; flex-shrink: 0; min-width: 0; overflow: auto; }
      |.mp-split-secondary { flex-direction: column; flex-grow: 1; flex-shrink: 1; flex-basis: 0; min-width: 0; overflow: auto; }
      |.mp-crumbs { flex-direction: row; flex-wrap: wrap; align-items: center; gap: 6px; font-size: 13px; color: var(--mp-ink-muted); }
      |.mp-crumb-btn { padding: 2px 4px; border-radius: 6px; border-width: 0; background-color: transparent; color: var(--mp-ink-secondary); font-size: 13px; font-weight: 600; cursor: pointer; }
      |.mp-crumb-btn:hover { background-color: var(--mp-surface-hover); color: var(--mp-brand); }
      |.mp-crumb-current { font-weight: 700; color: var(--mp-ink); }
      |.mp-kv { display: grid; grid-template-columns: repeat(auto-fit, minmax(140px, 1fr)); gap: 12px 20px; width: 100%; }
      |.mp-kv-item { flex-direction: column; gap: 2px; min-width: 0; }
      |.mp-kv-label { font-size: 11px; font-weight: 700; text-transform: uppercase; letter-spacing: 0.4px; color: var(--mp-ink-muted); }
      |.mp-kv-value { font-size: 14px; font-weight: 600; color: var(--mp-ink); word-break: break-word; }
      |.mp-dp-wrap { position: relative; width: 100%; }
      |.mp-dp-panel { position: absolute; top: calc(100% + 6px); left: 0; z-index: 65; width: 284px; max-width: 92vw; padding: 12px; border-radius: 14px; background-color: var(--mp-surface); color: var(--mp-ink); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); box-shadow: 0 18px 40px -8px var(--mp-shadow-lg); animation: mp-drop-in 140ms ease-out both; flex-direction: column; gap: 8px; }
      |.mp-dp-head { flex-direction: row; align-items: center; justify-content: space-between; gap: 6px; }
      |.mp-dp-grid { display: grid; grid-template-columns: repeat(7, 1fr); gap: 2px; width: 100%; }
      |.mp-dp-wd { text-align: center; font-size: 11px; font-weight: 700; color: var(--mp-ink-muted); padding: 4px 0; }
      |.mp-dp-day { flex-direction: row; align-items: center; justify-content: center; height: 32px; border-radius: 8px; border-width: 0; background-color: transparent; color: var(--mp-ink); font-size: 13px; font-weight: 500; cursor: pointer; transition: background-color 110ms ease-out; }
      |.mp-dp-day:hover { background-color: var(--mp-surface-hover); }
      |.mp-dp-day:disabled { opacity: 0.32; cursor: not-allowed; }
      |.mp-dp-day-today { font-weight: 800; color: var(--mp-brand); box-shadow: inset 0 0 0 1px var(--mp-brand-border); }
      |.mp-dp-day-sel { background-color: var(--mp-brand); color: #ffffff; font-weight: 700; }
      |.mp-dp-day-sel:hover { background-color: var(--mp-brand-hover); }
      |.mp-dp-day-inrange { background-color: var(--mp-brand-soft); color: var(--mp-brand-ink); border-radius: 4px; }
      |.mp-dp-foot { flex-direction: row; align-items: center; justify-content: space-between; gap: 8px; padding: 6px 0 0; border-width: 1px 0 0; border-style: solid; border-color: var(--mp-border) transparent transparent transparent; }
      |.mp-pill { flex-direction: row; align-items: center; gap: 6px; padding: 7px 14px; border-radius: 999px; font-size: 13px; font-weight: 600; background-color: var(--mp-surface); color: var(--mp-ink-secondary); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); cursor: pointer; transition: all 140ms ease-out; }
      |.mp-pill:hover { border-color: var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border); color: var(--mp-brand); background-color: var(--mp-brand-soft); }
      |.mp-pill-active { flex-direction: row; align-items: center; gap: 6px; padding: 7px 14px; border-radius: 999px; font-size: 13px; font-weight: 600; background-color: var(--mp-brand); color: #ffffff; border-width: 1px; border-style: solid; border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); cursor: pointer; }
      |.mp-input { width: 100%; padding: 10px 12px; border-radius: 10px; border-width: 1px; border-style: solid; border-color: var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong); background-color: var(--mp-surface); color: var(--mp-ink); font-size: 14px; line-height: 1.4; transition: all 120ms ease-out; }
      |.mp-input:hover { border-color: var(--mp-ink-muted) var(--mp-ink-muted) var(--mp-ink-muted) var(--mp-ink-muted); }
      |.mp-input:focus { border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |.mp-input-invalid { border-color: var(--mp-rose) var(--mp-rose) var(--mp-rose) var(--mp-rose); }
      |.mp-input-invalid:focus { border-color: var(--mp-rose) var(--mp-rose) var(--mp-rose) var(--mp-rose); box-shadow: 0 0 0 3px var(--mp-rose-ring); }
      |.mp-field-row { flex-direction: row; flex-wrap: wrap; gap: 12px; width: 100%; }
      |.mp-field { flex-direction: column; gap: 6px; flex-grow: 1; min-width: 0; }
      |.mp-field-head { flex-direction: row; align-items: center; justify-content: space-between; gap: 6px; width: 100%; }
      |.mp-field-label { flex-direction: row; align-items: center; gap: 4px; font-size: 13px; font-weight: 600; color: var(--mp-ink-secondary); line-height: 1.3; }
      |.mp-field-label-sm { font-size: 12px; }
      |.mp-field-required { color: var(--mp-rose); font-weight: 700; }
      |.mp-input-box { flex-direction: row; align-items: center; gap: 8px; width: 100%; min-height: 40px; padding: 0 11px; border-radius: 10px; border-width: 1px; border-style: solid; border-color: var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong); background-color: var(--mp-surface); color: var(--mp-ink); transition: border-color 120ms ease-out, box-shadow 120ms ease-out, background-color 120ms ease-out; }
      |.mp-input-box:hover { border-color: var(--mp-ink-muted) var(--mp-ink-muted) var(--mp-ink-muted) var(--mp-ink-muted); }
      |.mp-input-box:focus-within { border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |.mp-input-box-sm { min-height: 32px; padding: 0 9px; border-radius: 8px; gap: 6px; }
      |.mp-input-box-textarea { align-items: flex-start; padding: 8px 11px; min-height: auto; }
      |.mp-input-box-textarea.mp-input-box-sm { padding: 6px 9px; }
      |.mp-input-box-invalid { border-color: var(--mp-rose) var(--mp-rose) var(--mp-rose) var(--mp-rose); }
      |.mp-input-box-invalid:hover { border-color: var(--mp-rose) var(--mp-rose) var(--mp-rose) var(--mp-rose); }
      |.mp-input-box-invalid:focus-within { border-color: var(--mp-rose) var(--mp-rose) var(--mp-rose) var(--mp-rose); box-shadow: 0 0 0 3px var(--mp-rose-ring); }
      |.mp-input-box-warning { border-color: var(--mp-amber) var(--mp-amber) var(--mp-amber) var(--mp-amber); }
      |.mp-input-box-warning:hover { border-color: var(--mp-amber) var(--mp-amber) var(--mp-amber) var(--mp-amber); }
      |.mp-input-box-warning:focus-within { border-color: var(--mp-amber) var(--mp-amber) var(--mp-amber) var(--mp-amber); box-shadow: 0 0 0 3px var(--mp-amber-ring); }
      |.mp-input-box-valid { border-color: var(--mp-emerald) var(--mp-emerald) var(--mp-emerald) var(--mp-emerald); }
      |.mp-input-box-readonly { border-style: dashed; border-color: var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong); background-color: var(--mp-surface-alt); }
      |.mp-input-box-readonly:hover { border-color: var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong); }
      |.mp-input-box-disabled { background-color: var(--mp-surface-alt); color: var(--mp-ink-muted); opacity: 0.65; cursor: not-allowed; }
      |.mp-input-box-disabled:hover { border-color: var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong); }
      |.mp-input-native { flex-grow: 1; flex-shrink: 1; min-width: 0; width: 100%; padding: 8px 0; border-width: 0; border-style: none; border-color: transparent; background-color: transparent; color: var(--mp-ink); font-size: 14px; line-height: 1.4; outline: none; }
      |.mp-input-box-sm .mp-input-native { padding: 5px 0; font-size: 13px; }
      |.mp-input-box-textarea .mp-input-native { padding: 0; resize: vertical; }
      |.mp-input-box-disabled .mp-input-native { color: var(--mp-ink-muted); cursor: not-allowed; }
      |select.mp-input-native { -webkit-appearance: none; appearance: none; cursor: pointer; padding-right: 4px; }
      |.mp-input-box-disabled select.mp-input-native { cursor: not-allowed; }
      |.mp-input-box-readonly select.mp-input-native { cursor: default; pointer-events: none; }
      |.mp-input-addon { flex-direction: row; align-items: center; gap: 4px; flex-shrink: 0; color: var(--mp-ink-muted); font-size: 13px; font-weight: 600; white-space: nowrap; }
      |.mp-input-box-sm .mp-input-addon { font-size: 12px; }
      |.mp-input-action { flex-direction: row; align-items: center; justify-content: center; width: 24px; height: 24px; flex-shrink: 0; padding: 0; border-radius: 6px; border-width: 0; border-style: none; background-color: transparent; color: var(--mp-ink-muted); cursor: pointer; transition: all 110ms ease-out; }
      |.mp-input-action:hover { background-color: var(--mp-surface-hover); color: var(--mp-ink); }
      |.mp-input-action:disabled { opacity: 0.35; cursor: not-allowed; }
      |.mp-input-action:focus-visible { box-shadow: 0 0 0 2px var(--mp-focus-ring); }
      |.mp-input-steps { flex-direction: row; align-items: center; gap: 2px; flex-shrink: 0; }
      |.mp-field-foot { flex-direction: row; align-items: flex-start; justify-content: space-between; gap: 8px; width: 100%; min-height: 0; }
      |.mp-field-helper { font-size: 12px; color: var(--mp-ink-muted); line-height: 1.4; flex-grow: 1; min-width: 0; }
      |.mp-field-error { flex-direction: row; align-items: flex-start; gap: 5px; font-size: 12px; font-weight: 600; color: var(--mp-rose-ink); line-height: 1.4; flex-grow: 1; min-width: 0; }
      |.mp-field-warning { flex-direction: row; align-items: flex-start; gap: 5px; font-size: 12px; font-weight: 600; color: var(--mp-amber-ink); line-height: 1.4; flex-grow: 1; min-width: 0; }
      |.mp-field-success { flex-direction: row; align-items: flex-start; gap: 5px; font-size: 12px; font-weight: 600; color: var(--mp-emerald-ink); line-height: 1.4; flex-grow: 1; min-width: 0; }
      |.mp-field-counter { font-size: 11px; font-weight: 600; color: var(--mp-ink-muted); font-variant-numeric: tabular-nums; flex-shrink: 0; white-space: nowrap; }
      |.mp-field-counter-warn { color: var(--mp-amber-ink); }
      |.mp-field-counter-over { color: var(--mp-rose-ink); }
      |.mp-tooltip-wrap { position: relative; display: inline-flex; flex-direction: row; align-items: center; flex-shrink: 0; }
      |.mp-help-btn { flex-direction: row; align-items: center; justify-content: center; width: 18px; height: 18px; padding: 0; border-radius: 999px; border-width: 0; border-style: none; background-color: transparent; color: var(--mp-ink-muted); cursor: pointer; transition: color 120ms ease-out, background-color 120ms ease-out; }
      |.mp-help-btn:hover { color: var(--mp-brand); background-color: var(--mp-brand-soft); }
      |.mp-help-btn:focus-visible { box-shadow: 0 0 0 2px var(--mp-focus-ring); color: var(--mp-brand); }
      |.mp-tooltip-bubble { position: absolute; z-index: 75; width: max-content; max-width: 260px; padding: 6px 10px; border-radius: 8px; background-color: var(--mp-inverse-bg); color: var(--mp-inverse-ink); font-size: 12px; font-weight: 500; line-height: 1.4; white-space: normal; pointer-events: none; opacity: 0; visibility: hidden; transition: opacity 120ms ease-out; box-shadow: 0 10px 24px -6px var(--mp-shadow-lg); }
      |.mp-tooltip-wrap:hover > .mp-tooltip-bubble, .mp-tooltip-wrap:focus-within > .mp-tooltip-bubble { opacity: 1; visibility: visible; }
      |.mp-tooltip-top { bottom: calc(100% + 7px); left: 50%; transform: translate(-50%, 0); }
      |.mp-tooltip-bottom { top: calc(100% + 7px); left: 50%; transform: translate(-50%, 0); }
      |.mp-tooltip-left { right: calc(100% + 7px); top: 50%; transform: translate(0, -50%); }
      |.mp-tooltip-right { left: calc(100% + 7px); top: 50%; transform: translate(0, -50%); }
      |.mp-form-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; width: 100%; }
      |.mp-form-grid-1 { grid-template-columns: minmax(0, 1fr); }
      |.mp-form-grid-3 { grid-template-columns: repeat(3, minmax(0, 1fr)); }
      |.mp-form-grid-4 { grid-template-columns: repeat(4, minmax(0, 1fr)); }
      |.mp-form-span-2 { grid-column: span 2; }
      |.mp-form-span-full { grid-column: 1 / -1; }
      |.mp-form-section { flex-direction: column; gap: 12px; padding: 14px 0 0; border-width: 1px 0 0; border-style: solid; border-color: var(--mp-border) transparent transparent transparent; width: 100%; }
      |.mp-form-section-first { padding: 0; border-width: 0; }
      |.mp-form-section-title { font-size: 12px; font-weight: 800; color: var(--mp-ink-secondary); text-transform: uppercase; letter-spacing: 0.4px; }
      |.mp-form-actions { flex-direction: row; flex-wrap: wrap; align-items: center; gap: 8px; padding: 4px 0 0; }
      |.mp-error-summary { flex-direction: column; gap: 6px; padding: 11px 14px; border-radius: 12px; background-color: var(--mp-rose-soft); border-width: 1px; border-style: solid; border-color: var(--mp-rose-border) var(--mp-rose-border) var(--mp-rose-border) var(--mp-rose-border); color: var(--mp-rose-ink); font-size: 12.5px; width: 100%; }
      |.mp-error-summary-list { margin: 0; padding: 0 0 0 18px; list-style: disc; gap: 2px; }
      |.mp-error-summary-list li { display: list-item; }
      |.mp-lookup-row > .mp-input { flex-grow: 1; min-width: 0; }
      |.mp-modal-backdrop { position: fixed; top: 0; left: 0; right: 0; bottom: 0; z-index: 90; background-color: var(--mp-backdrop); animation: mp-fade-in 160ms ease-out both; flex-direction: row; align-items: center; justify-content: center; padding: 16px; }
      |.mp-modal { flex-direction: column; width: 520px; max-width: 100%; max-height: 92%; background-color: var(--mp-surface); color: var(--mp-ink); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); border-radius: 20px; padding: 24px; gap: 16px; overflow-y: auto; animation: mp-rise-in 200ms ease-out both; box-shadow: 0 24px 56px -12px var(--mp-shadow-lg); }
      |.mp-toast { position: fixed; bottom: 20px; right: 20px; z-index: 100; max-width: 420px; padding: 10px 10px 10px 14px; border-radius: 14px; background-color: var(--mp-inverse-bg); color: var(--mp-inverse-ink); font-size: 14px; font-weight: 600; animation: mp-rise-in 220ms ease-out both; box-shadow: 0 12px 32px -6px var(--mp-shadow-lg); }
      |.mp-tabs { flex-direction: row; flex-wrap: wrap; align-items: flex-end; gap: 4px; width: 100%; border-width: 0 0 1px; border-color: transparent transparent var(--mp-border-strong) transparent; }
      |.mp-tabs-sm { gap: 2px; border-width: 0 0 1px; border-color: transparent transparent var(--mp-border) transparent; }
      |.mp-tab { flex-direction: row; align-items: center; gap: 7px; padding: 9px 15px; border-radius: 8px 8px 0 0; background-color: transparent; color: var(--mp-ink-secondary); font-size: 13px; font-weight: 600; border-style: none; border-width: 0 0 2px; border-color: transparent; margin: 0 0 -1px; cursor: pointer; transition: all 140ms ease-out; }
      |.mp-tab:hover { background-color: var(--mp-surface-hover); color: var(--mp-ink); }
      |.mp-tab-sm { padding: 7px 12px; font-size: 12px; gap: 5px; }
      |.mp-tab-active { background-color: var(--mp-brand-soft); color: var(--mp-brand-ink); font-weight: 700; border-width: 0 0 2px; border-color: transparent transparent var(--mp-brand) transparent; }
      |.mp-tab-active:hover { background-color: var(--mp-brand-soft); color: var(--mp-brand-ink); }
      |.mp-action-menu-wrap { position: relative; flex-shrink: 0; }
      |.mp-action-menu-backdrop { position: fixed; top: 0; left: 0; right: 0; bottom: 0; z-index: 55; background-color: transparent; }
      |.mp-action-menu-panel { position: absolute; top: 100%; right: 0; z-index: 60; min-width: 200px; margin: 6px 0 0; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); border-radius: 12px; padding: 5px; animation: mp-drop-in 140ms ease-out both; box-shadow: 0 14px 34px -6px var(--mp-shadow-md); flex-direction: column; gap: 2px; }
      |.mp-action-menu-item { flex-direction: row; align-items: center; gap: 8px; width: 100%; padding: 8px 10px; border-radius: 7px; background-color: transparent; border-width: 0; border-style: none; border-color: transparent; color: var(--mp-ink); font-size: 13px; font-weight: 600; cursor: pointer; text-align: left; white-space: nowrap; transition: all 110ms ease-out; }
      |.mp-action-menu-item:hover { background-color: var(--mp-surface-alt); }
      |.mp-action-menu-item-primary { color: var(--mp-brand-ink); }
      |.mp-action-menu-item-primary:hover { background-color: var(--mp-brand-soft); }
      |.mp-action-menu-item-amber { color: var(--mp-amber-ink); }
      |.mp-action-menu-item-amber:hover { background-color: var(--mp-amber-soft); }
      |.mp-action-menu-item-danger { color: var(--mp-rose-ink); }
      |.mp-action-menu-item-danger:hover { background-color: var(--mp-rose-soft); }
      |.mp-action-menu-divider { width: 100%; height: 1px; background-color: var(--mp-border); margin: 3px 0; }
      |.mp-dt-root { flex-direction: column; width: 100%; gap: 12px; }
      |.mp-dt-header-top { flex-direction: row; align-items: center; justify-content: space-between; gap: 14px; width: 100%; }
      |.mp-dt-title-block { flex-direction: column; gap: 2px; flex-grow: 1; flex-shrink: 1; flex-basis: 0; min-width: 0; }
      |.mp-dt-controls { flex-direction: row; align-items: center; justify-content: flex-end; gap: 8px; flex-shrink: 0; }
      |.mp-dt-split { flex-direction: row; width: 100%; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); border-radius: 14px; box-shadow: 0 1px 4px 0 var(--mp-shadow-sm); align-items: stretch; min-height: 440px; }
      |.mp-dt-list-pane { flex-direction: column; flex-grow: 1; flex-shrink: 1; flex-basis: 0; min-width: 0; width: 100%; }
      |.mp-dt-list-pane-split { flex-grow: 0; flex-shrink: 0; }
      |.mp-dt-splitter { flex-direction: row; align-items: center; justify-content: center; width: 10px; flex-shrink: 0; background-color: var(--mp-surface-alt); border-width: 0 1px; border-color: transparent var(--mp-border) transparent var(--mp-border); cursor: grab; transition: all 120ms ease-out; }
      |.mp-dt-splitter:hover { background-color: var(--mp-brand-soft); border-color: var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border); }
      |.mp-dt-splitter-grip { width: 3px; height: 34px; border-radius: 999px; background-color: var(--mp-border-strong); }
      |.mp-dt-detail-pane { flex-direction: column; flex-grow: 1; flex-shrink: 1; flex-basis: 0; min-width: 0; background-color: var(--mp-surface); max-height: 78vh; }
      |.mp-dt-detail-header { flex-direction: row; justify-content: space-between; align-items: center; gap: 10px; padding: 9px 16px; background-color: var(--mp-surface-alt); border-width: 0 0 1px; border-color: transparent transparent var(--mp-border) transparent; flex-shrink: 0; }
      |.mp-dt-detail-body { flex-direction: column; flex-grow: 1; min-height: 0; overflow-y: auto; padding: 18px 20px; gap: 14px; }
      |.mp-dt-mobile-back { display: none; }
      |.mp-dt-header-filters { flex-direction: row; flex-wrap: wrap; align-items: center; gap: 10px; padding: 10px 14px; background-color: var(--mp-surface-alt); border-width: 0 0 1px; border-color: transparent transparent var(--mp-border) transparent; width: 100%; }
      |.mp-dt-filter-group { flex-direction: row; flex-wrap: wrap; align-items: center; gap: 6px; }
      |.mp-dt-filter-label { font-size: 11px; font-weight: 800; color: var(--mp-ink-muted); text-transform: uppercase; letter-spacing: 0.4px; margin: 0 2px 0 0; }
      |.mp-dt-check { flex-direction: row; align-items: center; gap: 6px; padding: 4px 9px; border-radius: 7px; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong); color: var(--mp-ink-secondary); font-size: 12px; font-weight: 600; cursor: pointer; transition: all 120ms ease-out; }
      |.mp-dt-check:hover { border-color: var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border); color: var(--mp-ink); }
      |.mp-dt-check-active { background-color: var(--mp-brand-soft); border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); color: var(--mp-brand-ink); font-weight: 700; }
      |.mp-dt-check-active:hover { background-color: var(--mp-brand-soft); border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); }
      |.mp-dt-check-box { flex-direction: row; align-items: center; justify-content: center; width: 14px; height: 14px; border-radius: 4px; border-width: 1px; border-style: solid; border-color: var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong); background-color: var(--mp-surface); font-size: 10px; font-weight: 800; line-height: 1; flex-shrink: 0; }
      |.mp-dt-check-box-checked { background-color: var(--mp-brand); border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); color: #ffffff; }
      |.mp-dt-ms-wrap { position: relative; min-width: 210px; max-width: 340px; flex-grow: 1; }
      |.mp-dt-ms-box { flex-direction: row; flex-wrap: wrap; align-items: center; gap: 4px; padding: 4px 8px; border-radius: 8px; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong); min-height: 34px; }
      |.mp-dt-ms-tag { flex-direction: row; align-items: center; gap: 4px; padding: 2px 7px; border-radius: 6px; background-color: var(--mp-brand-soft); color: var(--mp-brand-ink); border-width: 1px; border-style: solid; border-color: var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border); font-size: 11px; font-weight: 700; }
      |.mp-dt-ms-input { border-width: 0; border-style: none; border-color: transparent; background-color: transparent; color: var(--mp-ink); font-size: 12px; flex-grow: 1; min-width: 85px; padding: 3px 4px; }
      |.mp-dt-ms-menu { position: absolute; top: 100%; left: 0; right: 0; z-index: 45; margin: 4px 0 0; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong); border-radius: 10px; padding: 6px; box-shadow: 0 10px 28px 0 var(--mp-shadow-md); flex-direction: column; gap: 2px; max-height: 240px; overflow-y: auto; }
      |.mp-dt-ms-option { flex-direction: row; align-items: center; gap: 8px; width: 100%; padding: 6px 8px; border-radius: 7px; background-color: transparent; border-width: 0; border-style: none; border-color: transparent; color: var(--mp-ink); font-size: 12px; font-weight: 600; cursor: pointer; text-align: left; }
      |.mp-dt-ms-option:hover { background-color: var(--mp-surface-alt); }
      |.mp-dt-table-scroll { width: 100%; overflow-x: auto; }
      |.mp-dt-table { width: 100%; border-collapse: collapse; font-size: 13px; }
      |.mp-dt-th { padding: 10px 12px; background-color: var(--mp-surface-alt); color: var(--mp-ink-secondary); font-size: 11px; font-weight: 700; text-transform: uppercase; letter-spacing: 0.3px; border-width: 0 0 1px; border-color: transparent transparent var(--mp-border) transparent; }
      |.mp-dt-td { padding: 11px 12px; border-width: 0 0 1px; border-color: transparent transparent var(--mp-border) transparent; color: var(--mp-ink); }
      |.mp-dt-th-btn { flex-direction: row; align-items: center; gap: 4px; width: 100%; background-color: transparent; border-width: 0; border-style: none; border-color: transparent; padding: 0; color: var(--mp-ink-secondary); font-size: 11px; font-weight: 700; text-transform: uppercase; letter-spacing: 0.3px; cursor: pointer; }
      |.mp-dt-th-btn:hover { color: var(--mp-brand); }
      |.mp-dt-row { cursor: pointer; transition: all 120ms ease-out; }
      |.mp-dt-row:hover { background-color: var(--mp-surface-alt); }
      |.mp-dt-row-selected { background-color: var(--mp-brand-soft); }
      |.mp-dt-row-selected:hover { background-color: var(--mp-brand-soft); }
      |.mp-dt-pager { flex-direction: row; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 10px; padding: 10px 16px; border-width: 1px 0 0; border-color: var(--mp-border) transparent transparent transparent; }
      |.mp-icon { display: inline-flex; align-items: center; justify-content: center; flex-shrink: 0; line-height: 1; }
      |.mp-seg { flex-direction: row; align-items: center; gap: 2px; padding: 3px; border-radius: 11px; background-color: var(--mp-surface-alt); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); flex-shrink: 0; }
      |.mp-seg-btn { flex-direction: row; align-items: center; justify-content: center; gap: 6px; padding: 5px 10px; border-radius: 8px; background-color: transparent; border-width: 0; border-style: none; border-color: transparent; color: var(--mp-ink-muted); font-size: 12px; font-weight: 700; letter-spacing: 0.2px; line-height: 1.2; white-space: nowrap; cursor: pointer; transition: all 140ms ease-out; }
      |.mp-seg-btn:hover { color: var(--mp-ink); }
      |.mp-seg-btn-active { background-color: var(--mp-surface); color: var(--mp-ink); box-shadow: 0 1px 3px 0 var(--mp-shadow-md); }
      |.mp-seg-btn-active:hover { color: var(--mp-ink); }
      |.mp-seg-full { width: 100%; }
      |.mp-seg-full > .mp-seg-btn { flex-grow: 1; flex-basis: 0; }
      |.mp-btn-group { flex-direction: row; align-items: stretch; flex-shrink: 0; }
      |.mp-btn-group > .mp-btn { border-radius: 0; margin: 0 0 0 -1px; }
      |.mp-btn-group > .mp-btn:first-child { border-radius: 10px 0 0 10px; margin: 0; }
      |.mp-btn-group > .mp-btn:last-child { border-radius: 0 10px 10px 0; }
      |.mp-icon-btn { flex-direction: row; position: relative; align-items: center; justify-content: center; width: 38px; height: 38px; flex-shrink: 0; padding: 0; border-radius: 10px; background-color: transparent; border-width: 1px; border-style: solid; border-color: transparent; color: var(--mp-ink-secondary); cursor: pointer; transition: all 140ms ease-out; }
      |.mp-icon-btn:hover { background-color: var(--mp-surface-hover); color: var(--mp-ink); }
      |.mp-icon-btn:active { transform: translate(0, 1px); }
      |.mp-icon-btn-outline { background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); }
      |.mp-icon-btn-outline:hover { background-color: var(--mp-surface-alt); border-color: var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong); color: var(--mp-ink); }
      |.mp-icon-btn-sm { width: 30px; height: 30px; border-radius: 8px; }
      |.mp-count-badge { flex-direction: row; position: absolute; top: -5px; right: -5px; align-items: center; justify-content: center; min-width: 18px; height: 18px; padding: 0 5px; border-radius: 999px; background-color: var(--mp-rose); color: #ffffff; border-width: 2px; border-style: solid; border-color: var(--mp-surface) var(--mp-surface) var(--mp-surface) var(--mp-surface); font-size: 10px; font-weight: 800; line-height: 1; animation: mp-rise-in 180ms ease-out both; }
      |.mp-count-pill { flex-direction: row; align-items: center; justify-content: center; min-width: 20px; height: 20px; padding: 0 6px; border-radius: 999px; background-color: rgba(255, 255, 255, 0.24); color: #ffffff; font-size: 11px; font-weight: 800; line-height: 1; }
      |.mp-avatar { flex-direction: row; align-items: center; justify-content: center; width: 32px; height: 32px; flex-shrink: 0; border-radius: 999px; background: linear-gradient(to bottom right, #4F46E5 0%, #7C3AED 100%); color: #ffffff; font-size: 12px; font-weight: 800; letter-spacing: 0.3px; line-height: 1; }
      |.mp-avatar-sm { width: 24px; height: 24px; font-size: 10px; }
      |.mp-avatar-lg { width: 40px; height: 40px; font-size: 14px; }
      |.mp-page-title { margin: 0; font-size: 28px; font-weight: 800; letter-spacing: -0.5px; line-height: 1.2; color: var(--mp-ink); }
      |.mp-empty { flex-direction: column; align-items: center; justify-content: center; text-align: center; gap: 10px; padding: 48px 24px; border-radius: 18px; background-color: var(--mp-surface); border-width: 1px; border-style: dashed; border-color: var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong); }
      |.mp-empty-icon { flex-direction: row; align-items: center; justify-content: center; width: 52px; height: 52px; border-radius: 16px; background-color: var(--mp-brand-soft); color: var(--mp-brand); }
      |.mp-theme-menu { position: absolute; top: 100%; right: 0; z-index: 60; min-width: 170px; margin: 8px 0 0; padding: 5px; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); border-radius: 12px; animation: mp-drop-in 140ms ease-out both; box-shadow: 0 14px 34px -6px var(--mp-shadow-md); flex-direction: column; gap: 2px; }
      |.mp-show-sm { display: none; }
      |.mp-btn:focus-visible { box-shadow: 0 0 0 3px var(--mp-focus-ring); border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); }
      |.mp-icon-btn:focus-visible { box-shadow: 0 0 0 3px var(--mp-focus-ring); border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); }
      |.mp-seg-btn:focus-visible { box-shadow: 0 0 0 3px var(--mp-focus-ring); border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); }
      |.mp-pill:focus-visible { box-shadow: 0 0 0 3px var(--mp-focus-ring); border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); }
      |.mp-pill-active:focus-visible { box-shadow: 0 0 0 3px var(--mp-focus-ring); border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); }
      |.mp-tab:focus-visible { box-shadow: 0 0 0 3px var(--mp-focus-ring); border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); }
      |.mp-combo-trigger:focus-visible { box-shadow: 0 0 0 3px var(--mp-focus-ring); border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); }
      |.mp-action-menu-item:focus-visible { box-shadow: 0 0 0 3px var(--mp-focus-ring); border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); }
      |.mp-field-row > .mp-field { flex-grow: 1; flex-basis: 180px; }
      |@media (max-width: 960px) {
      |.mp-hide-md { display: none; }
      |.mp-mobile-only { display: flex; flex-direction: row; align-items: center; gap: 6px; }
      |.mp-dt-split { flex-direction: column; min-height: 0; }
      |.mp-dt-list-pane-split { display: none; }
      |.mp-dt-splitter { display: none; }
      |.mp-dt-detail-pane { width: 100%; flex-basis: auto; max-height: auto; }
      |.mp-dt-mobile-back { display: flex; flex-direction: row; align-items: center; gap: 6px; }
      |.mp-split { flex-direction: column; }
      |.mp-split-primary { width: 100% !important; }
      |}
      |@media (max-width: 640px) {
      |.mp-hide-sm { display: none; }
      |.mp-show-sm { display: inline-flex; }
      |.mp-page-title { font-size: 22px; }
      |.mp-toast { left: 12px; right: 12px; bottom: 12px; max-width: auto; }
      |.mp-card { padding: 14px; }
      |.mp-modal { padding: 18px; border-radius: 14px; }
      |.mp-dt-header-top { flex-direction: column; align-items: stretch; gap: 10px; }
      |.mp-dt-controls { flex-wrap: wrap; justify-content: flex-start; width: 100%; }
      |.mp-form-grid, .mp-form-grid-3, .mp-form-grid-4 { grid-template-columns: minmax(0, 1fr); }
      |.mp-form-span-2 { grid-column: span 1; }
      |}
      |""".stripMargin

  /** The toast's dismiss button: muted on the dark toast, brightening on hover. */
  private val toastCss: String =
    """.mp-toast-close { color: rgba(248, 250, 252, 0.72); }
      |.mp-toast-close:hover { background-color: rgba(255, 255, 255, 0.12); color: white; }
      |""".stripMargin

  /** Everything the kit renders: reset, tokens, motion and components. */
  val css: String = baseCss + themeCss + motionCss + "\n" + componentsCss + "\n" + toastCss

  /** `<body>` reset of full-page hosts (never applied by embeds such as the calculator widget). */
  val bodyCss: String =
    """body { margin: 0; padding: 0; background-color: var(--mp-canvas); color: var(--mp-ink); font-family: "Inter", "InterVariable", ui-sans-serif, system-ui, -apple-system, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif; }

      |""".stripMargin

  /** Storage key + `<html data-theme>` attribute name shared by every browser host. */
  val ThemeStorageKey: String = "mpbuilder.theme"

  /** Document-level CSS (native control color-scheme, selection, scrollbars, tabular numerals, reduced motion, custom
    * select chevron, tooltips, skeleton shimmer, network bar sweep).
    * Injected verbatim by full-page browser hosts, followed by the `documentCss` of the other UI libraries they
    * render; never by the embeddable calculator.
    */
  val documentCss: String =
    """html{-webkit-text-size-adjust:100%;color-scheme:light}
      |html[data-theme="dark"]{color-scheme:dark}
      |@media (prefers-color-scheme: dark){html[data-theme="system"]{color-scheme:dark}}
      |body{-webkit-font-smoothing:antialiased;-moz-osx-font-smoothing:grayscale;text-rendering:optimizeLegibility;font-feature-settings:"cv11","ss01","ss03"}
      |button,input,select,textarea{font:inherit;color:inherit}
      |::selection{background:var(--mp-brand-soft);color:var(--mp-ink)}
      |::placeholder{color:var(--mp-ink-muted);opacity:.85}
      |.mp-backdrop,.mp-modal-backdrop{-webkit-backdrop-filter:blur(3px);backdrop-filter:blur(3px)}
      |.mp-pd-bullets{gap:10px}.mp-pd-bullets li{display:flex;flex-direction:row;align-items:flex-start;gap:10px;font-size:14px;line-height:1.5;color:var(--mp-ink-secondary)}.mp-pd-bullets li>.mp-icon{color:var(--mp-emerald);margin-top:3px;flex-shrink:0}
      |table,.mp-num,.mp-kpi-card,.mp-dt-table{font-variant-numeric:tabular-nums}
      |.mp-icon svg{display:block;overflow:visible}
      |*{scrollbar-width:thin;scrollbar-color:var(--mp-border-strong) transparent}
      |select.mp-input{-webkit-appearance:none;appearance:none;padding-right:36px;background-image:url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='16' height='16' viewBox='0 0 24 24' fill='none' stroke='%2364748B' stroke-width='2' stroke-linecap='round' stroke-linejoin='round'%3E%3Cpath d='m6 9 6 6 6-6'/%3E%3C/svg%3E");background-repeat:no-repeat;background-position:right 12px center}
      |input[type="checkbox"],input[type="radio"]{accent-color:var(--mp-brand)}
      |[data-tooltip]{position:relative}
      |[data-tooltip]:hover::after,[data-tooltip]:focus-visible::after{content:attr(data-tooltip);position:absolute;top:calc(100% + 8px);right:0;white-space:nowrap;padding:5px 9px;border-radius:8px;background:var(--mp-inverse-bg);color:var(--mp-inverse-ink);font-size:12px;font-weight:600;line-height:1.2;box-shadow:0 8px 20px -6px var(--mp-shadow-lg);z-index:70;pointer-events:none;animation:mp-drop-in 120ms ease-out}
      |:focus:not(:focus-visible){outline:none}
      |@keyframes mp-skel-shimmer{from{background-position:150% 0}to{background-position:-50% 0}}
      |@keyframes mp-net-sweep{from{transform:translateX(-100%)}to{transform:translateX(250%)}}
      |.mp-skel{background-image:linear-gradient(90deg,transparent 0,var(--mp-surface-alt) 45%,transparent 90%);background-size:200% 100%;background-repeat:no-repeat;animation:mp-skel-shimmer 1.4s ease-in-out infinite}
      |.mp-net-bar-fill,.mp-upload-fill-indeterminate{animation:mp-net-sweep 1.1s cubic-bezier(.4,0,.2,1) infinite}
      |@media (prefers-reduced-motion: reduce){.mp-skel{animation:none!important;background-image:none}.mp-net-bar-fill,.mp-upload-fill-indeterminate{animation:none!important;width:100%;opacity:.55}}
      |@media (prefers-reduced-motion: reduce){*,*::before,*::after{animation-duration:1ms!important;animation-iteration-count:1!important;transition-duration:1ms!important;scroll-behavior:auto!important}}
      |""".stripMargin
