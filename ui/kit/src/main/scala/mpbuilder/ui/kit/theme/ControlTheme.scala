package mpbuilder.ui.kit.theme

/** CSS of `Slider`, `ColorPicker`, `InlineEdit` and `CopyButton`; part of `KitTheme.css`, after `FieldTheme`. */
object ControlTheme:

  /** The thumb's centre does not reach the ends of the track; `--fill` is the part of the way, 0 to 1. */
  private val filled =
    "linear-gradient(to right, var(--mp-brand) calc(9px + (100% - 18px) * var(--fill, 0)), var(--mp-border-strong) 0)"

  private val track = s"height: 6px; border: 0 none transparent; border-radius: 999px; background: $filled;"

  private val thumb =
    "box-sizing: border-box; width: 18px; height: 18px; border: 2px solid var(--mp-brand); border-radius: 999px; background-color: var(--mp-surface); box-shadow: 0 1px 3px var(--mp-shadow-md); transition: box-shadow 120ms ease-out;"

  // An unknown pseudo-element would drop the whole rule, so each browser has its own.
  private val slider: String =
    s""".mp-input-native.mp-slider { appearance: none; -webkit-appearance: none; height: 24px; margin: 0; padding: 0; cursor: pointer; touch-action: pan-y; }
       |.mp-slider::-webkit-slider-runnable-track { $track }
       |.mp-slider::-moz-range-track { $track }
       |.mp-slider::-webkit-slider-thumb { -webkit-appearance: none; margin-top: -6px; $thumb }
       |.mp-slider::-moz-range-thumb { $thumb }
       |.mp-slider:focus-visible::-webkit-slider-thumb { box-shadow: 0 0 0 4px var(--mp-focus-ring); }
       |.mp-slider:focus-visible::-moz-range-thumb { box-shadow: 0 0 0 4px var(--mp-focus-ring); }
       |.mp-input-native.mp-slider:disabled { cursor: not-allowed; }
       |.mp-input-native.mp-slider[aria-readonly="true"] { cursor: default; }
       |.mp-slider-value { justify-content: flex-end; flex-shrink: 0; color: var(--mp-ink); font-size: 13px; font-weight: 600; font-variant-numeric: tabular-nums; white-space: nowrap; }
       |""".stripMargin

  private val color: String =
    """.mp-color { gap: 10px; width: 100%; }
      |.mp-color-well { appearance: none; -webkit-appearance: none; width: 24px; height: 24px; flex-shrink: 0; padding: 0; border: 1px solid var(--mp-border-strong); border-radius: 6px; background-color: transparent; overflow: hidden; cursor: pointer; }
      |.mp-color-well::-webkit-color-swatch-wrapper { padding: 0; }
      |.mp-color-well::-webkit-color-swatch { border: 0 none transparent; border-radius: 0; }
      |.mp-color-well::-moz-color-swatch { border: 0 none transparent; border-radius: 0; }
      |.mp-color-well-none { border-style: dashed; }
      |.mp-color-well-none::-webkit-color-swatch { visibility: hidden; }
      |.mp-color-well-none::-moz-color-swatch { visibility: hidden; }
      |.mp-color-well:focus-visible { outline: none; border-color: var(--mp-brand); box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |.mp-color-well:disabled { cursor: not-allowed; }
      |.mp-color-part { gap: 6px; }
      |.mp-color-caption { font-size: 12px; font-weight: 600; color: var(--mp-ink-muted); }
      |.mp-color-grid { flex-direction: row; flex-wrap: wrap; gap: 8px; }
      |.mp-color-swatch { appearance: none; -webkit-appearance: none; width: 26px; height: 26px; flex-shrink: 0; margin: 0; border: 1px solid var(--mp-border-strong); border-radius: 7px; cursor: pointer; forced-color-adjust: none; transition: box-shadow 120ms ease-out; }
      |.mp-color-swatch:enabled:hover { box-shadow: 0 0 0 2px var(--mp-surface), 0 0 0 3px var(--mp-ink-muted); }
      |.mp-color-swatch:checked, .mp-color-swatch:checked:enabled:hover { box-shadow: 0 0 0 2px var(--mp-surface), 0 0 0 4px var(--mp-brand); }
      |.mp-color-swatch:focus-visible { outline: none; box-shadow: 0 0 0 2px var(--mp-surface), 0 0 0 4px var(--mp-brand), 0 0 0 7px var(--mp-focus-ring); }
      |.mp-color-swatch:disabled { opacity: 0.55; cursor: not-allowed; }
      |""".stripMargin

  private val inline: String =
    """.mp-inline-edit { width: 100%; min-width: 0; line-height: 1.4; }
      |.mp-inline-view { justify-content: flex-start; gap: 6px; width: fit-content; max-width: 100%; min-height: 32px; margin: 0; padding: 4px 9px; border: 1px solid transparent; border-radius: 8px; background-color: transparent; color: inherit; font: inherit; letter-spacing: inherit; text-align: left; }
      |button.mp-inline-view { cursor: text; transition: background-color 120ms ease-out, border-color 120ms ease-out; }
      |button.mp-inline-view:hover { border-color: var(--mp-border-strong); background-color: var(--mp-surface-alt); }
      |button.mp-inline-view:focus-visible { outline: none; border-color: var(--mp-brand); box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |.mp-inline-text { min-width: 0; overflow-wrap: anywhere; }
      |.mp-inline-none { color: var(--mp-ink-muted); font-weight: 400; }
      |.mp-inline-cue { flex-shrink: 0; color: var(--mp-ink-muted); opacity: 0; transition: opacity 120ms ease-out; }
      |.mp-inline-view:is(:hover, :focus-visible) > .mp-inline-cue { opacity: 1; }
      |@media (hover: none) { .mp-inline-cue { opacity: 0.6; } }
      |.mp-inline-edit .mp-input-box .mp-input-native { padding: 4px 0; font: inherit; letter-spacing: inherit; }
      |""".stripMargin

  private val copy: String =
    """.mp-copy { position: relative; display: inline-flex; flex-shrink: 0; width: fit-content; }
      |.mp-copy-done .mp-icon { color: var(--mp-emerald); animation: mp-fade-in 140ms ease-out; }
      |.mp-copy-failed .mp-icon { color: var(--mp-rose); animation: mp-fade-in 140ms ease-out; }
      |""".stripMargin

  /** For pages without the document-wide rule of `KitTheme.documentCss`. */
  private val lessMotion: String =
    """@media (prefers-reduced-motion: reduce) {
      |  .mp-copy .mp-icon { animation: none; }
      |  .mp-color-swatch, .mp-inline-view, .mp-inline-cue { transition: none; }
      |}
      |""".stripMargin

  val css: String = slider + color + inline + copy + lessMotion
end ControlTheme
