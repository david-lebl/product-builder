package mpbuilder.ui.configurator

/** CSS of the product configurator: split layout, option grid, material swatches, sticky price dock, re-opened cart
  * line banner.
  */
object ConfiguratorTheme:

  val css: String =
    """.mp-skel-btn { border-radius: 12px; }
      |.mp-option-grid { flex-direction: row; flex-wrap: wrap; gap: 10px; align-items: stretch; }
      |.mp-option-card-active { flex-direction: column; background-color: var(--mp-brand-soft); border-width: 2px; border-style: solid; border-color: var(--mp-brand) var(--mp-brand) var(--mp-brand) var(--mp-brand); border-radius: 12px; padding: 11px 13px; gap: 4px; flex-grow: 1; flex-basis: 200px; align-items: stretch; cursor: pointer; text-align: left; color: var(--mp-ink); box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |.mp-finish-toggle { justify-content: space-between; gap: 12px; width: 100%; padding: 0; border-width: 0; background-color: transparent; color: inherit; font-family: inherit; text-align: left; cursor: pointer; }
      |.mp-finish-toggle:focus-visible { outline: none; border-radius: 8px; box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |.mp-combo-weight { padding: 3px 8px; border-radius: 999px; background-color: var(--mp-surface-alt); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); font-size: 12px; font-weight: 700; color: var(--mp-ink-secondary); white-space: nowrap; }
      |.mp-combo-swatch { width: 30px; height: 30px; border-radius: 8px; border-width: 1px; border-style: solid; border-color: var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong) var(--mp-border-strong); flex-shrink: 0; }
      |.mp-swatch-uncoated { background: linear-gradient(to bottom right, #FAFAF7 0%, #E7E5DE 100%); }
      |.mp-swatch-coatedgloss { background: linear-gradient(to bottom right, #FFFFFF 0%, #C7D2FE 100%); }
      |.mp-swatch-coatedsilk { background: linear-gradient(to bottom right, #F8FAFC 0%, #DDE3EC 100%); }
      |.mp-swatch-coatedmatte { background: linear-gradient(to bottom right, #F1F2F4 0%, #D4D7DD 100%); }
      |.mp-swatch-naturaltextured { background: linear-gradient(to bottom right, #E9D8B8 0%, #B9946A 100%); }
      |.mp-swatch-transparentfilm { background: linear-gradient(to bottom right, #E0F2FE 0%, #F8FAFC 100%); }
      |.mp-swatch-metallic { background: linear-gradient(to bottom right, #E5E7EB 0%, #9CA3AF 100%); }
      |.mp-swatch-glazed { background: linear-gradient(to bottom right, #FFFFFF 0%, #BFDBFE 100%); }
      |.mp-weight-variants { flex-direction: row; flex-wrap: wrap; align-items: center; gap: 8px; }
      |.mp-split-layout { flex-direction: row; width: 100%; gap: 24px; align-items: flex-start; }
      |.mp-split-main { flex-direction: column; flex-grow: 1; flex-shrink: 1; min-width: 0; gap: 20px; }
      |.mp-split-aside { flex-direction: column; width: 380px; flex-shrink: 0; position: sticky; top: 82px; gap: 16px; }
      |.mp-dock { display: none; }
      |.mp-dock-backdrop { display: none; }
      |.mp-dock-bar { flex-direction: row; align-items: center; gap: 10px; padding: 8px 8px 8px 6px; background-color: var(--mp-surface); }
      |.mp-dock-toggle { flex-direction: row; align-items: center; gap: 8px; flex-grow: 1; min-width: 0; min-height: 48px; padding: 4px 8px; border-radius: 12px; background-color: transparent; border-width: 0; border-style: solid; border-color: transparent; color: var(--mp-ink); text-align: left; cursor: pointer; }
      |.mp-dock-toggle:hover { background-color: var(--mp-surface-hover); }
      |.mp-dock-chevron { flex-direction: row; align-items: center; justify-content: center; width: 30px; height: 30px; flex-shrink: 0; border-radius: 999px; background-color: var(--mp-surface-alt); color: var(--mp-ink-secondary); }
      |.mp-dock-label { font-size: 11px; font-weight: 600; color: var(--mp-ink-muted); letter-spacing: 0.3px; line-height: 1.2; }
      |.mp-dock-price { font-size: 20px; font-weight: 800; color: var(--mp-ink); line-height: 1.2; letter-spacing: -0.3px; }
      |.mp-dock-sub { font-size: 12px; font-weight: 600; color: var(--mp-brand); line-height: 1.2; }
      |.mp-dock-cta { flex-shrink: 0; min-height: 48px; padding: 10px 18px; border-radius: 12px; font-size: 15px; }
      |.mp-dock-sheet { flex-direction: column; gap: 14px; padding: 6px 16px 16px; max-height: 62vh; overflow-y: auto; background-color: var(--mp-surface); border-width: 0 0 1px; border-color: transparent transparent var(--mp-border) transparent; animation: mp-rise-in 200ms ease-out backwards; }
      |.mp-dock-grabber { width: 40px; height: 4px; border-radius: 999px; background-color: var(--mp-border-strong); margin: 4px auto 0; flex-shrink: 0; }
      |.mp-cfg-line-banner { flex-direction: row; align-items: center; gap: 12px; padding: 12px 14px; border-radius: 12px; background-color: var(--mp-brand-soft); color: var(--mp-brand-ink); border-width: 1px; border-style: solid; border-color: var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border); }
      |.mp-cfg-line-banner-icon { flex-direction: row; align-items: center; justify-content: center; width: 34px; height: 34px; flex-shrink: 0; border-radius: 999px; background-color: var(--mp-surface); color: var(--mp-brand); }
      |@media (max-width: 960px) {
      |.mp-split-layout { flex-direction: column; gap: 20px; }
      |.mp-split-aside { width: 100%; position: relative; top: 0; }
      |.mp-dock-aside { display: none; }
      |.mp-dock { display: flex; flex-direction: column; position: sticky; bottom: 12px; z-index: 46; width: 100%; background-color: var(--mp-surface); border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); border-radius: 18px; overflow: hidden; box-shadow: 0 18px 48px -12px var(--mp-shadow-lg); }
      |.mp-dock-open { border-color: var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border) var(--mp-brand-border); }
      |.mp-dock-backdrop { display: block; position: fixed; top: 0; left: 0; right: 0; bottom: 0; z-index: 45; background-color: var(--mp-backdrop); animation: mp-fade-in 160ms ease-out backwards; }
      |}
      |@media (max-width: 640px) {
      |.mp-dock { bottom: 8px; border-radius: 16px; }
      |.mp-dock-price { font-size: 19px; }
      |.mp-dock-cta { padding: 10px 14px; }
      |.mp-option-card-active { flex-basis: 140px; }
      |}
      |""".stripMargin

  /** Document-level CSS of these components (see `KitTheme.documentCss`). */
  val documentCss: String =
    """.mp-dock{margin-bottom:env(safe-area-inset-bottom)}
      |.mp-dock-toggle{-webkit-tap-highlight-color:transparent}
      |.mp-dock-chevron{transition:transform .2s ease}
      |.mp-dock-toggle:active .mp-dock-chevron{transform:scale(.9)}
      |""".stripMargin
