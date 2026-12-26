package mpbuilder.ui.kit.components

import mpbuilder.ui.kit.components.Icons.Icon

/** What a colour means. A tone always comes with an icon or a text, never as a colour alone. */
enum Tone(val icon: Icon) derives CanEqual:
  case Neutral extends Tone(Icon.Info)

  /** The brand colour: a hint, or something selected. */
  case Info    extends Tone(Icon.Info)
  case Success extends Tone(Icon.CheckCircle)
  case Warning extends Tone(Icon.AlertTriangle)
  case Danger  extends Tone(Icon.XCircle)

  /** Class that sets `--tone` (the strong colour), `--tone-soft`, `--tone-border` and `--tone-ink` (see `ToneTheme`).
    * A component styles itself with these four and needs no rule per tone.
    */
  def cssClass: String = s"mp-tone-${toString.toLowerCase}"
