package mpbuilder.ui.kit.theme

/** CSS of the choices (`Checkbox`, `RadioGroup`, `ComboBox`, …); part of `KitTheme.css`. */
object ChoiceTheme:

  val css: String =
    """.mp-check-row { flex-direction: row; align-items: flex-start; gap: 6px; }
      |.mp-check { position: relative; flex-direction: row; align-items: flex-start; gap: 9px; min-width: 0; color: var(--mp-ink); font-size: 14px; line-height: 20px; cursor: pointer; }
      |.mp-check-text { gap: 2px; flex: 1 1 auto; min-width: 0; }
      |.mp-check-label { flex-wrap: wrap; gap: 0 4px; }
      |.mp-check-label a { color: var(--mp-brand); text-decoration: underline; }
      |.mp-choice-note { font-size: 12px; line-height: 1.4; color: var(--mp-ink-muted); }
      |.mp-choices-sm .mp-check, .mp-choices-sm > .mp-choice { font-size: 13px; }
      |.mp-check-off, .mp-check:has(> input:disabled) { cursor: not-allowed; color: var(--mp-ink-muted); }
      |.mp-check-box, .mp-radio, .mp-switch { -webkit-appearance: none; appearance: none; display: grid; place-content: center; flex-shrink: 0; margin: 1px 0; border: 1px solid var(--mp-border-strong); background-color: var(--mp-surface); color: #ffffff; cursor: inherit; transition: background-color 120ms ease-out, border-color 120ms ease-out, box-shadow 120ms ease-out; }
      |.mp-check-box, .mp-radio { width: 18px; height: 18px; }
      |.mp-check-box { border-radius: 5px; }
      |.mp-radio { border-radius: 999px; }
      |.mp-check:hover > :is(.mp-check-box, .mp-radio):enabled { border-color: var(--mp-brand); }
      |.mp-check-box:checked, .mp-check-box:indeterminate, .mp-radio:checked, .mp-switch:checked { border-color: var(--mp-brand); background-color: var(--mp-brand); }
      |.mp-check-box:checked::before { content: ""; width: 5px; height: 9px; margin-top: -2px; border: solid currentColor; border-width: 0 2px 2px 0; transform: rotate(45deg); }
      |.mp-check-box:indeterminate::before { content: ""; width: 9px; height: 2px; background-color: currentColor; }
      |.mp-radio:checked::before { content: ""; width: 7px; height: 7px; border-radius: 999px; background-color: currentColor; }
      |.mp-switch { place-content: center start; width: 34px; height: 20px; margin: 0; padding: 0 2px; border-radius: 999px; background-color: var(--mp-border-strong); }
      |.mp-switch::before { content: ""; width: 14px; height: 14px; border-radius: 999px; background-color: #ffffff; box-shadow: 0 1px 2px var(--mp-shadow-md); transition: transform 140ms ease-out; }
      |.mp-switch:checked::before { transform: translateX(14px); }
      |:is(.mp-check-box, .mp-radio, .mp-switch):focus-visible { outline: none; border-color: var(--mp-brand); box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |:is(.mp-check-box, .mp-radio, .mp-switch):disabled { opacity: 0.55; }
      |:is(.mp-check-box, .mp-switch)[aria-invalid="true"], [aria-invalid="true"] > * > .mp-choice > :is(.mp-check-box, .mp-radio) { border-color: var(--mp-rose); }
      |.mp-choices { gap: 9px; }
      |.mp-choices-row { flex-direction: row; flex-wrap: wrap; gap: 8px 18px; }
      |.mp-choices-cards { --gap: 10px; display: grid; gap: var(--gap); grid-template-columns: repeat(auto-fill, minmax(min(100%, max(170px, calc((100% - (var(--columns) - 1) * var(--gap)) / var(--columns)))), 1fr)); }
      |.mp-choices-cards > .mp-choice { align-items: center; gap: 12px; padding: 12px 14px; border: 1px solid var(--mp-border-strong); border-radius: 12px; background-color: var(--mp-surface); transition: border-color 120ms ease-out, background-color 120ms ease-out, box-shadow 120ms ease-out; }
      |.mp-choices-cards.mp-choices-sm > .mp-choice { gap: 9px; padding: 8px 11px; }
      |.mp-choices-cards > .mp-choice .mp-check-label { font-weight: 600; }
      |.mp-choices-cards > .mp-choice:not(.mp-check-off):hover { border-color: var(--mp-ink-muted); }
      |.mp-choices-cards > .mp-choice:has(> input:checked), .mp-choices-cards > .mp-choice:has(> input:checked):hover { border-color: var(--mp-brand); background-color: var(--mp-brand-soft); box-shadow: 0 0 0 1px var(--mp-brand); }
      |.mp-choices-cards > .mp-choice:has(> input:focus-visible) { box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |.mp-choices-cards > .mp-check-off { opacity: 0.6; }
      |[aria-invalid="true"] > .mp-choices-cards > .mp-choice { border-color: var(--mp-rose); }
      |:is(.mp-choices-pills, .mp-choices-seg) > .mp-choice > input { position: absolute; inset: 0; width: 100%; height: 100%; margin: 0; opacity: 0; }
      |:is(.mp-choices-pills, .mp-choices-seg) > .mp-choice > .mp-check-text { flex-grow: 0; }
      |.mp-choices-seg > .mp-choice { min-width: max-content; }
      |.mp-choice > .mp-check-text ~ * { flex-shrink: 0; white-space: nowrap; font-variant-numeric: tabular-nums; }
      |.mp-choices-pills { flex-direction: row; flex-wrap: wrap; gap: 8px; }
      |.mp-choices-pills > .mp-choice { align-items: center; gap: 6px; min-height: 34px; padding: 5px 14px; border: 1px solid var(--mp-border); border-radius: 999px; background-color: var(--mp-surface); color: var(--mp-ink-secondary); font-family: inherit; font-size: 13px; font-weight: 600; line-height: 1.4; cursor: pointer; transition: all 140ms ease-out; }
      |.mp-choices-pills.mp-choices-sm { gap: 6px; }
      |.mp-choices-pills.mp-choices-sm > .mp-choice { min-height: 28px; padding: 3px 11px; font-size: 12px; }
      |.mp-choices-pills > .mp-choice:not(.mp-check-off):hover { border-color: var(--mp-brand-border); background-color: var(--mp-brand-soft); color: var(--mp-brand); }
      |.mp-choices-pills > .mp-choice:is(:has(> input:checked), [aria-pressed="true"]), .mp-choices-pills > .mp-choice:is(:has(> input:checked), [aria-pressed="true"]):not(.mp-check-off):hover { border-color: var(--mp-brand); background-color: var(--mp-brand); color: #ffffff; }
      |.mp-choices-pills > .mp-check-off { opacity: 0.55; cursor: not-allowed; }
      |.mp-choices-pills > .mp-choice:is(:has(> input:focus-visible), :focus-visible) { outline: none; border-color: var(--mp-brand); box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |[aria-invalid="true"] > .mp-choices-pills > .mp-choice { border-color: var(--mp-rose); }
      |.mp-choices-pills .mp-choice-note { color: inherit; opacity: 0.8; }
      |.mp-choice-count { min-width: 18px; justify-content: center; padding: 0 5px; border-radius: 999px; background-color: var(--mp-surface-hover); color: var(--mp-ink-secondary); font-size: 11px; line-height: 17px; font-variant-numeric: tabular-nums; }
      |.mp-choices-seg { flex-direction: row; align-self: flex-start; flex-wrap: wrap; max-width: 100%; gap: 2px; padding: 3px; border: 1px solid var(--mp-border); border-radius: 11px; background-color: var(--mp-surface-alt); }
      |.mp-choices-seg > .mp-choice { flex: 1 1 auto; align-items: center; justify-content: center; gap: 6px; min-height: 32px; padding: 4px 14px; border-radius: 8px; color: var(--mp-ink-muted); font-size: 13px; font-weight: 700; line-height: 1.2; text-align: center; transition: all 140ms ease-out; }
      |.mp-choices-seg.mp-choices-sm > .mp-choice { min-height: 24px; padding: 2px 10px; font-size: 12px; }
      |.mp-choices-seg > .mp-choice:not(.mp-check-off):hover { color: var(--mp-ink); }
      |.mp-choices-seg > .mp-choice:has(> input:checked) { background-color: var(--mp-surface); color: var(--mp-ink); box-shadow: 0 1px 3px 0 var(--mp-shadow-md); }
      |.mp-choices-seg > .mp-check-off { opacity: 0.6; }
      |.mp-choices-seg > .mp-choice:has(> input:focus-visible) { box-shadow: 0 0 0 3px var(--mp-focus-ring); }
      |""".stripMargin
