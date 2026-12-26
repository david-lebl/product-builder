package mpbuilder.ui.kit.theme

/** CSS of the overlays and feedback (`Dialog`, `Menu`, toasts, alerts, …); part of `KitTheme.css`. */
object OverlayTheme:

  val css: String =
    """.mp-popup { position: absolute; top: calc(100% + 6px); left: 0; z-index: 60; border: 1px solid var(--mp-border); border-radius: 12px; background-color: var(--mp-surface); color: var(--mp-ink); box-shadow: 0 12px 32px -6px var(--mp-shadow-lg); animation: mp-drop-in 140ms ease-out both; }
      |.mp-popup-end { left: auto; right: 0; }
      |.mp-popup-above { top: auto; bottom: calc(100% + 6px); }
      |.mp-popup:focus { outline: none; }
      |""".stripMargin
