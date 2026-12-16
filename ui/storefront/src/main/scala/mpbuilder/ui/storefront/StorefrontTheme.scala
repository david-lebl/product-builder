package mpbuilder.ui.storefront

import mpbuilder.ui.configurator.ConfiguratorTheme
import mpbuilder.ui.kit.theme.KitTheme
import mpbuilder.ui.shared.theme.SharedTheme

/** CSS of the storefront (header, hero, catalog grid, product detail, Design Studio promo, cart drawer) and the full
  * CSS of the storefront page.
  *
  * Mobile-first breakpoints:
  *   - Desktop: > 960px (2-column configurator/checkout with sticky side summary, 3-col catalog cards)
  *   - Tablet:  <= 960px (stacked configurator/checkout, 2-col catalog cards, compact header)
  *   - Mobile:  <= 640px (single-column cards, full-width drawer/modal, touch-friendly >= 40px targets)
  */
object StorefrontTheme:

  val css: String =
    """.mp-app { flex-direction: column; min-height: 100vh; background-color: var(--mp-canvas); color: var(--mp-ink); font-family: "Inter", "InterVariable", ui-sans-serif, system-ui, -apple-system, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif; font-size: 15px; line-height: 1.55; }
      |.mp-container { flex-direction: column; width: 100%; max-width: 1240px; margin: 0 auto; padding: 0 24px; }
      |.mp-main { padding: 28px 24px 56px; flex-grow: 1; }
      |.mp-header { position: sticky; top: 0; z-index: 40; width: 100%; background-color: var(--mp-glass); border-width: 0 0 1px; border-color: transparent transparent var(--mp-border) transparent; }
      |.mp-header-inner { flex-direction: row; width: 100%; max-width: 1240px; margin: 0 auto; padding: 10px 24px; min-height: 64px; align-items: center; justify-content: space-between; gap: 16px; }
      |.mp-desktop-nav { flex-direction: row; gap: 4px; align-items: center; }
      |.mp-mobile-menu { flex-direction: column; width: 100%; background-color: var(--mp-surface); border-width: 1px 0 0; border-color: var(--mp-border) transparent transparent transparent; padding: 12px 20px; gap: 8px; max-height: 80vh; overflow-y: auto; }
      |.mp-hero { flex-direction: column; width: 100%; padding: 44px 40px; border-radius: 24px; background: linear-gradient(to bottom right, #312E81 0%, #4F46E5 55%, #7C3AED 100%); color: #ffffff; gap: 16px; overflow: hidden; box-shadow: 0 18px 40px -12px rgba(79, 70, 229, 0.45); }
      |.mp-hero-title { font-size: 36px; font-weight: 800; line-height: 1.15; letter-spacing: -0.6px; color: #ffffff; }
      |.mp-card-product { flex-direction: column; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); border-radius: 18px; padding: 0; gap: 0; flex-grow: 1; flex-shrink: 1; flex-basis: 300px; max-width: 420px; overflow: hidden; box-shadow: 0 1px 2px 0 var(--mp-shadow-sm); cursor: pointer; transition: all 180ms ease-out; }
      |.mp-card-product:hover { border-color: var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border); transform: translate(0, -3px); box-shadow: 0 14px 30px -8px var(--mp-shadow-md); }
      |.mp-card-grid { flex-direction: row; flex-wrap: wrap; gap: 18px; align-items: stretch; }
      |.mp-dock-error { flex-direction: row; align-items: center; gap: 8px; padding: 8px 14px; background-color: var(--mp-rose-soft); color: var(--mp-rose-ink); border-width: 0 0 1px; border-color: transparent transparent var(--mp-rose-border) transparent; font-size: 12px; font-weight: 600; line-height: 1.35; }
      |.mp-cart-line-actions { flex-direction: row; flex-wrap: wrap; align-items: center; gap: 4px; }
      |.mp-drawer { flex-direction: column; width: 460px; max-width: 100%; height: 100%; background-color: var(--mp-surface); border-width: 0 0 0 1px; border-color: transparent transparent transparent var(--mp-border); box-shadow: -12px 0 40px 0 var(--mp-shadow-lg); animation: mp-slide-in-right 220ms ease-out both; overflow: hidden; }
      |.mp-drawer-grabber { display: none; }
      |.mp-drawer-header { flex-direction: row; justify-content: space-between; align-items: center; gap: 12px; padding: 18px 20px; border-width: 0 0 1px; border-color: transparent transparent var(--mp-border) transparent; background-color: var(--mp-surface); flex-shrink: 0; }
      |.mp-drawer-body { flex-direction: column; gap: 16px; padding: 18px 20px; flex-grow: 1; min-height: 0; overflow-y: auto; }
      |.mp-drawer-footer { flex-direction: column; gap: 10px; padding: 14px 20px 16px; border-width: 1px 0 0; border-color: var(--mp-border) transparent transparent transparent; background-color: var(--mp-surface); flex-shrink: 0; box-shadow: 0 -8px 24px -12px var(--mp-shadow-md); }
      |.mp-drawer-cta { min-height: 48px; }
      |.mp-search { position: relative; flex-direction: row; align-items: center; width: 100%; min-width: 0; }
      |.mp-search-icon { position: absolute; left: 12px; top: 0; bottom: 0; flex-direction: row; align-items: center; color: var(--mp-ink-muted); }
      |.mp-search-input { padding: 10px 12px 10px 38px; }
      |.mp-product-visual { flex-direction: row; position: relative; align-items: center; justify-content: space-between; gap: 12px; height: 104px; padding: 18px 20px; overflow: hidden; border-width: 0 0 1px; border-color: transparent transparent var(--mp-border) transparent; }
      |.mp-product-visual-img { height: 176px; padding: 0; background-color: var(--mp-surface-alt); }
      |.mp-product-glyph { flex-direction: row; align-items: center; justify-content: center; width: 56px; height: 56px; border-radius: 16px; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); box-shadow: 0 6px 16px -6px var(--mp-shadow-md); }
      |.mp-product-body { flex-direction: column; gap: 10px; padding: 16px 20px 20px; flex-grow: 1; }
      |.mp-chip { display: inline-flex; align-items: center; gap: 5px; padding: 3px 9px; border-radius: 999px; background-color: var(--mp-surface-alt); color: var(--mp-ink-secondary); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); font-size: 12px; font-weight: 600; line-height: 1.2; white-space: nowrap; }
      |.mp-pd-breadcrumb { flex-direction: row; flex-wrap: wrap; align-items: center; gap: 8px; font-size: 13px; }
      |.mp-pd-crumb { flex-direction: row; align-items: center; gap: 6px; padding: 4px 8px; border-radius: 8px; background-color: transparent; border-width: 1px; border-style: solid; border-color: transparent; color: var(--mp-ink-secondary); font-size: 13px; font-weight: 600; cursor: pointer; }
      |.mp-pd-crumb:hover { background-color: var(--mp-surface-hover); color: var(--mp-ink); }
      |.mp-pd-top { flex-direction: row; align-items: flex-start; gap: 36px; width: 100%; }
      |.mp-pd-gallery { flex-direction: column; gap: 12px; flex-grow: 1; flex-shrink: 1; flex-basis: 0; min-width: 0; position: sticky; top: 82px; }
      |.mp-pd-media { flex-direction: row; position: relative; align-items: center; justify-content: center; width: 100%; height: 460px; border-radius: 22px; overflow: hidden; background-color: var(--mp-surface-alt); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); box-shadow: 0 18px 40px -24px var(--mp-shadow-md); }
      |.mp-pd-buy { flex-direction: column; gap: 22px; flex-grow: 1; flex-shrink: 1; flex-basis: 0; min-width: 0; max-width: 560px; }
      |.mp-pd-title { margin: 0; font-size: 34px; font-weight: 800; letter-spacing: -0.6px; line-height: 1.15; color: var(--mp-ink); }
      |.mp-pd-preset-list { flex-direction: column; gap: 8px; }
      |.mp-pd-preset { flex-direction: row; align-items: center; gap: 12px; width: 100%; padding: 12px 14px; border-radius: 14px; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); color: var(--mp-ink); text-align: left; cursor: pointer; transition: all 140ms ease-out; }
      |.mp-pd-preset:hover { border-color: var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border); background-color: var(--mp-surface-alt); }
      |.mp-pd-preset-active { background-color: var(--mp-brand-soft); border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |.mp-pd-preset-active:hover { background-color: var(--mp-brand-soft); border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); }
      |.mp-pd-radio { flex-direction: row; align-items: center; justify-content: center; width: 18px; height: 18px; flex-shrink: 0; border-radius: 999px; border-width: 2px; border-style: solid; border-color: var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong); background-color: var(--mp-surface); }
      |.mp-pd-preset-active .mp-pd-radio { border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); }
      |.mp-pd-radio-dot { width: 8px; height: 8px; border-radius: 999px; background-color: var(--mp-brand); }
      |.mp-pd-price-box { flex-direction: column; gap: 10px; padding: 18px 20px; border-radius: 16px; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); box-shadow: 0 1px 2px 0 var(--mp-shadow-sm); }
      |.mp-pd-price { font-size: 26px; font-weight: 800; letter-spacing: -0.6px; line-height: 1.1; color: var(--mp-ink); }
      |.mp-pd-paths { flex-direction: column; gap: 10px; }
      |.mp-pd-path { flex-direction: row; align-items: center; gap: 14px; width: 100%; padding: 16px 18px; border-radius: 16px; border-width: 1px; border-style: solid; border-color: transparent; color: #ffffff; text-align: left; text-decoration: none; cursor: pointer; transition: all 160ms ease-out; }
      |.mp-pd-path:active { transform: translate(0, 1px); }
      |.mp-pd-path-primary { background-color: var(--mp-brand); box-shadow: 0 10px 24px -10px rgba(79, 70, 229, 0.55); }
      |.mp-pd-path-primary:hover { background-color: var(--mp-brand-hover); box-shadow: 0 14px 30px -10px rgba(79, 70, 229, 0.7); transform: translate(0, -1px); }
      |.mp-pd-path-studio { background: linear-gradient(to right, #312E81 0%, #7C3AED 100%); box-shadow: 0 10px 24px -10px rgba(124, 58, 237, 0.55); }
      |.mp-pd-path-studio:hover { box-shadow: 0 14px 30px -10px rgba(124, 58, 237, 0.75); transform: translate(0, -1px); }
      |.mp-pd-path-icon { flex-direction: row; align-items: center; justify-content: center; width: 44px; height: 44px; flex-shrink: 0; border-radius: 12px; background-color: rgba(255, 255, 255, 0.18); }
      |.mp-pd-path-copy { flex-direction: column; gap: 3px; flex-grow: 1; min-width: 0; }
      |.mp-pd-path-title { font-size: 16px; font-weight: 700; line-height: 1.25; }
      |.mp-pd-path-desc { font-size: 13px; font-weight: 400; line-height: 1.45; color: rgba(255, 255, 255, 0.86); }
      |.mp-pd-path-arrow { flex-direction: row; align-items: center; flex-shrink: 0; opacity: 0.85; }
      |.mp-pd-link { background-color: transparent; border-width: 0; border-style: none; border-color: transparent; padding: 0; font-size: 13px; font-weight: 600; color: var(--mp-brand); cursor: pointer; text-decoration: underline; }
      |.mp-pd-link:hover { color: var(--mp-brand-hover); }
      |.mp-pd-qty { flex-direction: column; gap: 8px; padding: 0 0 12px; border-width: 0 0 1px; border-color: transparent transparent var(--mp-border) transparent; }
      |.mp-pd-qty-row { flex-direction: row; flex-wrap: wrap; align-items: center; gap: 6px; }
      |.mp-pd-qty-input { width: 96px; padding: 6px 10px; font-size: 13px; }
      |.mp-pd-quick { flex-direction: column; gap: 14px; padding: 18px; border-radius: 18px; background-color: var(--mp-surface-alt); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); }
      |.mp-pd-trust { flex-direction: row; flex-wrap: wrap; gap: 1px; border-radius: 16px; overflow: hidden; background-color: var(--mp-border); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); }
      |.mp-pd-trust-item { flex-direction: row; align-items: center; gap: 12px; padding: 16px 18px; background-color: var(--mp-surface); flex-grow: 1; flex-basis: 220px; }
      |.mp-pd-trust-icon { flex-direction: row; align-items: center; justify-content: center; width: 38px; height: 38px; flex-shrink: 0; border-radius: 12px; background-color: var(--mp-brand-soft); color: var(--mp-brand); }
      |.mp-pd-details { flex-direction: row; align-items: flex-start; gap: 24px; width: 100%; }
      |.mp-pd-details-main { flex-direction: column; gap: 24px; flex-grow: 1; flex-shrink: 1; flex-basis: 0; min-width: 0; }
      |.mp-pd-details-aside { flex-direction: column; gap: 24px; width: 360px; flex-shrink: 0; }
      |.mp-pd-compare { flex-direction: row; flex-wrap: wrap; gap: 14px; align-items: stretch; }
      |.mp-pd-compare-card { flex-direction: column; gap: 12px; padding: 16px 18px; border-radius: 16px; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); flex-grow: 1; flex-shrink: 1; flex-basis: 240px; min-width: 0; transition: all 140ms ease-out; }
      |.mp-pd-compare-card:hover { border-color: var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border); }
      |.mp-pd-compare-card-active { border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |.mp-pd-spec-row { flex-direction: row; justify-content: space-between; align-items: flex-start; gap: 16px; padding: 10px 0; border-width: 0 0 1px; border-color: transparent transparent var(--mp-border) transparent; }
      |.mp-pd-step-num { flex-direction: row; align-items: center; justify-content: center; width: 24px; height: 24px; flex-shrink: 0; border-radius: 999px; background-color: var(--mp-brand-soft); color: var(--mp-brand); font-size: 12px; font-weight: 800; }
      |.mp-studio-promo { flex-direction: row; align-items: center; gap: 32px; width: 100%; padding: 36px 40px; border-radius: 24px; overflow: hidden; color: #ffffff; background: linear-gradient(to bottom right, #7C3AED 0%, #4F46E5 60%, #312E81 100%); box-shadow: 0 18px 40px -14px rgba(124, 58, 237, 0.45); }
      |.mp-studio-copy { flex-direction: column; gap: 14px; flex-grow: 1; flex-shrink: 1; flex-basis: 0; min-width: 0; }
      |.mp-studio-eyebrow { flex-direction: row; align-items: center; align-self: flex-start; gap: 6px; padding: 5px 12px; border-radius: 999px; background-color: rgba(255, 255, 255, 0.16); border-width: 1px; border-style: solid; border-color: rgba(255, 255, 255, 0.24) rgba(255, 255, 255, 0.24) rgba(255, 255, 255, 0.24) rgba(255, 255, 255, 0.24); font-size: 12px; font-weight: 700; letter-spacing: 0.4px; }
      |.mp-studio-title { margin: 0; font-size: 28px; font-weight: 800; letter-spacing: -0.5px; line-height: 1.2; color: #ffffff; }
      |.mp-studio-feat-icon { flex-direction: row; align-items: center; justify-content: center; width: 26px; height: 26px; flex-shrink: 0; border-radius: 8px; background-color: rgba(255, 255, 255, 0.16); }
      |.mp-studio-cta { background-color: #ffffff; color: #312E81; padding: 12px 20px; border-radius: 12px; font-weight: 700; box-shadow: 0 8px 20px -6px rgba(15, 23, 42, 0.35); }
      |.mp-studio-cta:hover { background-color: #EEF2FF; }
      |.mp-studio-visual { flex-direction: row; justify-content: center; flex-shrink: 0; width: 380px; }
      |.mp-studio-window { flex-direction: column; width: 100%; border-radius: 16px; overflow: hidden; background-color: rgba(255, 255, 255, 0.1); border-width: 1px; border-style: solid; border-color: rgba(255, 255, 255, 0.28) rgba(255, 255, 255, 0.28) rgba(255, 255, 255, 0.28) rgba(255, 255, 255, 0.28); box-shadow: 0 24px 48px -16px rgba(15, 23, 42, 0.55); }
      |.mp-studio-window-bar { flex-direction: row; gap: 6px; padding: 10px 12px; background-color: rgba(255, 255, 255, 0.12); border-width: 0 0 1px; border-color: transparent transparent rgba(255, 255, 255, 0.18) transparent; }
      |.mp-studio-window-body { flex-direction: row; align-items: stretch; height: 210px; }
      |.mp-studio-tools { flex-direction: column; gap: 10px; padding: 12px 10px; border-width: 0 1px 0 0; border-color: transparent rgba(255, 255, 255, 0.18) transparent transparent; color: rgba(255, 255, 255, 0.9); }
      |.mp-studio-canvas { flex-direction: row; align-items: center; justify-content: center; flex-grow: 1; padding: 18px; }
      |.mp-studio-card { flex-direction: row; gap: 12px; align-items: center; width: 230px; height: 132px; padding: 14px; border-radius: 8px; background-color: #ffffff; box-shadow: 0 14px 28px -10px rgba(15, 23, 42, 0.5); }
      |.mp-studio-card-photo { width: 80px; height: 100px; flex-shrink: 0; border-radius: 6px; background: linear-gradient(to bottom right, #F472B6 0%, #6366F1 100%); }
      |.mp-studio-card-lines { flex-direction: column; gap: 8px; flex-grow: 1; }
      |.mp-eyebrow { font-size: 11px; font-weight: 800; letter-spacing: 0.8px; text-transform: uppercase; color: var(--mp-brand); }
      |.mp-assistant-launcher { position: fixed; right: 24px; bottom: 24px; z-index: 60; flex-direction: row; align-items: center; justify-content: center; gap: 8px; padding: 12px 18px; border-radius: 999px; border: 0; background-color: var(--mp-brand); color: #fff; font-size: 14px; font-weight: 700; cursor: pointer; box-shadow: 0 12px 28px -8px var(--mp-shadow-lg); }
      |.mp-assistant-launcher:hover { background-color: var(--mp-brand-hover); }
      |.mp-assistant-launcher-open { width: 56px; height: 56px; padding: 0; }
      |.mp-assistant-window { position: fixed; right: 24px; bottom: 92px; z-index: 61; flex-direction: column; width: 380px; height: 600px; max-height: 78vh; background-color: var(--mp-surface); border: 1px solid var(--mp-border); border-radius: 18px; box-shadow: 0 24px 60px -12px var(--mp-shadow-lg); overflow: hidden; animation: mp-rise-in 180ms ease-out both; }
      |.mp-assistant-header { flex-direction: row; justify-content: space-between; align-items: center; gap: 10px; padding: 12px 12px 12px 16px; border-bottom: 1px solid var(--mp-border); flex-shrink: 0; }
      |.mp-assistant-title { margin: 0; font-size: 15px; font-weight: 800; color: var(--mp-ink); }
      |.mp-assistant-avatar { flex-direction: row; align-items: center; justify-content: center; width: 36px; height: 36px; flex-shrink: 0; border-radius: 10px; background-color: var(--mp-brand-soft); color: var(--mp-brand); }
      |.mp-assistant-badge { font-size: 11px; font-weight: 800; letter-spacing: 0.6px; text-transform: uppercase; color: var(--mp-violet); }
      |.mp-assistant-disclosure { padding: 6px 16px; font-size: 12px; line-height: 1.45; color: var(--mp-ink-muted); background-color: var(--mp-surface-alt); border-bottom: 1px solid var(--mp-border); flex-shrink: 0; }
      |.mp-assistant-gate { flex-direction: column; flex-grow: 1; align-items: center; justify-content: center; text-align: center; gap: 12px; padding: 20px; }
      |.mp-assistant-gate-icon { flex-direction: row; align-items: center; justify-content: center; width: 48px; height: 48px; border-radius: 999px; background-color: var(--mp-brand-soft); color: var(--mp-brand); }
      |.mp-assistant-body { flex-direction: column-reverse; flex-grow: 1; min-height: 0; overflow-y: auto; padding: 14px; }
      |.mp-assistant-footer { flex-direction: column; padding: 10px 12px; border-top: 1px solid var(--mp-border); background-color: var(--mp-surface); flex-shrink: 0; }
      |.mp-assistant-thread { flex-direction: column; gap: 10px; }
      |.mp-assistant-msg { flex-direction: column; gap: 10px; max-width: 90%; padding: 10px 14px; font-size: 14px; line-height: 1.5; }
      |.mp-assistant-msg-shopper { align-self: flex-end; background-color: var(--mp-brand); color: #fff; border-radius: 14px 14px 4px 14px; }
      |.mp-assistant-msg-bot { align-self: flex-start; background-color: var(--mp-surface-alt); color: var(--mp-ink); border: 1px solid var(--mp-border); border-radius: 14px 14px 14px 4px; }
      |.mp-assistant-chips { flex-direction: row; flex-wrap: wrap; gap: 6px; align-self: flex-start; }
      |.mp-assistant-chip { padding: 6px 12px; border-radius: 999px; border: 1px solid var(--mp-brand-border); background-color: var(--mp-surface); color: var(--mp-brand-ink); font-size: 13px; font-weight: 600; cursor: pointer; }
      |.mp-assistant-chip:hover { background-color: var(--mp-brand-soft); }
      |.mp-assistant-typing { flex-direction: row; gap: 5px; align-items: center; padding: 14px 16px; }
      |.mp-assistant-failed { flex-direction: row; flex-wrap: wrap; gap: 8px; align-items: center; font-size: 13px; color: var(--mp-rose-ink); }
      |.mp-assistant-proposal { flex-direction: column; gap: 10px; padding: 14px; border-radius: 12px; background-color: var(--mp-surface); border: 1px solid var(--mp-brand-border); min-width: 0; }
      |.mp-assistant-proposal-head { flex-direction: column; gap: 2px; }
      |.mp-assistant-proposal-price { flex-direction: row; justify-content: space-between; align-items: flex-end; gap: 10px; padding-top: 10px; border-top: 1px solid var(--mp-border); }
      |.mp-assistant-proposal-total { font-size: 20px; font-weight: 800; color: var(--mp-ink); }
      |.mp-assistant-proposal-speed { padding: 3px 9px; border-radius: 999px; background-color: var(--mp-brand-soft); color: var(--mp-brand-ink); font-size: 12px; font-weight: 700; }
      |.mp-assistant-apply { width: 100%; }
      |.mp-assistant-compose { flex-direction: row; gap: 8px; align-items: center; }
      |.mp-assistant-input { flex-grow: 1; min-width: 0; }
      |.mp-assistant-send { flex-shrink: 0; padding: 10px 14px; }
      |@media (max-width: 1200px) {
      |.mp-nav-label { position: absolute; width: 1px; height: 1px; padding: 0; margin: -1px; overflow: hidden; white-space: nowrap; border-width: 0; border-style: none; border-color: transparent; opacity: 0; }
      |}
      |@media (max-width: 960px) {
      |.mp-desktop-nav { display: none; }
      |.mp-hero-title { font-size: 28px; }
      |.mp-pd-top { flex-direction: column; gap: 24px; }
      |.mp-pd-gallery { width: 100%; flex-basis: auto; position: relative; top: 0; }
      |.mp-pd-buy { width: 100%; flex-basis: auto; max-width: 100%; }
      |.mp-pd-media { height: 360px; }
      |.mp-pd-details { flex-direction: column; }
      |.mp-pd-details-main { width: 100%; flex-basis: auto; }
      |.mp-pd-details-aside { width: 100%; }
      |.mp-studio-promo { flex-direction: column; align-items: stretch; padding: 28px 24px; }
      |.mp-studio-visual { width: 100%; }
      |.mp-assistant-launcher { bottom: 128px; right: 16px; }
      |.mp-assistant-window { bottom: 196px; right: 16px; max-height: 62vh; }
      |}
      |@media (max-width: 640px) {
      |.mp-container { padding: 0 14px; }
      |.mp-main { padding: 18px 14px 40px; }
      |.mp-product-visual { height: 88px; }
      |.mp-product-visual-img { height: 148px; }
      |.mp-cart-backdrop { flex-direction: column; justify-content: flex-end; }
      |.mp-drawer { width: 100%; height: auto; max-height: 92%; border-width: 1px 0 0 1px; border-color: var(--mp-border) transparent transparent transparent; border-radius: 20px 20px 0 0; box-shadow: 0 -12px 40px 0 var(--mp-shadow-lg); animation: mp-slide-up 240ms ease-out both; }
      |.mp-drawer-grabber { display: block; width: 40px; height: 4px; border-radius: 999px; background-color: var(--mp-border-strong); margin: 10px auto 2px; flex-shrink: 0; }
      |.mp-drawer-header { padding: 10px 16px 12px; }
      |.mp-drawer-body { padding: 14px 16px; }
      |.mp-drawer-footer { padding: 12px 16px 14px; }
      |.mp-header-inner { padding: 10px 14px; gap: 8px; }
      |.mp-hero { padding: 28px 20px; border-radius: 18px; }
      |.mp-hero-title { font-size: 24px; }
      |.mp-pd-media { height: 260px; border-radius: 16px; }
      |.mp-pd-title { font-size: 26px; }
      |.mp-pd-price { font-size: 24px; }
      |.mp-pd-path { padding: 14px; gap: 12px; }
      |.mp-pd-quick { padding: 14px; }
      |.mp-studio-promo { padding: 24px 18px; border-radius: 18px; }
      |.mp-studio-title { font-size: 22px; }
      |.mp-studio-visual { display: none; }
      |.mp-card-product { flex-basis: 100%; max-width: 100%; }
      |.mp-assistant-window { top: 0; right: 0; bottom: 0; left: 0; width: 100%; height: 100%; max-height: 100%; border-radius: 0; border-width: 0; animation: mp-slide-up 240ms ease-out both; }
      |.mp-assistant-launcher { padding: 14px; }
      |.mp-assistant-launcher-label { position: absolute; width: 1px; height: 1px; padding: 0; margin: -1px; overflow: hidden; white-space: nowrap; border-width: 0; }
      |}
      |""".stripMargin

  /** Hover states of the header logo and the hero call-to-action buttons. */
  private val hoverCss: String =
    """.mp-hover-clear:hover { background-color: transparent; }
      |.mp-hero-cta-light:hover { background-color: #EEF2FF; }
      |.mp-hero-cta-glass:hover { background-color: rgba(255, 255, 255, 0.2); }
      |""".stripMargin

  /** Document-level CSS of these components (see `KitTheme.documentCss`). */
  val documentCss: String =
    """.mp-hero{position:relative;isolation:isolate}
      |.mp-hero::before{content:"";position:absolute;width:520px;height:520px;right:-140px;top:-220px;border-radius:50%;background:radial-gradient(closest-side,rgba(255,255,255,.22),rgba(255,255,255,0));z-index:-1;pointer-events:none}
      |.mp-hero::after{content:"";position:absolute;inset:0;background-image:radial-gradient(rgba(255,255,255,.14) 1px,transparent 1px);background-size:18px 18px;-webkit-mask-image:linear-gradient(to left,#000,transparent 70%);mask-image:linear-gradient(to left,#000,transparent 70%);z-index:-1;pointer-events:none}
      |.mp-product-visual:not(.mp-product-visual-img)::after{content:"";position:absolute;inset:0;background-image:radial-gradient(currentColor 1px,transparent 1px);background-size:14px 14px;opacity:.12;-webkit-mask-image:linear-gradient(to left,#000,transparent 75%);mask-image:linear-gradient(to left,#000,transparent 75%);pointer-events:none}
      |.mp-product-img{width:100%;height:100%;object-fit:cover;display:block}
      |.mp-pd-bullets,.mp-pd-facts,.mp-pd-steps,.mp-studio-feats{list-style:none;margin:0;padding:0;display:flex;flex-direction:column}
      |.mp-pd-facts{gap:7px;flex-grow:1}.mp-pd-facts li{display:flex;flex-direction:row;align-items:flex-start;gap:8px;font-size:13px;line-height:1.4;color:var(--mp-ink-secondary)}
      |.mp-pd-steps{gap:12px}.mp-pd-steps li{display:flex;flex-direction:row;align-items:flex-start;gap:12px}
      |.mp-studio-feats{flex-direction:row;flex-wrap:wrap;gap:10px 18px}.mp-studio-feats li{display:flex;flex-direction:row;align-items:center;gap:8px;font-size:14px;font-weight:600;color:#fff}
      |.mp-pd-spec-row:last-child{border-bottom:0}
      |.mp-pd-media-glyph::after{content:"";position:absolute;inset:0;background-image:radial-gradient(currentColor 1px,transparent 1px);background-size:16px 16px;opacity:.14;pointer-events:none}
      |.mp-studio-promo{position:relative;isolation:isolate}
      |.mp-studio-promo::after{content:"";position:absolute;inset:0;background-image:radial-gradient(rgba(255,255,255,.14) 1px,transparent 1px);background-size:18px 18px;-webkit-mask-image:linear-gradient(to right,#000,transparent 65%);mask-image:linear-gradient(to right,#000,transparent 65%);z-index:-1;pointer-events:none}
      |.mp-studio-window-bar span{width:9px;height:9px;border-radius:50%;background:rgba(255,255,255,.45)}
      |.mp-studio-tools span{display:flex;align-items:center;justify-content:center;width:28px;height:28px;border-radius:8px;background:rgba(255,255,255,.12)}.mp-studio-tools span:first-child{background:#fff;color:#4F46E5}
      |.mp-studio-card{outline:1px dashed rgba(236,72,153,.7);outline-offset:6px}
      |.mp-studio-card-lines span{display:block;height:8px;border-radius:4px;background:#E2E8F0}.mp-studio-card-lines span:first-child{height:12px;width:85%;background:#312E81}.mp-studio-card-lines span:nth-child(2){width:65%}.mp-studio-card-lines span:nth-child(3){width:45%;background:#C4B5FD}
      |.mp-drawer-footer{padding-bottom:calc(16px + env(safe-area-inset-bottom))}
      |.mp-assistant-proposal-specs{list-style:none;margin:0;padding:0;display:flex;flex-direction:column;gap:3px;font-size:13px;line-height:1.4;color:var(--mp-ink-secondary)}
      |.mp-assistant-typing span{width:7px;height:7px;border-radius:50%;background:var(--mp-ink-muted);animation:mp-assistant-dot 1.2s ease-in-out infinite}
      |.mp-assistant-typing span:nth-child(2){animation-delay:.15s}.mp-assistant-typing span:nth-child(3){animation-delay:.3s}
      |@keyframes mp-assistant-dot{0%,80%,100%{opacity:.3;transform:translateY(0)}40%{opacity:1;transform:translateY(-3px)}}
      |@media (max-width:640px){.mp-assistant-footer{padding-bottom:calc(10px + env(safe-area-inset-bottom))}}
      |""".stripMargin

  /** Everything the storefront page renders: `<body>` reset, kit, shared widgets, configurator and storefront. */
  val pageCss: String =
    KitTheme.bodyCss + "\n" + KitTheme.css + "\n" + SharedTheme.css + "\n" + ConfiguratorTheme.css + "\n" + css + "\n" + hoverCss

  /** Document-level CSS of the storefront page (kit + shared + configurator + storefront). */
  val pageDocumentCss: String =
    KitTheme.documentCss + SharedTheme.documentCss + ConfiguratorTheme.documentCss + documentCss
