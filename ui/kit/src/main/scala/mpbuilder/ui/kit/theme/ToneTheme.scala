package mpbuilder.ui.kit.theme

/** The four colours of each [[mpbuilder.ui.kit.components.Tone]] as CSS variables; part of `KitTheme.css`. */
object ToneTheme:

  val css: String =
    """.mp-tone-neutral { --tone: var(--mp-ink-muted); --tone-soft: var(--mp-surface-alt); --tone-border: var(--mp-border); --tone-ink: var(--mp-ink-secondary); }
      |.mp-tone-info { --tone: var(--mp-brand); --tone-soft: var(--mp-brand-soft); --tone-border: var(--mp-brand-border); --tone-ink: var(--mp-brand-ink); }
      |.mp-tone-success { --tone: var(--mp-emerald); --tone-soft: var(--mp-emerald-soft); --tone-border: var(--mp-emerald-border); --tone-ink: var(--mp-emerald-ink); }
      |.mp-tone-warning { --tone: var(--mp-amber); --tone-soft: var(--mp-amber-soft); --tone-border: var(--mp-amber-border); --tone-ink: var(--mp-amber-ink); }
      |.mp-tone-danger { --tone: var(--mp-rose); --tone-soft: var(--mp-rose-soft); --tone-border: var(--mp-rose-border); --tone-ink: var(--mp-rose-ink); }
      |""".stripMargin
